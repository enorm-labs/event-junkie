package de.norm.events.event

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.genretag.EventGenreTagEntity
import de.norm.events.genretag.EventGenreTagRepository
import de.norm.events.genretag.GenreTagOrigin
import de.norm.events.genretag.GenreTagRepository
import de.norm.events.genretag.WIKIDATA_GENRES
import de.norm.events.genretag.descriptionGenres
import de.norm.events.genretag.genreFamily
import de.norm.events.genretag.titleCompoundGenres
import de.norm.events.genretag.titleDecadeGenres
import de.norm.events.genretag.withoutActNames
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Service

/**
 * Derives genre tags for the events whose source publishes none (ADR-047). Runs inside the import transaction, after the genre sync, and
 * inside an admin create or edit, after the line-up is written (#5262).
 *
 * A music event takes the source tags its billed acts carry on their other events, past or upcoming. A support act or a guest does not count, and a
 * DJ billing and a live billing do not lend each other tags: one name can be a resident DJ and a band (#4411). A DJ takes no tags from a
 * concert that bills a live act, because the concert's tags describe the band, not its after-show DJ (#5797).
 * A house genre does not count either: it is the venue's word for its programme, not for the act (#5387).
 * An event still untagged takes the decades its title bills as a party ([titleDecadeGenres]), the genre of a hyphenated format word in
 * its title ([titleCompoundGenres]), and the genre words of its subtitle and then of its description ([descriptionGenres]), with
 * its billed acts' names masked, so `DJ Dog Rock` gives no Rock ([withoutActNames], #6493).
 * An event still untagged takes the mapped Wikidata genres of its acts ([WIKIDATA_GENRES], ADR-060).
 * A derived tag never feeds another derivation.
 */
@Service
class GenreDerivationService(
    private val databaseClient: DatabaseClient,
    private val eventGenreTagRepository: EventGenreTagRepository,
    private val genreTagRepository: GenreTagRepository,
    private val houseGenres: HouseGenres
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Derives the tags of [event], which an admin create or edit has just written, unless the event pins its genre tags (ADR-042).
     *
     * @return whether a derived tag was written or removed.
     */
    suspend fun deriveUnlessPinned(event: EventEntity): Boolean {
        if (PinnedField.GENRES.key in event.pinnedFields) return false
        val outcome = derive(listOf(event))
        return outcome.inserted > 0 || outcome.removed > 0
    }

    /**
     * Replaces the derived tags of [events] with what their acts and descriptions give today. An event with a source tag keeps no derived tag.
     * The caller leaves out an event whose genre tags are pinned.
     *
     * [unstoredText] holds, per event id, text the import read for genre words but never stores (#5790). It is the last resort, after
     * Wikidata, because such text is often a promoter's biography that names other acts' styles. `null` marks a run that cannot read such
     * text, such as an admin edit: it keeps the description tags of an event that nothing else tags, since only the import can read them again.
     */
    suspend fun derive(
        events: List<EventEntity>,
        unstoredText: Map<Long, String>? = null
    ): GenreDerivation {
        val ids = events.mapNotNull { it.id }
        if (ids.isEmpty()) return GenreDerivation()
        val stored = eventGenreTagRepository.findByEventIdIn(ids).toList().groupBy { it.eventId }
        val untagged = events.filter { event -> stored[event.id].orEmpty().none { it.origin == GenreTagOrigin.SOURCE.name } }
        val music = untagged.filter { EventType.parseOrDefault(it.eventType) in MUSIC_TYPES }.mapNotNull { it.id }.toSet()

        val byArtist = artistTagIds(music)
        val textCandidates = untagged.filter { it.id in music && byArtist[it.id].isNullOrEmpty() }
        val actNames = billedNames(textCandidates.mapNotNull { it.id }.toSet())
        val descriptionNames =
            textCandidates
                .mapNotNull { event -> textGenres(event, actNames[event.id].orEmpty()).takeIf { it.isNotEmpty() }?.let { event.requiredId() to it } }
                .toMap()
        val wikidataNames = wikidataGenres(music - byArtist.keys - descriptionNames.keys)
        val lastResort = textCandidates.filter { it.id !in descriptionNames && it.id !in wikidataNames }
        val unstoredNames =
            lastResort
                .mapNotNull { event ->
                    unstoredText
                        ?.get(event.id)
                        ?.let { descriptionGenres(withoutActNames(it, actNames[event.id].orEmpty())).take(MAX_TEXT_GENRES) }
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { event.requiredId() to it }
                }.toMap()
        val heldTextTags = if (unstoredText == null) heldTextTagIds(lastResort, stored) else emptyMap()
        val textNames = descriptionNames + unstoredNames
        val tagIdByName = resolveTagIds((textNames.values.flatten() + wikidataNames.values.flatten()).toSet())
        val desired: Map<Long, Map<Long, GenreTagOrigin>> =
            byArtist.mapValues { (_, tagIds) -> tagIds.associateWith { GenreTagOrigin.ARTIST } } +
                textNames.mapValues { (_, names) -> names.mapNotNull { tagIdByName[it] }.associateWith { GenreTagOrigin.DESCRIPTION } } +
                heldTextTags.mapValues { (_, tagIds) -> tagIds.associateWith { GenreTagOrigin.DESCRIPTION } } +
                wikidataNames.mapValues { (_, names) -> names.mapNotNull { tagIdByName[it] }.associateWith { GenreTagOrigin.WIKIDATA } }

        val derivedRows = stored.values.flatten().filter { it.origin != GenreTagOrigin.SOURCE.name }
        val stale = derivedRows.filter { row -> desired[row.eventId]?.get(row.genreTagId)?.name != row.origin }
        val kept = (derivedRows - stale.toSet()).map { it.eventId to it.genreTagId }.toSet()
        val toInsert =
            desired.flatMap { (eventId, tags) ->
                tags.filterKeys { (eventId to it) !in kept }.map { (tagId, origin) ->
                    EventGenreTagEntity(eventId = eventId, genreTagId = tagId, origin = origin.name)
                }
            }
        if (stale.isNotEmpty()) eventGenreTagRepository.deleteAllById(stale.mapNotNull { it.id })
        if (toInsert.isNotEmpty()) eventGenreTagRepository.saveAll(toInsert).toList()

        val outcome =
            GenreDerivation(
                fromArtists = byArtist.size,
                fromDescriptions = textNames.count { (id, _) -> desired[id].orEmpty().isNotEmpty() },
                fromWikidata = wikidataNames.size,
                inserted = toInsert.size,
                removed = stale.size
            )
        if (outcome.inserted > 0 || outcome.removed > 0) {
            logger.info {
                "Derived genre tags for ${outcome.fromArtists} event(s) from their acts, ${outcome.fromDescriptions} from their description " +
                    "and ${outcome.fromWikidata} from Wikidata: " +
                    "${outcome.inserted} added, ${outcome.removed} removed"
            }
        }
        return outcome
    }

    /**
     * The genres the event's own text names: decades its title bills as a party, the genre of a hyphenated format word in its title
     * (`Jazz-Nacht`), then the subtitle's genre words, then the description's. A subtitle is short and often a genre line, so it ranks
     * before the description (#5388). The subtitle and the description are read without the billed acts' [actNames] (#6493).
     */
    private fun textGenres(
        event: EventEntity,
        actNames: List<String>
    ): List<String> =
        (
            titleDecadeGenres(event.title, event.subtitle) +
                titleCompoundGenres(event.title, event.subtitle) +
                descriptionGenres(withoutActNames(event.subtitle, actNames)) +
                descriptionGenres(withoutActNames(event.description, actNames))
        ).distinct().take(MAX_TEXT_GENRES)

    /** The names of every act each event bills, in any role, which its text reader masks (#6493). */
    private suspend fun billedNames(eventIds: Set<Long>): Map<Long, List<String>> {
        if (eventIds.isEmpty()) return emptyMap()
        return databaseClient
            .sql(BILLED_NAMES)
            .bind("ids", eventIds.toTypedArray())
            .map { row, _ -> row.long("event_id") to requireNotNull(row.get("name", String::class.java)) { "name is NOT NULL" } }
            .all()
            .collectList()
            .awaitSingle()
            .groupBy({ it.first }, { it.second })
    }

    /**
     * The stored description tags of each [candidates] event, which nothing else tags, for a run that cannot read unstored text.
     * Such tags came from text only the import reads, so a run without that text keeps them (#5790).
     */
    private fun heldTextTagIds(
        candidates: List<EventEntity>,
        stored: Map<Long, List<EventGenreTagEntity>>
    ): Map<Long, List<Long>> =
        candidates
            .mapNotNull { event ->
                stored[event.id]
                    .orEmpty()
                    .filter { it.origin == GenreTagOrigin.DESCRIPTION.name }
                    .map { it.genreTagId }
                    .takeIf { it.isNotEmpty() }
                    ?.let { event.requiredId() to it }
            }.toMap()

    /**
     * The source tags the billed acts of each event carry elsewhere, most frequent first, at most [MAX_ARTIST_GENRES] per event.
     * An event whose stored genre is its source's house genre lends none. The house genre is stored as a source tag, so the stored
     * genre text is the one mark of it. A venue that publishes exactly its house genre's text on a night lends no tag from that night either.
     */
    private suspend fun artistTagIds(eventIds: Set<Long>): Map<Long, List<Long>> {
        if (eventIds.isEmpty()) return emptyMap()
        val houseKeys = houseGenres.bySourceType().map { (sourceType, genre) -> "$sourceType$HOUSE_KEY_SEPARATOR$genre" }
        return databaseClient
            .sql(ARTIST_TAGS)
            .bind("ids", eventIds.toTypedArray())
            .bind("house", houseKeys.toTypedArray())
            .map { row, _ -> row.long("event_id") to row.long("genre_tag_id") }
            .all()
            .collectList()
            .awaitSingle()
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, tagIds) -> tagIds.take(MAX_ARTIST_GENRES) }
    }

    /**
     * The mapped Wikidata genres of each event's billed acts, in billing order, at most [MAX_WIKIDATA_GENRES] per event. A support
     * act or a guest does not count. Only an `EXACT` row counts, so a match an operator reset does not tag with the old act's genres.
     */
    private suspend fun wikidataGenres(eventIds: Set<Long>): Map<Long, List<String>> {
        if (eventIds.isEmpty()) return emptyMap()
        return databaseClient
            .sql(WIKIDATA_ACT_GENRES)
            .bind("ids", eventIds.toTypedArray())
            .map { row, _ -> row.long("event_id") to row.get("wikidata_genres", Array<String>::class.java).orEmpty().toList() }
            .all()
            .collectList()
            .awaitSingle()
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, items) ->
                items
                    .flatten()
                    .mapNotNull { WIKIDATA_GENRES[it] }
                    .distinct()
                    .take(MAX_WIKIDATA_GENRES)
            }.filterValues { it.isNotEmpty() }
    }

    /** The id of each canonical genre name, creating a tag the vocabulary names and the table lacks. */
    private suspend fun resolveTagIds(names: Set<String>): Map<String, Long> {
        if (names.isEmpty()) return emptyMap()
        val slugByName = names.associateWith { SlugGenerator.slugify(it) }
        val missing =
            slugByName.values.toSet() -
                genreTagRepository
                    .findBySlugIn(slugByName.values)
                    .toList()
                    .map { it.slug }
                    .toSet()
        slugByName.filterValues { it in missing }.forEach { (name, slug) -> genreTagRepository.insertIfAbsent(name, slug, genreFamily(slug)?.slug) }
        val idBySlug = genreTagRepository.findBySlugIn(slugByName.values).toList().associate { it.slug to it.id }
        return slugByName.mapNotNull { (name, slug) -> idBySlug[slug]?.let { name to it } }.toMap()
    }

    private companion object {
        val MUSIC_TYPES = setOf(EventType.CONCERT, EventType.PARTY, EventType.FESTIVAL)
        const val MAX_ARTIST_GENRES = 3
        const val MAX_TEXT_GENRES = 3
        const val MAX_WIKIDATA_GENRES = 3
        const val HOUSE_KEY_SEPARATOR = "|"

        const val BILLED_NAMES =
            """
            SELECT ea.event_id, a.name
            FROM $EVENTS_SCHEMA.event_artist ea
            JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id
            WHERE ea.event_id = ANY(:ids)
            """.trimIndent()

        const val WIKIDATA_ACT_GENRES =
            """
            SELECT ea.event_id, a.wikidata_genres
            FROM $EVENTS_SCHEMA.event_artist ea
            JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id
            WHERE ea.event_id = ANY(:ids) AND ea.role NOT IN ('SUPPORT', 'GUEST')
                AND a.musicbrainz_match = 'EXACT' AND cardinality(a.wikidata_genres) > 0
            ORDER BY ea.event_id, ea.billing_order, ea.artist_id
            """.trimIndent()

        /** Ties break on the tag name, so a re-import derives the same tags. `:house` holds `source_type|house genre` keys. */
        const val ARTIST_TAGS =
            """
            SELECT ea.event_id, egt.genre_tag_id
            FROM $EVENTS_SCHEMA.event_artist ea
            JOIN $EVENTS_SCHEMA.event_artist other ON other.artist_id = ea.artist_id AND other.event_id <> ea.event_id
                AND (other.role = 'DJ') = (ea.role = 'DJ')
            JOIN $EVENTS_SCHEMA.event_genre_tag egt ON egt.event_id = other.event_id AND egt.origin = 'SOURCE'
            JOIN $EVENTS_SCHEMA.genre_tag gt ON gt.id = egt.genre_tag_id
            JOIN $EVENTS_SCHEMA.event oe ON oe.id = other.event_id
            LEFT JOIN $EVENTS_SCHEMA.event_source es ON es.id = oe.event_source_id
            WHERE ea.event_id = ANY(:ids) AND ea.role NOT IN ('SUPPORT', 'GUEST')
                AND (es.source_type || '$HOUSE_KEY_SEPARATOR' || oe.genre = ANY(:house)) IS NOT TRUE
                AND (ea.role <> 'DJ' OR oe.event_type <> 'CONCERT' OR NOT EXISTS (
                    SELECT 1 FROM $EVENTS_SCHEMA.event_artist live WHERE live.event_id = oe.id AND live.role <> 'DJ'
                ))
            GROUP BY ea.event_id, egt.genre_tag_id, gt.name
            ORDER BY ea.event_id, count(DISTINCT other.event_id) DESC, gt.name
            """.trimIndent()
    }
}

private fun io.r2dbc.spi.Row.long(column: String): Long = requireNotNull(get(column, Long::class.javaObjectType)) { "$column is NOT NULL" }

/** What [GenreDerivationService.derive] did. */
data class GenreDerivation(
    /** Events that took tags from their acts. */
    val fromArtists: Int = 0,
    /** Events that took tags from their description. */
    val fromDescriptions: Int = 0,
    /** Events that took tags from their acts' Wikidata genres. */
    val fromWikidata: Int = 0,
    /** Derived rows written. */
    val inserted: Int = 0,
    /** Derived rows deleted: the event got a source tag, or the acts or the description changed. */
    val removed: Int = 0
)
