package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.artist.ArtistSlugAliasStore
import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.artist.artistSlugFor
import de.norm.events.artist.canonicalArtistName
import de.norm.events.common.toNfc
import de.norm.events.common.withoutMarks
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventArtistEntity
import de.norm.events.event.EventArtistRepository
import de.norm.events.event.EventEntity
import de.norm.events.event.EventType
import de.norm.events.event.pairedSlots
import de.norm.events.musicbrainz.MusicBrainzMatcher
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.bracketAddsAct
import de.norm.events.scraper.isNonArtistBilledName
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isSlugless
import de.norm.events.scraper.splitBackToBack
import de.norm.events.scraper.splitBracketedGuest
import de.norm.events.scraper.splitOnEmoji
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.stripTitleStatusMarker
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component

private val logger = KotlinLogging.logger {}

/**
 * The lineup step of [AssociationSyncService]: decides which acts each event bills, resolves them
 * by slug, auto-creating unknown ones, and diff-syncs `event_artist`. Runs within the caller's transaction.
 */
@Component
class ArtistAssociationSync(
    private val eventArtistRepository: EventArtistRepository,
    private val artistRepository: ArtistRepository,
    private val artistSlugAliasStore: ArtistSlugAliasStore
) {
    /**
     * The artists each event bills, by `sourceId`, as they will be stored — computed once so the
     * resolution and the association diff cannot disagree about a name.
     *
     * The suffix an act does not own comes off here, for every source: `C3D-E (live)`, `Avangelic
     * (DJ-Set)` and `Regis Live & DJ set` are the same rows as `C3D-E`, `Avangelic` and `Regis`
     * imported from anywhere else, and sixteen line-up scrapers never called [stripArtistSuffix]
     * (#301). The model keeps no format, so nothing is lost that could have been stored. A name that
     * slugs to nothing has escaped [isNonArtistName], and would take the empty slug every later one
     * collides with (#1553). A headliner read off a title the boundary resolves to a festival is the
     * festival's name, not an act (`ELLE & L's Festival` → `Elle`, #300): undone here, once, while a
     * published line-up stays. A status marker the title carried comes off first (`Postponed: Nina`,
     * `Neunundneunzig -Abgesagt-`, [stripTitleStatusMarker], #2985), then a guest in a bracket
     * ([splitBracketedGuest]), then a `b2b` slot into its DJs ([splitBackToBack]), for every source.
     *
     * **A title-derived name the same event credits as its promoter is the series, not an act**
     * (#1772): Astra's secret-lineup night is titled `UNRELEASED BERLIN` and credits `Unreleased
     * Berlin` in its promoter block, so the title-as-headliner default minted the promoter. A
     * billed act is never dropped this way — only a name no line-up stated. **A band can promote its
     * own show too** (Urban Spree credits `WISBORG` for `WISBORG Phantomschmerz Tour`, #1841), and
     * the title cannot tell the two apart, so a MusicBrainz `EXACT` row for the name keeps it billed.
     * A name with no such row is held back: its row is created unbilled and returned for the sweep
     * after the commit, and the orphan sweep's grace day outlasts the next daily import. Then
     * [unglueSeriesTails].
     *
     * An emoji run between two names separates two acts ([splitOnEmoji], #3038), so it is split before the `b2b` step.
     *
     * @return the billed artists by `sourceId`, and the held-back names by `sourceId`.
     */
    suspend fun billedArtists(scrapedEvents: List<ScrapedEvent>): Pair<Map<String, List<ScrapedArtist>>, Map<String, List<ScrapedArtist>>> {
        scrapedEvents.forEach { event ->
            event.artists
                .filter { isSlugless(it.name) }
                .forEach { logger.warn { "Dropping artist '${it.name}' of '${event.sourceId}': its name slugs to nothing" } }
        }
        val stripped = scrapedEvents.associate { event -> event.sourceId to strippedArtists(event) }
        val promoterSlugsById = scrapedEvents.associate { event -> event.sourceId to event.promoters.map(::artistSlugFor).toSet() }
        val promoterNamed =
            stripped.flatMap { (sourceId, artists) ->
                artists.filter { it.titleDerived && artistSlugFor(it.name) in promoterSlugsById.getValue(sourceId) }
            }
        val verified = exactSlugs(promoterNamed.map { artistSlugFor(it.name) }.toSet())
        val heldBack =
            stripped
                .mapValues { (sourceId, artists) ->
                    artists.filter { it.titleDerived && artistSlugFor(it.name) in promoterSlugsById.getValue(sourceId) && artistSlugFor(it.name) !in verified }
                }.filterValues { it.isNotEmpty() }
        val billed = stripped.mapValues { (sourceId, artists) -> artists - heldBack[sourceId].orEmpty().toSet() }
        heldBack.values.flatten().distinctBy { artistSlugFor(it.name) }.forEach {
            logger.info { "Holding back '${it.name}': the event's promoter, and no MusicBrainz EXACT row vouches for it as an act" }
        }
        return unglueSeriesTails(billed) to heldBack
    }

    /** The subset of [slugs] whose artist row MusicBrainz matched `EXACT`. [ActTitleCasing] applies the same rule. */
    internal suspend fun exactSlugs(slugs: Set<String>): Set<String> =
        if (slugs.isEmpty()) {
            emptySet()
        } else {
            artistRepository
                .findBySlugIn(slugs)
                .toList()
                .filter { it.musicbrainzMatch == MusicBrainzMatch.EXACT.name }
                .mapTo(mutableSetOf()) { it.slug }
        }

    /**
     * `Xmal Deutschland – Sonic Morgue` is `Xmal Deutschland` when the catalogue already holds
     * `Xmal Deutschland` as a MusicBrainz `EXACT` row and holds no such row for the glued name
     * (#302). The series names themselves are never listed: MusicBrainz is the vocabulary, and the
     * verified row is the evidence — a head whose row is absent, `UNCHECKED`, `AMBIGUOUS` or `NONE`
     * decides nothing, as ADR-031 rule 3 requires, and the glued name stays for the review queue. The
     * head is [MusicBrainzMatcher.headOf]'s: the part before ` - ` or `: `, never digits only. One
     * batched slug fetch for every dashed name in the run.
     */
    private suspend fun unglueSeriesTails(billed: Map<String, List<ScrapedArtist>>): Map<String, List<ScrapedArtist>> {
        val headByName =
            billed.values
                .flatten()
                .map { it.name }
                .distinct()
                .mapNotNull { name -> MusicBrainzMatcher.headOf(name)?.let { head -> name to head } }
                .toMap()
        val replacement = if (headByName.isEmpty()) emptyMap() else verifiedHeads(headByName)
        replacement.forEach { (glued, act) -> logger.info { "Storing '$glued' as '$act': the head is a verified MusicBrainz row" } }
        return billed.mapValues { (_, artists) -> artists.map { a -> replacement[a.name]?.let { a.copy(name = it) } ?: a } }
    }

    /** Glued name to the stored name of its head, for every head that is an `EXACT` row while the glued name is not. */
    private suspend fun verifiedHeads(headByName: Map<String, String>): Map<String, String> {
        val slugsToRead = headByName.flatMap { (name, head) -> listOf(artistSlugFor(name), artistSlugFor(head)) }.toSet()
        val exactBySlug =
            artistRepository
                .findBySlugIn(slugsToRead)
                .toList()
                .filter { it.musicbrainzMatch == MusicBrainzMatch.EXACT.name }
                .associateBy { it.slug }
        return headByName
            .mapNotNull { (name, head) ->
                val headRow = exactBySlug[artistSlugFor(head)]
                if (headRow != null && exactBySlug[artistSlugFor(name)] == null) name to headRow.name else null
            }.toMap()
    }

    /**
     * The stored name of each of [slugs] that has a row, by slug: its own, or the renamed row its former slug
     * points to (#3289). [ActTitleCasing] reads it before the merge creates anything.
     */
    suspend fun storedNames(slugs: Set<String>): Map<String, String> {
        if (slugs.isEmpty()) return emptyMap()
        val own = artistRepository.findBySlugIn(slugs).toList().associate { it.slug to it.name }
        return own + artistsByFormerSlug(slugs - own.keys).mapValues { it.value.name }
    }

    // Resolution

    /**
     * Batch-fetches known artists by slug and auto-creates the rest. Each name is slugged with its
     * event's `sourceId`, so a source-scoped override sends a homonym to its own row (#2954).
     *
     * @return artist slug to persisted [ArtistEntity] for every artist the scraped events reference.
     */
    suspend fun resolveAllArtists(artistsBySourceId: Map<String, List<ScrapedArtist>>): Map<String, ArtistEntity> {
        // Canonicalize before slugging, as the promoter path does: a curated NAME_CORRECTIONS entry can
        // change the slug ("OXO86" resolves to "Oxo 86", `oxo-86`), and slugging the raw name would look
        // up a different row than [resolveOrCreate] creates. The display name is canonicalized too, so
        // an act is not frozen SHOUTING by whichever venue imported it first.
        val nameBySlug =
            artistsBySourceId
                .flatMap { (sourceId, artists) -> artists.map { artistSlugFor(it.name, sourceId) to canonicalArtistName(it.name) } }
                .distinctBy { it.first }
                .toMap()
        val artistCache =
            artistRepository
                .findBySlugIn(nameBySlug.keys)
                .toList()
                .associateBy { it.slug }
                .toMutableMap()

        warnAboutAccentOnlyMatches(nameBySlug, artistCache)
        artistCache.putAll(artistsByFormerSlug(nameBySlug.keys - artistCache.keys))

        // Auto-create only the artists not in the database.
        nameBySlug.forEach { (slug, name) ->
            resolveOrCreate(
                name = name,
                cache = artistCache,
                insertIfAbsent = { artistRepository.insertIfAbsent(name, it) },
                findBySlug = { artistRepository.findBySlug(it) },
                slug = slug
            )
        }

        return artistCache
    }

    /**
     * The renamed artists among [slugs], by the former slug the scraped name still takes (#3289). A
     * rename in the admin API changes the slug. Without this the import would create the old name again.
     */
    private suspend fun artistsByFormerSlug(slugs: Set<String>): Map<String, ArtistEntity> {
        val idsBySlug = artistSlugAliasStore.artistIdsBySlug(slugs)
        if (idsBySlug.isEmpty()) return emptyMap()
        val byId = artistRepository.findAllById(idsBySlug.values.toSet()).toList().associateBy { it.id }
        return idsBySlug
            .mapNotNull { (slug, id) -> byId[id]?.let { slug to it } }
            .toMap()
            .onEach { (slug, artist) -> logger.debug { "Billed slug '$slug' resolved to renamed artist '${artist.name}' (${artist.slug})" } }
    }

    /** Each set of [slugsBySourceId] with a renamed artist's former slug replaced by its current one. */
    suspend fun renamedArtistSlugs(slugsBySourceId: Map<String, Set<String>>): Map<String, Set<String>> {
        val renamed = artistsByFormerSlug(slugsBySourceId.values.flatten().toSet()).mapValues { it.value.slug }
        return if (renamed.isEmpty()) slugsBySourceId else slugsBySourceId.mapValues { (_, slugs) -> slugs.mapTo(mutableSetOf()) { renamed[it] ?: it } }
    }

    // Stored rows

    /** The ids among [eventIds] that link at least one artist. */
    suspend fun eventIdsWithLineup(eventIds: List<Long>): Set<Long> =
        eventArtistRepository.findByEventIdIn(eventIds).toList().mapTo(mutableSetOf()) { it.eventId }

    /** The slugs of the artists each of [events] bills, by event id. */
    suspend fun storedSlugs(events: List<EventEntity>): Map<Long, Set<String>> =
        storedSlugs(events, { eventArtistRepository.findByEventIdIn(it).toList() }, { it.eventId to it.artistId }) { ids ->
            artistRepository.findAllById(ids).toList().associate { it.id to it.slug }
        }

    // Association syncing

    /**
     * Synchronizes artist associations by diff, matched on `(eventId, artistId)`: inserts new,
     * updates changed role, billing order, floor or set times, deletes removed, skips the rest. Deleting and
     * re-creating on every import wastes auto-increment IDs.
     *
     * An event in [detailless] keeps its stored lineup when the listing names no act, and an act's
     * stored set times when the listing gives none: the detail page is their source (#2421).
     */
    suspend fun syncArtistAssociations(
        savedEvents: List<EventEntity>,
        artistsBySourceId: Map<String, List<ScrapedArtist>>,
        artistCache: Map<String, ArtistEntity>,
        detailless: Set<String>
    ) {
        val existingByEventId =
            fetchExistingAssociationsByEventId(
                savedEvents,
                { eventArtistRepository.findByEventIdIn(it).toList() },
                EventArtistEntity::eventId
            ) ?: return

        val toInsert = mutableListOf<EventArtistEntity>()
        val toUpdate = mutableListOf<EventArtistEntity>()
        val toDeleteIds = mutableListOf<Long>()

        for (saved in savedEvents.filterNot { keepsStoredLineup(it.sourceId, artistsBySourceId, detailless) }) {
            val (eventId, existingByArtistId, existing) =
                eventAssociationContext(saved, existingByEventId, EventArtistEntity::artistId)

            val desiredArtists = artistsBySourceId[saved.sourceId].orEmpty()
            val keepsSetTimes = saved.sourceId in detailless
            val desiredArtistIds = mutableSetOf<Long>()
            val desiredRows = mutableListOf<EventArtistEntity>()

            for ((index, scrapedArtist) in desiredArtists.withIndex()) {
                val slug = artistSlugFor(scrapedArtist.name, saved.sourceId)
                val artistId = requireNotNull(artistCache[slug]?.id) { "Artist '$slug' must be resolved before syncing associations" }

                // `add` returns false when this artist is already desired for this event, as when a lineup
                // names one act twice or two spellings canonicalise together. `existingByArtistId` reflects the
                // database and cannot catch that; the table's UNIQUE (event_id, artist_id) would reject the
                // batch and roll back the whole run (#798).
                if (!desiredArtistIds.add(artistId)) continue
                desiredRows.add(scrapedArtist.toEventArtistEntity(eventId, artistId, billingOrder = index))
            }

            for (desired in pairedSlots(desiredRows)) {
                val current = existingByArtistId[desired.artistId]
                if (current == null) {
                    toInsert.add(desired)
                } else {
                    // The row keeps its id; everything the scrape decides is compared at once.
                    val updated = desired.onRowOf(current, keepsSetTimes)
                    if (updated != current) toUpdate.add(updated)
                }
            }

            existing
                .filter { it.artistId !in desiredArtistIds }
                .mapNotNull { it.id }
                .let { toDeleteIds.addAll(it) }
        }

        if (toDeleteIds.isNotEmpty()) {
            eventArtistRepository.deleteAllById(toDeleteIds)
        }
        if (toUpdate.isNotEmpty()) {
            eventArtistRepository.saveAll(toUpdate).toList()
        }
        if (toInsert.isNotEmpty()) {
            eventArtistRepository.saveAll(toInsert).toList()
        }
    }
}

/**
 * The acts of [event] after the steps [ArtistAssociationSync.billedArtists] applies to each name alone: [cleanedBillings],
 * without a refused name or a festival's title-derived name.
 */
internal fun strippedArtists(event: ScrapedEvent): List<ScrapedArtist> {
    val festival = event.resolvedEventType() == EventType.FESTIVAL
    return cleanedBillings(event)
        .map { (_, act) -> act }
        .filterNot { artistRefusal(it) != null || (it.titleDerived && festival) }
}

/** The names of [event] that [strippedArtists] refuses, as the venue billed them, for the data-quality worklist. */
internal fun refusedArtists(event: ScrapedEvent): List<Pair<QualityFlagKind, String>> =
    cleanedBillings(event).mapNotNull { (billed, act) -> artistRefusal(act)?.let { it to billed.trim() } }

/**
 * Each act of [event] with its name as billed: the status marker stripped, a bracketed guest, an emoji run and a `b2b` slot
 * split off, then the suffix stripped. The line-up and the worklist flags both read it, so they judge one name (#5487).
 */
private fun cleanedBillings(event: ScrapedEvent): List<Pair<String, ScrapedArtist>> =
    event.artists
        .map { it.copy(name = stripTitleStatusMarker(it.name)) }
        .flatMap(::splitActs)
        .let(::numberedSlots)
        .map { it.name to it.copy(name = stripArtistSuffix(it.name, fromTitle = it.titleDerived)) }

/** The acts one billing holds. A link the venue gave the whole billing does not say which of several acts it belongs to. */
private fun splitActs(billing: ScrapedArtist): List<ScrapedArtist> {
    val acts = splitGuest(billing).flatMap { splitOnEmoji(it) }.flatMap { splitBackToBack(it) }
    return if (acts.size == 1) acts else acts.map { it.copy(links = emptyMap()) }
}

/**
 * [artists] with each slot numbered from 1 in billing order: an act with a [ScrapedArtist.joinWithPrevious] takes the slot of the
 * act before it (#5745), and the slot takes that join (#5751). One slot has one join, so an act whose join differs from its
 * slot's plays alone: in `Anna b2b Berta feat. Carla`, Carla. It runs before any name is dropped, so a dropped act between
 * two slots cannot join them. An unchanged night takes the same numbers at every import.
 */
private fun numberedSlots(artists: List<ScrapedArtist>): List<ScrapedArtist> {
    val numbered = mutableListOf<ScrapedArtist>()
    var slot = 0
    artists.forEach { artist ->
        val join = artist.joinWithPrevious
        val previous = numbered.lastOrNull()
        when {
            previous == null || join == null -> {
                numbered += artist.copy(slot = null, slotJoin = null)
            }

            previous.slotJoin == join -> {
                numbered += artist.copy(slot = previous.slot, slotJoin = join)
            }

            previous.slotJoin == null -> {
                numbered[numbered.lastIndex] = previous.copy(slot = ++slot, slotJoin = join)
                numbered += artist.copy(slot = slot, slotJoin = join)
            }

            else -> {
                numbered += artist.copy(slot = null, slotJoin = null)
            }
        }
    }
    return numbered
}

/**
 * Why the gate keeps [artist] off a lineup, or null when the name may stay. A name read from the title is judged as a title
 * ([isNonArtistName]), any other as the venue billed it ([isNonArtistBilledName]), so a band `Somewhere Special` stays (#5703).
 */
private fun artistRefusal(artist: ScrapedArtist): QualityFlagKind? =
    when {
        isSlugless(artist.name) -> QualityFlagKind.SLUGLESS_ARTIST
        if (artist.titleDerived) isNonArtistName(artist.name) else isNonArtistBilledName(artist.name) -> QualityFlagKind.NON_ARTIST_NAME
        else -> null
    }

/**
 * [splitBracketedGuest] on one billing. A headliner's featured guest is [ArtistRole.GUEST], as a `feat.` title bills it (#5359),
 * and shares the act's row ([ScrapedArtist.featuredWithPrevious], #5751). An added act, `(+ Corrode)`, is support on a row of its
 * own. Any other role passes to the guest unchanged.
 */
internal fun splitGuest(artist: ScrapedArtist): List<ScrapedArtist> {
    val addsAct = bracketAddsAct(artist.name)
    val guestRole = if (addsAct) ArtistRole.SUPPORT else ArtistRole.GUEST
    return splitBracketedGuest(artist.name).mapIndexed { index, name ->
        val role = if (index > 0 && artist.role == ArtistRole.HEADLINER) guestRole else artist.role
        artist.copy(
            name = name,
            role = role,
            b2bWithPrevious = artist.b2bWithPrevious && index == 0,
            featuredWithPrevious = if (index == 0) artist.featuredWithPrevious else !addsAct
        )
    }
}

/**
 * A billed name that reaches a stored row whose name differs only by accents may be a different act, as `Göre`
 * reached the US band `Gore`. It may also be one act spelled two ways, so this warns and never splits (#2942).
 */
private fun warnAboutAccentOnlyMatches(
    nameBySlug: Map<String, String>,
    artistCache: Map<String, ArtistEntity>
) {
    nameBySlug.forEach { (slug, billed) ->
        val stored = artistCache[slug] ?: return@forEach
        if (differsOnlyByAccents(billed, stored.name)) {
            logger.warn {
                "Billed '$billed' resolved to artist '${stored.name}' (${stored.slug}): the names differ only by accents. " +
                    "A different act needs an ARTIST_SLUG_OVERRIDES entry"
            }
        }
    }
}

/** A detail-less event whose listing names no act: its stored lineup stands (#2421). */
private fun keepsStoredLineup(
    sourceId: String,
    artistsBySourceId: Map<String, List<ScrapedArtist>>,
    detailless: Set<String>
): Boolean = sourceId in detailless && artistsBySourceId[sourceId].isNullOrEmpty()

/** This association on [current]'s row; an untimed act keeps the stored set times when [keepsSetTimes]. */
private fun EventArtistEntity.onRowOf(
    current: EventArtistEntity,
    keepsSetTimes: Boolean
): EventArtistEntity =
    if (keepsSetTimes && setStart == null && setEnd == null) {
        copy(id = current.id, setStart = current.setStart, setEnd = current.setEnd)
    } else {
        copy(id = current.id)
    }

/**
 * Whether [a] and [b] are the same letters in any case once accents are removed, and differ with them kept. Both are composed
 * first, so one accent written as one character or as two is the same accent (#6175).
 */
private fun differsOnlyByAccents(
    a: String,
    b: String
): Boolean = !a.toNfc().equals(b.toNfc(), ignoreCase = true) && a.withoutMarks().equals(b.withoutMarks(), ignoreCase = true)
