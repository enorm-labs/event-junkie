package de.norm.events.scraper.bogen47

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.NIGHT_ENDS
import de.norm.events.scraper.RunningOrderClock
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.SUPPORT_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotPart
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.WpRestPage
import de.norm.events.scraper.backToBackParts
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.collapseBlankLines
import de.norm.events.scraper.crewPairFromTitle
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.descriptionTextOf
import de.norm.events.scraper.firstUnpaired
import de.norm.events.scraper.hasSoldOutMarker
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.hostingCrewsFromTitle
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseTitleStatus
import de.norm.events.scraper.presentsFrameNames
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.refineConcertVenueType
import de.norm.events.scraper.splitBackToBack
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.withTitleCrews
import de.norm.events.scraper.wpRendered
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.TextNode
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * One upcoming event plus the WordPress attachment id of its poster. The listing carries only a
 * `featured_media` id, so the URL is resolved separately ([Bogen47ApiScraper.parseMedia]) and
 * applied by [AbstractBogen47WebsiteImporter]; keeping the id beside the event keeps the parser
 * I/O-free.
 */
data class Bogen47Entry(
    val event: ScrapedEvent,
    val featuredMediaId: Long?
)

/**
 * One parsed page of the `event` listing. [postCount] and [oldestDate] drive paging: the listing
 * is ordered newest-first *by event date* (see [Bogen47ApiScraper]), so a page whose oldest event
 * is past is the last one worth reading.
 */
data class Bogen47Page(
    val entries: List<Bogen47Entry>,
    override val postCount: Int,
    val oldestDate: LocalDate?
) : WpRestPage<Bogen47Entry> {
    override val items: List<Bogen47Entry> get() = entries
}

/**
 * Pure parser for the programme of a BOGEN47 venue (LARK, Fitzroy) from its WordPress REST API
 * (`/wp-json/wp/v2/event`): an Advanced Custom Fields `event` post type exposed in full, so no HTML
 * is scraped (ADR-007 §"Selector Strategy" priority 1). Both sites run the same theme.
 *
 * **The post date *is* the event date.** The theme overloads `post.date` with the show's date and
 * time, leaving `date_gmt` as the publish instant, and past ones are dropped here rather than
 * minted and discarded. Its time is what the site renders as `Doors`, so it becomes
 * [ScrapedEvent.doorsTime]; `acf.event_doors_time` is *not* used, reading `19:00` on almost every
 * post whatever the real time, which would put doors after an 18:30 start.
 *
 * **Status is written into the title.** `acf.event_status` reads `Scheduled` on every post; the
 * real marker is appended or prefixed — `Flower Face SOLD OUT`, `DOTAN (ausverkauft)`,
 * `CANCELLED: …`. It sets [ScrapedEvent.soldOut] / [ScrapedEvent.status], then is stripped.
 *
 * Support acts are in the title too, as `<act> + <act> (support)`: split on the shared co-bill
 * separators, a `(support)` marker bills that act [SUPPORT][de.norm.events.event.ArtistRole.SUPPORT].
 * Dashes are normalised first — tour tails use an en dash (`Greg Mendez – BEAUTY LAND TOUR`)
 * while [stripArtistSuffix] is keyed on the ASCII hyphen. **That tail is stripped before the
 * event is classified**, because it otherwise decides the type: a bare `club` in the keyword
 * classifier turned `LEILA – 20 SOMETHING CLUB TOUR` into a `PARTY` that lost its headliner.
 *
 * **LARK leaves `acf.event_type` blank on most posts**, so a blank one is a concert, but a title naming the sister club
 * (`Baile Trama NYE – Lark & Fitzroy`, event 14615) is a party across both clubs, whose venue names are no acts.
 *
 * **A showcase night bills its line-up in the description** (`KULTURSCHOCKTHERAPIE`, #3293):
 * three or more bullet lines (`- Sin Davis`), with only blank or punctuation lines between them,
 * are the concert's headliners in listed order, and the title, the night's name, bills no act. So are the one-name lines
 * under a `PROGRAM:` or `LINE-UP:` label (#6092), up to a blank line, a `+ Charity auction` or `♡ Hosted by:` line, or a `Label:`.
 *
 * **A release night prints a `Schedule:`** of `7:45 PM - Melvin Hein` lines, which is the bill ([scheduleLineup]).
 *
 * **A party bills only what its description names as DJs** ([partyLineup]): a timetable of `23:00–02:00: A b2b B (label)` lines,
 * each act with its set and a `(live)` slot billed LIVE, a run of `<name> @handle` lines (#4394), or a `Joining us are A and B` sentence.
 * Its title names the night, unless the description names nobody and the title bills acts ([titleBill]).
 *
 * The remaining ACF fields are unused defaults: `event_entrance_fee` is `None` throughout, and
 * `event_music_genre`, `event_card_subtitle` and the act repeater are all but always empty. A
 * description of just `TBA` is dropped.
 *
 * @param eventsUrl the venue's events page, the [ScrapedEvent.sourceUrl] of a post without a permalink.
 * @param eventTypes the venue's `acf.event_type` vocabulary beyond the shared synonyms.
 * @see AbstractBogen47WebsiteImporter for the HTTP fetch orchestrator.
 */
@Suppress("LongComment") // 35 lines: the theme writes the date, the status and the billing all into fields meant for something else.
internal class Bogen47ApiScraper(
    private val eventSource: EventSource,
    private val eventsUrl: String,
    private val eventTypes: Map<String, String>,
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses one page of the `event` listing, keeping only events on or after today.
     *
     * @param json the raw JSON body of a `/wp-json/wp/v2/event?page=<n>` response.
     * @return the upcoming events, the number of posts the page held (short-page check) and its
     * oldest event date (reached-the-past check). An unparseable or non-array body yields an
     * empty page, which stops paging.
     */
    fun scrapePage(json: String): Bogen47Page {
        val posts =
            SCRAPER_JSON
                .readTreeOrNull(json, logger) { "Failed to parse the $eventSource event listing page" }
                ?.takeIf { it.isArray }
                ?.toList()
        if (posts == null) {
            logger.warn { "$eventSource event listing page is not a JSON array; stopping" }
            return Bogen47Page(entries = emptyList(), postCount = 0, oldestDate = null)
        }

        val today = LocalDate.now(clock)
        val dates = posts.mapNotNull { parseDateTime(it.path("date").asString("")) }
        val entries =
            posts.mapSkippingFailures(logger, "a $eventSource event") { post -> parsePost(post, today) }

        return Bogen47Page(entries = entries, postCount = posts.size, oldestDate = dates.minOrNull()?.toLocalDate())
    }

    /**
     * Parses a `/wp-json/wp/v2/media?include=…` response into attachment id → image URL. Empty for
     * an unparseable body: a missing poster is worth losing, an import is not.
     */
    fun parseMedia(json: String): Map<Long, String> =
        SCRAPER_JSON
            .readTreeOrNull(json, logger) { "Failed to parse the $eventSource media response; events keep no poster" }
            ?.takeIf { it.isArray }
            ?.mapNotNull { node ->
                val id = node.path("id").asLong(0L).takeIf { it > 0 } ?: return@mapNotNull null
                val url =
                    node
                        .path("source_url")
                        .asString("")
                        .trim()
                        .takeIf { it.startsWith("http") } ?: return@mapNotNull null
                id to url
            }?.toMap()
            .orEmpty()

    private fun parsePost(
        post: JsonNode,
        today: LocalDate
    ): Bogen47Entry? {
        val id = post.path("id").asLong(0L).takeIf { it > 0 } ?: return null

        val startedAt = parseDateTime(post.path("date").asString(""))
        if (startedAt == null) {
            logger.warn { "$eventSource event $id has no parseable date, skipping" }
            return null
        }
        // The archive reaches back to 2022; only upcoming shows are worth minting.
        if (startedAt.toLocalDate() < today) return null

        val rawTitle = decodeHtmlEntities(post.wpRendered("title").orEmpty())
        if (rawTitle.isBlank()) {
            logger.warn { "$eventSource event $id has no title, skipping" }
            return null
        }

        val soldOut = hasSoldOutMarker(rawTitle)
        val status = parseTitleStatus(rawTitle) ?: EventStatus.SCHEDULED.name
        val title = cleanEventTitle(stripStatusMarkers(rawTitle)).text

        val acf = post.path("acf")
        val description =
            acf
                .stringOrNull("event_description")
                ?.let(::htmlToPlainText)
                ?.takeIf { it.isNotBlank() && !it.equals(PLACEHOLDER_DESCRIPTION, ignoreCase = true) }
        // Classify the act, not the tour: "LEILA – 20 SOMETHING CLUB TOUR" is a gig, but the shared
        // keyword classifier sees the "club" in its tour name and calls it a party.
        val actTitle = stripArtistSuffix(title)
        val eventType =
            if (eventSource == EventSource.LARK && SISTER_CLUB_NIGHT.containsMatchIn(title)) {
                EventType.PARTY.name
            } else {
                refineConcertVenueType(mapEventType(acf.stringOrNull("event_type"), eventTypes), actTitle)
            }

        return Bogen47Entry(
            event =
                ScrapedEvent(
                    title = title,
                    description = description,
                    eventType = eventType,
                    eventDate = startedAt.toLocalDate(),
                    // The site renders this time as "Doors"; it publishes no separate start time.
                    doorsTime = startedAt.toLocalTime(),
                    sourceUrl =
                        post
                            .path("link")
                            .asString("")
                            .trim()
                            .ifBlank { eventsUrl },
                    sourceId = "${eventSource.sourceIdPrefix}$id",
                    ticketUrl = acf.stringOrNull("event_tickets_url")?.takeIf { it.startsWith("http") },
                    soldOut = soldOut,
                    status = status,
                    artists =
                        if (eventType ==
                            EventType.PARTY.name
                        ) {
                            partyLineup(title, description, startedAt.toLocalDate())
                        } else {
                            artistsFrom(title, description, eventType, startedAt.toLocalDate())
                        },
                    promoters = organizers(acf.stringOrNull("event_organizer"))
                ).withCrewsOfFitzroy(),
            featuredMediaId = post.path("featured_media").asLong(0L).takeIf { it > 0 }
        )
    }

    /**
     * Fitzroy leaves `event_organizer` empty and names a night's crews in its title, `Bruits x Scam` (#5080). LARK credits
     * its organiser, so only Fitzroy reads the title.
     */
    private fun ScrapedEvent.withCrewsOfFitzroy(): ScrapedEvent =
        if (eventSource != EventSource.FITZROY) {
            this
        } else {
            withTitleCrews(FITZROY_NAMES, hostingCrewsFromTitle(title, FITZROY_NAMES).ifEmpty { crewPairFromTitle(title, FITZROY_NAMES) })
        }

    /**
     * The acts billed in a concert title, which names the act. A
     * `+ <act> (support)` part is a [SUPPORT][de.norm.events.event.ArtistRole.SUPPORT]; the rest
     * goes through the shared [headlinersFromTitle], with the `<series> w/ <acts>` frame on, so a DJ
     * night (`Hum w/ Kyle Hall b2b K15, …`) bills its acts and not the series. An epithet in quotes
     * (`Mamalia’The first lady of modern funk’`) is dropped, and `b2b` and `ft.` split a name,
     * because LARK writes `ft.` without a space. A party or other non-concert format names an event,
     * not a performer, so it yields none (mirroring `buildArtistsForEventType`).
     *
     * A [bulletedLineup] in the description replaces the title's headliners; its support acts stay. A [VERSUS_NIGHT] title bills its two sides.
     * A [labelledLineup] or a [scheduleLineup] is the whole bill, so the title names the night.
     */
    private fun artistsFrom(
        title: String,
        description: String?,
        eventType: String,
        night: LocalDate
    ): List<ScrapedArtist> {
        if (eventType != EventType.CONCERT.name) return emptyList()
        (labelledLineup(description) ?: scheduleLineup(description, night))?.let { return it }
        val supportActs =
            SUPPORT_TAIL
                .findAll(title)
                .map { ScrapedArtist(name = stripArtistSuffix(it.groupValues[1].trim()), role = ArtistRole.SUPPORT) }
                .toList()
        val billing =
            title
                .replace(SUPPORT_TAIL, " ")
                .replace(SUPPORT_ACT_MARKER, " ")
                .replace(QUOTED_EPITHET, " ")
                .replace(WHITESPACE, " ")
                .trim()
        val named =
            bulletedLineup(description) ?: unbulletedLineup(description)
                ?: VERSUS_NIGHT.matchEntire(billing)?.let { listOf(it.groupValues[1], it.groupValues[2]) }
        val headliners =
            named?.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) } ?: headlinersFromTitle(billing, unpackWithFrame = true).flatMap { act ->
                act.name
                    .split(NAME_JOINER)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map { act.copy(name = it) }
            }
        return (headliners + supportActs).filterNot { it.name.isBlank() || isNonArtistName(it.name) }
    }

    /**
     * The acts of a `Schedule:` block, or null with fewer than [MIN_LABELLED_ACTS]: the `7:45 PM - Melvin Hein` lines under the label,
     * each with its set's start (event 16329, `a night and a day double ep release party`). The last act headlines and the ones before
     * it support. A line that is no bare name bills nobody: `Doors Open`, or an item with a dash of its own, `DJ Set - James`.
     */
    private fun scheduleLineup(
        description: String?,
        night: LocalDate
    ): List<ScrapedArtist>? {
        val clock = RunningOrderClock(night)
        val acts =
            description
                .orEmpty()
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .dropWhile { !SCHEDULE_LABEL.matches(it) }
                .drop(1)
                .map { SCHEDULE_LINE.matchEntire(it) }
                .takeWhile { it != null }
                .filterNotNull()
                .mapNotNull { line ->
                    val (hour, minute, half, name) = line.destructured
                    val afternoon = if (half.equals("pm", ignoreCase = true)) HALF_DAY_HOURS else 0
                    val start = clock.slot(LocalTime.of(hour.toInt() % HALF_DAY_HOURS + afternoon, minute.ifEmpty { "0" }.toInt())).first
                    name.takeUnless { SCHEDULE_ITEM.containsMatchIn(it) || isNonArtistName(it) }?.let { it to start }
                }
        if (acts.size < MIN_LABELLED_ACTS) return null
        val (headliner, headlinerStart) = acts.last()
        return listOf(ScrapedArtist(name = headliner, role = ArtistRole.HEADLINER, setStart = headlinerStart)) +
            acts.dropLast(1).map { (name, start) -> ScrapedArtist(name = name, role = ArtistRole.SUPPORT, setStart = start) }
    }

    /** Removes the in-title status markers (and any note parenthesised right after one). */
    private fun stripStatusMarkers(title: String): String =
        title
            .replace(TITLE_STATUS_MARKER, " ")
            .replace(WHITESPACE, " ")
            .trim()
            .ifBlank { title.trim() }

    /** Parses WordPress's `yyyy-MM-dd'T'HH:mm:ss` local post date, null instead of throwing. */
    private fun parseDateTime(raw: String): LocalDateTime? {
        val cleaned = raw.blankToNull() ?: return null
        return dateOrNull { LocalDateTime.parse(cleaned) }
    }

    private companion object {
        const val PLACEHOLDER_DESCRIPTION = "TBA"

        /**
         * Either marker as punctuated in a title — optionally led by a separating dash or pipe,
         * optionally parenthesised, optionally followed by its own explanatory parenthetical
         * (`CANCELLED (follow ticket link for refunds)`) — so the whole annotation leaves the title.
         */
        val TITLE_STATUS_MARKER =
            Regex(
                """\s*[-–—|]?\s*\(?\b(?:sold\s?out|ausverkauft|cancell?ed|abgesagt)\b!?\s*\)?\s*:?(?:\s*\([^)]*\))?""",
                RegexOption.IGNORE_CASE
            )

        /** The venue's own support-act marker, trailing the act it belongs to. */
        val SUPPORT_ACT_MARKER = Regex("""\s*\(\s*(?:$SUPPORT_LABELS)\s*\)\s*""", RegexOption.IGNORE_CASE)

        /** A support act joined with `+` and marked by [SUPPORT_ACT_MARKER]: `+ Lily Seabird (support)`. */
        val SUPPORT_TAIL = Regex("""\s*\+\s*([^+]+?)\s*\(\s*(?:$SUPPORT_LABELS)\s*\)\s*""", RegexOption.IGNORE_CASE)

        /** An epithet in typographic or straight single quotes, eight characters or more. */
        val QUOTED_EPITHET = Regex("""\s*[’‘'][^’‘']{8,}[’‘']\s*""")

        /** What joins two acts inside one name: `Kyle Hall b2b K15`, `Mamalia ft.Mauricio Fleury`. */
        val NAME_JOINER = Regex("""\s+b2b\s+|\s*\bft\.\s*""", RegexOption.IGNORE_CASE)
    }
}

/**
 * The DJs a party's description names, in the venue's order: a timetable of two or more `HH:MM–HH:MM: <acts>` lines, each act
 * with its set, or else the names after `Joining us are`, up to `, alongside` or the sentence's end. A party without either bills
 * the acts of its [titleBill], or none. A timetable line splits at `b2b` only, because `Manolito & Sons` is
 * one act, and its trailing parenthesis is a label.
 */
private fun partyLineup(
    title: String,
    description: String?,
    night: LocalDate
): List<ScrapedArtist> =
    labelledLineup(description) ?: descriptionLineup(description, night).ifEmpty {
        titleBill(title).map { ScrapedArtist(name = it, role = ArtistRole.DJ, titleDerived = true) }
    }

/**
 * The acts under a `Live` and a `DJs` label line, or null with fewer than [MIN_LABELLED_ACTS]. Event 14576, `La Regla`,
 * bills `Live`, `LA MEKANICA`, `DJs`, then one DJ per line. A live act heads the bill. A line too long for a name, or
 * one that ends in a colon (`Background Infos zur Party:`), ends the block.
 */
private fun labelledLineup(description: String?): List<ScrapedArtist>? {
    var role = ArtistRole.HEADLINER
    return description
        .orEmpty()
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .dropWhile { !LINEUP_LABEL_LINE.matches(it) }
        .takeWhile { LINEUP_LABEL_LINE.matches(it) || (!it.endsWith(':') && it.split(WHITESPACE).size <= MAX_LABELLED_NAME_WORDS) }
        .mapNotNull { line ->
            val label = LINEUP_LABEL_LINE.matchEntire(line)
            if (label != null) {
                role = if (label.groupValues[1].startsWith("dj", ignoreCase = true)) ArtistRole.DJ else ArtistRole.HEADLINER
                null
            } else {
                line.takeUnless(::isNonArtistName)?.let { ScrapedArtist(name = it, role = role) }
            }
        }.takeIf { it.size >= MIN_LABELLED_ACTS }
}

/** `✩ Schedule:` on a line of its own, behind any ornament. */
private val SCHEDULE_LABEL = Regex("""\W*schedule\s*:""", RegexOption.IGNORE_CASE)

/** `⋆ 7:45 PM - Melvin Hein`: an ornament, a 12-hour time, a dash, then what happens. */
private val SCHEDULE_LINE = Regex("""\W*(1[0-2]|0?[1-9])(?::([0-5]\d))?\s*([ap]m)\s*[-–—]\s*(\S.*)""", RegexOption.IGNORE_CASE)

/** A schedule line that names no act: the doors, or a format before a dash. */
private val SCHEDULE_ITEM = Regex("""^(?:doors|einlass)\b|\s[-–—]\s""", RegexOption.IGNORE_CASE)

private const val HALF_DAY_HOURS = 12

/** A `Live` or `DJs` label on a line of its own; LARK writes it in any case and without a colon. */
private val LINEUP_LABEL_LINE = Regex("""(live|djs?)\s*:?""", RegexOption.IGNORE_CASE)

private const val MAX_LABELLED_NAME_WORDS = 4

private const val MIN_LABELLED_ACTS = 2

/**
 * The acts a title bills: a `TEMPO GALLERY presents: A, B, and C` bill ([presentsFrameNames]), the two sides of a
 * [VERSUS_NIGHT], or the acts after a [STAR_BILL]'s star or a [WITH_BILL]'s `with`. Any other title names the night, so
 * it bills nobody. The head before `with` can be the night's name (`BAILE TRAMA with …`), so it is no act.
 */
private fun titleBill(title: String): List<String> =
    presentsFrameNames(title)
        ?: VERSUS_NIGHT.matchEntire(title)?.let { listOf(it.groupValues[1], it.groupValues[2]) }
        ?: billAfter(STAR_BILL, title)
        ?: billAfter(WITH_BILL, title).orEmpty()

/** The acts listed after [frame]'s marker, or null with fewer than [MIN_STAR_BILL_ACTS]. */
private fun billAfter(
    frame: Regex,
    title: String
): List<String>? =
    frame
        .matchEntire(title.trim())
        ?.groupValues
        ?.get(1)
        ?.split(BILL_SEPARATOR)
        ?.map { it.trim() }
        ?.filterNot { it.isBlank() || isNonArtistName(it) || RESIDENTS_SLOT.matches(it) }
        ?.takeIf { it.size >= MIN_STAR_BILL_ACTS }

/** Two acts and the night's name: `HONKY DONK vs Mordorkore: Battle of the Jesterz`. Without the colon, `vs` can sit inside a band's name. */
private val VERSUS_NIGHT = Regex("""(.+?)\s+vs\.?\s+([^:]+?)\s*:\s+\S.*""", RegexOption.IGNORE_CASE)

/** `tm8.club x Dissident ★ Mama Snake, Jan Loup + residents`: the hosts, one star, then the acts. */
private val STAR_BILL = Regex("""[^★]+★\s*([^★]+)""")

/** `FILLAN with ADNS, Malingula, Matthieu P, sinkaaf` (event 14612): the night or its host, then the acts. */
private val WITH_BILL = Regex(""".+?\s+with\s+(.+)""", RegexOption.IGNORE_CASE)

/** The sister club named in a LARK title. */
private val SISTER_CLUB_NIGHT = Regex("""\bFitzroy\b|\b2 CLUBS\b""", RegexOption.IGNORE_CASE)

/** A comma or a spaced `+` between two acts of a [STAR_BILL] or a [WITH_BILL]. */
private val BILL_SEPARATOR = Regex("""\s*,\s*|\s+\+\s+""")

/** The unnamed residents closing a bill: `+ residents`. */
private val RESIDENTS_SLOT = Regex("""residents?(?:\s+djs?)?""", RegexOption.IGNORE_CASE)

/** One name after the star can be the night's subtitle, not its bill. */
private const val MIN_STAR_BILL_ACTS = 2

private fun descriptionLineup(
    description: String?,
    night: LocalDate
): List<ScrapedArtist> {
    val lines = description.orEmpty().lines().mapNotNull { TIMETABLE_LINE.matchEntire(it.trim()) }
    if (lines.size >= MIN_TIMETABLE_LINES) {
        val clock = RunningOrderClock(night, NIGHT_ENDS)
        return lines.flatMap { line ->
            val (from, to, acts) = line.destructured
            val (start, end) = clock.slot(clockTime(from), to.blankToNull()?.let(::clockTime))
            val role = if (TRAILING_PARENTHESIS.find(acts.trim())?.value?.let(LIVE_NOTE::containsMatchIn) == true) ArtistRole.LIVE else ArtistRole.DJ
            backToBackParts(acts.replace(TRAILING_PARENTHESIS, "").trim())
                .flatMap { part -> part.text.split(SLOT_PLUS).mapIndexed { index, act -> SlotPart(act.trim(), part.b2bWithPrevious || index > 0) } }
                .filterNot { it.text.isBlank() || isNonArtistName(it.text) }
                .firstUnpaired()
                .map { ScrapedArtist(name = it.text, role = role, setStart = start, setEnd = end, b2bWithPrevious = it.b2bWithPrevious) }
        }
    }
    handleLineup(description)?.let { return it }
    return JOINING_US
        .find(description.orEmpty())
        ?.groupValues
        ?.get(1)
        ?.split(PROSE_LIST_SEPARATOR)
        ?.map { it.trim() }
        ?.filterNot { it.isBlank() || isNonArtistName(it) }
        ?.map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
        .orEmpty()
}

/**
 * The DJs of the first run of [MIN_HANDLE_LINES] or more `<name> @handle [@handle…]` lines, or null when there is none. Blank lines
 * may sit inside a run; any other line ends it. The handles are dropped, and a credit (`artwork by @…`) is no act and ends the run.
 */
private fun handleLineup(description: String?): List<ScrapedArtist>? {
    val runs = mutableListOf(mutableListOf<String>())
    description
        .orEmpty()
        .lines()
        .filter { it.isNotBlank() }
        .forEach { line ->
            val name =
                HANDLE_LINE
                    .matchEntire(line.trim())
                    ?.groupValues
                    ?.get(1)
                    ?.takeUnless { CREDIT_BY.containsMatchIn(it) }
            if (name == null) runs += mutableListOf<String>() else runs.last() += name
        }
    return runs
        .firstOrNull { it.size >= MIN_HANDLE_LINES }
        ?.flatMap(::splitBackToBack)
        ?.map { it.trim() }
        ?.filterNot { it.isBlank() || isNonArtistName(it) }
        ?.map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
}

/** Fewer `<name> @handle` lines than this are a credit or a shout-out, not a line-up. */
private const val MIN_HANDLE_LINES = 3

/** `Marius Bø @handle`, or `Eliza b2b Rompa @one @two`: a name, then only handles. */
private val HANDLE_LINE = Regex("""([^@]*[\p{L}\p{N}][^@]*?)(?:\s+@[\w.]+)+""")

/** A credit's name ends in `by`: `artwork by`, `Picture shoot by`. */
private val CREDIT_BY = Regex("""\bby$""", RegexOption.IGNORE_CASE)

private fun clockTime(text: String): LocalTime = LocalTime.parse(text.replace('.', ':').padStart(CLOCK_LENGTH, '0'))

/** Fewer lines than this are a door time or an opening hour, not a running order. */
private const val MIN_TIMETABLE_LINES = 2

private const val CLOCK_LENGTH = 5

/** A slot's closing note that marks a live set: `(live)`, `(Live-Set)`. Any other note (`(dj set)`, `(melodic)`) leaves a DJ. */
private val LIVE_NOTE = Regex("""^\s*\(\s*live\b""", RegexOption.IGNORE_CASE)

/** A spaced `+` joining two acts who share one slot: `Viiaan + Lloydfears (dj set with an MC)` (#5843). */
private val SLOT_PLUS = Regex("""\s+\+\s+""")

/** `23:00–02:00: FERDI b2b Kühni (melodic)`; the end and the colon after it are optional. */
private val TIMETABLE_LINE = Regex("""(\d{1,2}[:.]\d{2})\s*(?:[–—-]\s*(\d{1,2}[:.]\d{2}))?\s*:?\s+(\D.*)""")

/** `Joining us are Eline and Carmelina, alongside our residents`: the names up to `, alongside`, a full stop or the line's end. */
private val JOINING_US = Regex("""\bJoining us (?:are|is)\s+([^.\n]+?)(?:,\s*alongside\b|[.\n]|$)""", RegexOption.IGNORE_CASE)

/** A comma or a spaced `and` between two names in a sentence; `&` stays, as it joins a duo's name. */
private val PROSE_LIST_SEPARATOR = Regex(""",\s*|\s+and\s+""", RegexOption.IGNORE_CASE)

/**
 * Renders `acf.event_description` — *markup*, not text — to a plain-text blurb. Written in
 * the WordPress editor, it arrives with `<p class="p1">` wrappers and `<a href>` links, and one
 * event's whole description is a single anchor. Stored raw those tags reached the frontend, so
 * only the visible text is kept: `<br>` and `<p>` become line breaks, an anchor collapses to
 * its label (URL dropped, the same call Frannz makes for its Markdown links), and entities
 * decode as a side effect of reading text out of the parse tree. Not [htmlParagraphText] or [descriptionTextOf]: both break
 * lines elsewhere (`PROGRAM:\nSin Davis\nLilyth` becomes one line), and [bulletedLineup] reads the lines as they come.
 */
private fun htmlToPlainText(raw: String): String {
    val fragment = Jsoup.parseBodyFragment(raw)
    fragment.select("br").forEach { it.replaceWith(TextNode("\n")) }
    fragment.select("p").forEach { it.appendChild(TextNode("\n")) }
    return fragment
        .wholeText()
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .collapseBlankLines()
}

/**
 * The acts a description lists as bullets, or null when it lists fewer than [MIN_LINEUP_BULLETS].
 * A run of bullets may hold blank lines and lines of only
 * punctuation (`--`), but any other line ends it. A trailing parenthesis is a note
 * (`GUILE (TSOL, X-Kalay)`), and `X` inside a name (`Eaven X Oceans11`) is one act.
 */
private fun bulletedLineup(description: String?): List<String>? {
    val runs = mutableListOf(mutableListOf<String>())
    description
        .orEmpty()
        .lines()
        .filter { it.contains(LETTER_OR_DIGIT) }
        .forEach { line ->
            val name = BULLET_LINE.matchEntire(line.trim())?.groupValues?.get(1)
            if (name == null) runs += mutableListOf<String>() else runs.last() += name
        }
    return runs
        .firstOrNull { it.size >= MIN_LINEUP_BULLETS }
        ?.map { it.replace(TRAILING_PARENTHESIS, "").trim() }
        ?.filterNot { it.isBlank() || isNonArtistName(it) }
}

/**
 * The acts of a description with no bullets: the name lines under the first [PROGRAM_LABEL], at least [MIN_LABELLED_ACTS] of them
 * (post 7817), only short name lines, at least [MIN_LINEUP_BULLETS] of them (event 15713), or a `With music from A, B and a secret
 * act` sentence, without the unnamed act (event 15712). A blank line, a line opening with `+` or `♡` (`+ Charity auction`), or any
 * line that is no name, such as a `Hosted by:` label, ends the labelled block. A line of prose bills nothing here.
 */
private fun unbulletedLineup(description: String?): List<String>? {
    val lines =
        description
            .orEmpty()
            .lines()
            .map { it.trim() }
    val programBlock =
        lines
            .dropWhile { !PROGRAM_LABEL.matches(it) }
            .drop(1)
            .takeWhile { it.isNotEmpty() && it.first() !in PROGRAM_END_MARKS && NAME_LINE.matches(it) }
            .takeIf { it.size >= MIN_LABELLED_ACTS }
    val nameLines =
        programBlock ?: lines.filter { it.isNotEmpty() }.takeIf { all -> all.size >= MIN_LINEUP_BULLETS && all.all(NAME_LINE::matches) }
    val names =
        nameLines ?: MUSIC_FROM
            .find(description.orEmpty())
            ?.groupValues
            ?.get(1)
            ?.split(PROSE_LIST_SEPARATOR) ?: return null
    return names
        .map { it.replace(TRAILING_PARENTHESIS, "").trim() }
        .filterNot { it.isBlank() || isNonArtistName(it) || UNNAMED_ACT.containsMatchIn(it) }
        .ifEmpty { null }
}

/** `PROGRAM:`, `Programm:`, `LINE-UP:`, `Line up:` or `Lineup:` on a line of its own. */
private val PROGRAM_LABEL = Regex("""(?:program(?:me|m)?|$LINE_UP_WORD)\s*:""", RegexOption.IGNORE_CASE)

/** The marks that open an extra after the acts: `+ Charity raffle`, `♡ Hosted by: …`. */
private const val PROGRAM_END_MARKS = "+♡"

/**
 * A trimmed line of one name of at most [MAX_LABELLED_NAME_WORDS] words and at most a trailing note in brackets, with no bullet,
 * sentence mark, colon or handle.
 */
private val NAME_LINE = Regex("""(?![-–•])(?!(?:\S+\s+){$MAX_LABELLED_NAME_WORDS}\S)[^@:.!?()]*[\p{L}\p{N}][^@:.!?()]*(?:\([^)]*\))?""")

private val MUSIC_FROM = Regex("""\bwith music (?:from|by)\s+([^.\n]+?)(?:[.\n]|$)""", RegexOption.IGNORE_CASE)

private val UNNAMED_ACT = Regex("""\bsecret\b|\bspecial guests?\b""", RegexOption.IGNORE_CASE)

/** Fewer bullets than this are a list of something else, so the title keeps the billing. */
private const val MIN_LINEUP_BULLETS = 3

private val LETTER_OR_DIGIT = Regex("""[\p{L}\p{N}]""")

/** A hyphen, en dash or bullet sign, then the name. */
private val BULLET_LINE = Regex("""[-–•]\s*(.+)""")

/** A parenthesised note closing a bullet's name. */
private val TRAILING_PARENTHESIS = Regex("""\s*\([^)]*\)$""")

/**
 * The promoters one organiser field credits. The theme writes a list in one field (`Homebound Music, BANDU,
 * Bedroomdisco and FluxFM`) or a co-hosted night as `Fitzroy x Baile Trama`; the venue's own name is dropped later,
 * at the import.
 */
internal fun organizers(field: String?): List<String> =
    field
        .orEmpty()
        .split(ORGANIZER_SEPARATOR)
        .map { it.trim() }
        .filter { it.isNotBlank() }

/** A comma, a spaced `and` or a spaced `x` between two organisers. */
private val ORGANIZER_SEPARATOR = Regex("""\s*,\s*|\s+(?:and|x)\s+""", RegexOption.IGNORE_CASE)

private val FITZROY_NAMES = setOf("Fitzroy")
