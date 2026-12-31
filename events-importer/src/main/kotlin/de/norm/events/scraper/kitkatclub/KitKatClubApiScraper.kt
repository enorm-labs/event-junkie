package de.norm.events.scraper.kitkatclub

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotPart
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.b2bParts
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.crewNames
import de.norm.events.scraper.firstUnpaired
import de.norm.events.scraper.hostingCrewsFromTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isProgrammeHeading
import de.norm.events.scraper.mapText
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.withTitleCrews
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for KitKatClub's event calendar API, `Community/Eventkalender/api/events.php`: `{from, to, today, range, events}`.
 *
 * - **An entry is one night**: `date`, `start` and `end` as `HH:mm`, the `title`, and four free-text fields: `lineup`, `style`,
 * `info` (printed as `Special:`) and `dresscode`, with `\r\n` line breaks. `series` and `url` name the series and its own site.
 * - **The API `id` is the identity.** A date can hold two nights: the Saturday's Tango Bizarre runs beside the CarneBall.
 * - **A line-up split across rooms labels each room**: `Main: A, B. Dragon: C. 4. Raum feat. JUNGLI ARTCAR: D`.
 * Once one label appears, only labelled sentences are read, because the unlabelled ones are prose
 * (`Disco Bizarre (ab ca. 1 Uhr) im 4. Raum, im Basement, mit …`). A line-up of one act per line is a list.
 * - **A line-up with `▪` lines names a floor on each**, `▪ DRAGON FLOOR`, and bills the `▫` lines under it there (event 394).
 * `◢◤ DRAGON feat. <crew>` opens a floor in the same way, with bare lines under it, and `◢ Awareness: <team>` bills nobody (event 16385).
 * A `w/:` line that opens such a line-up names the night's hosts, `w/: BOUDICA LONDON & SKIN MADRID`, whose floors follow:
 * they are its promoters, and a host billed under a floor stays an act.
 * - **A room or floor named for a programme item bills nobody**: `Performances: Burlesque Show, Aerial Hoop`,
 * `Interactive Stations`, `Workshop at 8pm` list shows, not acts (event 59).
 * - **A night is a party**, except a title `<act> - Live Concert`, which is a concert billing its act (event 17682).
 * - **The ticket link is a Resident Advisor URL inside `info`**, the only one the club prints.
 * - **`start` is when the doors open.** A weekend night's `info` adds a warm-up before the party, `Von 20 bis 22 Uhr` or
 * `Between 8 and 10 pm`; when it opens at `start`, its end is the party's start.
 * - **A body that is not JSON, or JSON without an `events` array, throws**, so the run fails instead of emptying the source.
 * The site answers a broken page with HTTP 200 and an HTML error message (#5808).
 */
class KitKatClubApiScraper {
    private val logger = KotlinLogging.logger {}

    /** The nights in [json]; [calendarPageUrl] is the page that renders them, one anchor per month. */
    fun scrape(
        json: String,
        calendarPageUrl: String
    ): List<ScrapedEvent> {
        val root =
            try {
                SCRAPER_JSON.readTree(json)
            } catch (e: JacksonException) {
                throw IllegalStateException("KitKatClub calendar answered a body that is not JSON: ${json.take(BODY_PREVIEW)}", e)
            }
        val events = root.path("events")
        check(events.isArray) { "KitKatClub calendar JSON carries no events array" }
        return events.toList().parseListing(logger, "KitKatClub night") { parseNight(it, calendarPageUrl) }
    }

    private fun parseNight(
        node: JsonNode,
        calendarPageUrl: String
    ): ScrapedEvent? {
        val id = node.path("id").asString("").ifBlank { null }
        val cleanedTitle = node.stringOrNull("title")?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        val eventDate = node.stringOrNull("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (id == null || title.isNullOrBlank() || eventDate == null) {
            logger.warn { "KitKatClub night '$id' lacks an id, a title or a date, skipping" }
            return null
        }
        val info = node.textLines("info")
        val opens = node.clockTime("start")
        val partyStart = opens?.let { warmUpEnd(info, it) }
        val end = node.clockTime("end")
        val lines = node.textLines("lineup")
        val hostText = hostLine(lines)
        val concertAct = LIVE_CONCERT_TITLE.matchEntire(title)?.groupValues?.get(1)

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            description = description(node, info),
            eventType = if (concertAct != null) EventType.CONCERT.name else EventType.PARTY.name,
            eventDate = eventDate,
            doorsTime = opens.takeIf { partyStart != null },
            startTime = partyStart ?: opens,
            endDate = end?.let { if (opens != null && !end.isAfter(opens)) eventDate.plusDays(1) else eventDate },
            endTime = end,
            sourceUrl = "$calendarPageUrl#kalender-${eventDate.toString().take(YEAR_MONTH_LENGTH)}",
            sourceId = "${EventSource.KITKATCLUB.sourceIdPrefix}$id",
            ticketUrl = info.firstNotNullOfOrNull { RA_EVENT_URL.find(it)?.value },
            genre = genre(node.textLines("style")),
            artists =
                lineup(if (hostText == null) lines else lines.drop(1))
                    .ifEmpty { listOfNotNull(concertAct?.let { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }) }
        ).withTitleCrews(KITKATCLUB_NAMES, hostText?.let(::hosts).orEmpty() + hostingCrewsFromTitle(title, KITKATCLUB_NAMES))
    }

    /** The motto, the notes without their bare links, then the dress code. */
    private fun description(
        node: JsonNode,
        info: List<String>
    ): String? {
        val dresscode =
            node
                .textLines("dresscode")
                .joinToString(" ")
                .ifEmpty { null }
                ?.let { "Dresscode: $it" }
        return (listOfNotNull(node.stringOrNull("motto")) + info.filterNot { BARE_URL.matches(it) } + listOfNotNull(dresscode))
            .joinToString("\n")
            .ifEmpty { null }
    }

    /** One genre list: a floor's line `Dragonfloor [Hard Techno, Schranz]` gives what its brackets hold. */
    private fun genre(lines: List<String>): String? =
        lines
            .map { line -> FLOOR_GENRES.find(line)?.groupValues?.get(1) ?: line }
            .joinToString(", ")
            .ifEmpty { null }

    /**
     * A line-up written one act per line, as a list; a line that opens a room starts a sentence, and a line
     * that ends in a colon or a comma runs on.
     */
    private fun joinLines(lines: List<String>): String =
        lines.reduce { text, line ->
            when {
                text.endsWith(':') || text.endsWith(',') -> "$text $line"
                ROOM_LABEL.matches(line) -> "${text.trimEnd('.')}. $line"
                else -> "$text, $line"
            }
        }

    /** The end of a warm-up window that opens at [opens], read from the night's notes; `null` without one. */
    private fun warmUpEnd(
        info: List<String>,
        opens: LocalTime
    ): LocalTime? =
        info
            .flatMap { WARM_UP.findAll(it) }
            .map { match -> match.destructured.let { (from, to, unit) -> clockHour(from, unit) to clockHour(to, unit) } }
            .firstOrNull { (from, _) -> from == opens.hour }
            ?.let { (_, to) -> LocalTime.of(to % HOURS_PER_DAY, 0) }

    /** An hour as printed, moved into the evening when the text says `pm`. */
    private fun clockHour(
        hour: String,
        unit: String
    ): Int = hour.toInt() + if (unit.equals("pm", ignoreCase = true) && hour.toInt() < NOON) NOON else 0

    /**
     * The acts of a line-up: read floor by floor from its first [FLOOR_HEADING] line on, and as one text before it.
     * A heading can hold its acts, `◢ <floor>: <acts>`. The lines of a floor that bills nobody are skipped.
     */
    private fun lineup(lines: List<String>): List<ScrapedArtist> {
        val firstFloor = lines.indexOfFirst(::isFloorHeading).takeIf { it >= 0 } ?: lines.size
        var floor: String? = null
        var billsActs = true
        val onFloors =
            lines.drop(firstFloor).flatMap { line ->
                var acts = line.removePrefix(ACT_MARK)
                if (isFloorHeading(line)) {
                    val heading = line.replace(FLOOR_HEADING, "").trimEnd(':')
                    val labelled = ROOM_LABEL.find(heading)
                    val label = roomName(labelled?.groupValues?.get(1) ?: heading)
                    billsActs = !isProgrammeHeading(label) && !AWARENESS.matches(label)
                    floor = label.takeUnless { it.isEmpty() || GENERIC_ROOM.matches(it) }?.let { if (it.any(Char::isLowerCase)) it else deshout(it) }
                    acts = labelled?.groupValues?.get(2).orEmpty()
                }
                if (billsActs) splitActs(acts).map { it.toArtist(floor) } else emptyList()
            }
        val lead =
            lines
                .take(firstFloor)
                .takeIf { it.isNotEmpty() }
                ?.let { parseLineup(joinLines(it)) }
                .orEmpty()
        return (lead + onFloors).distinctBy { it.name.lowercase() }
    }

    /**
     * The acts, each on the room its label names. A sentence `<room>: <acts>` opens a room; a label too
     * long to be a room (`Ebenfalls bereits ab 20 Uhr separate Veranstaltung im Basement`) drops its sentence.
     */
    private fun parseLineup(text: String): List<ScrapedArtist> {
        // The awareness team comes off first: as a label it would make the unlabelled acts beside it prose.
        val sentences =
            text
                .split(KITKAT_SENTENCE_BREAK)
                .map { it.trim() }
                .filter { sentence -> sentence.isNotBlank() && ROOM_LABEL.find(sentence)?.let { AWARENESS.matches(roomName(it.groupValues[1])) } != true }
        val labelled = sentences.mapNotNull { sentence -> ROOM_LABEL.find(sentence)?.let { it.groupValues[1] to it.groupValues[2] } }
        val segments =
            if (labelled.isEmpty()) {
                listOf(null to sentences.joinToString(". "))
            } else {
                labelled.mapNotNull { (label, acts) -> roomOf(label)?.let { room -> room.ifEmpty { null } to acts } }
            }
        return segments
            .flatMap { (room, acts) -> splitActs(acts).map { it.toArtist(room) } }
            // One act on two floors would be two rows for one (event, artist) pair; the first billing wins.
            .distinctBy { it.name.lowercase() }
    }

    /**
     * The room a label names, `""` for a label that is only a time, a generic `Weitere Decks` or `DJs`, or a bare `w/`, and `null`
     * for a label that is prose or a programme item.
     */
    private fun roomOf(label: String): String? {
        val room = roomName(label)
        return when {
            room.split(' ').count { it !in DASHES } > MAX_ROOM_WORDS || isProgrammeHeading(room) -> null
            room.isEmpty() || GENERIC_ROOM.matches(room) -> ""
            else -> room
        }
    }

    private fun splitActs(acts: String): List<SlotPart> =
        acts
            .split(',')
            .flatMap { slot ->
                b2bParts(slot, ::splitSegmentOnConjunctions)
                    .map { part ->
                        part.mapText {
                            it
                                .trim()
                                .replace(OPEN_LIST_END, "")
                                .trimEnd('.')
                                .trim('*')
                                .trim()
                        }
                    }
                    // Prose is judged before the suffix strip, which would cut a quoted title off a sentence.
                    .filter { it.text.split(WHITESPACE).size <= MAX_ACT_WORDS && !PROSE_MARK.containsMatchIn(it.text) }
                    .map { it.mapText(::stripArtistSuffix) }
                    .filter { it.text.isNotBlank() && !isNonArtistName(it.text) }
                    .firstUnpaired()
            }

    private companion object {
        /** How much of a body that is not JSON goes into the failure, enough to tell an error page. */
        const val BODY_PREVIEW = 200

        /** `2026-12` of `2026-12-05`, the calendar's month anchor. */
        const val YEAR_MONTH_LENGTH = 7

        /** The weekend warm-up: `Von 20 bis 22 Uhr` or `Between 8 and 10 pm`. */
        val WARM_UP = Regex("""\b(?:von|between)\s+(\d{1,2})\s+(?:bis|and)\s+(\d{1,2})\s*(uhr|pm)\b""", RegexOption.IGNORE_CASE)

        const val NOON = 12

        const val HOURS_PER_DAY = 24

        /** A concert the club rents out, named `<act> - Live Concert` (event 17682); every other night is a party. */
        val LIVE_CONCERT_TITLE = Regex("""^(.+?)\s+[-–—]\s+live[\s-]*(?:concert|konzert)$""", RegexOption.IGNORE_CASE)

        val RA_EVENT_URL = Regex("""https://(?:[a-z]{2}\.)?ra\.co/events/\d+""")

        val BARE_URL = Regex("""https?://\S+""")

        /** `Dragonfloor [Hard Techno, Schranz]`: the genres in the brackets. */
        val FLOOR_GENRES = Regex("""\[([^\]]+)]""")

        /**
         * A full stop that ends a sentence of the line-up, not one inside `4. Raum`, `D.J.`, `Mr. Confuse`,
         * `feat.` or `ca. 1 Uhr`: it needs two letters, a bracket or a closing quote before it.
         * An open list ends its sentence too, `Marvel Gold u.a.. Disco Bizarre …`, though a dot precedes the break.
         */
        val KITKAT_SENTENCE_BREAK = Regex("""(?<![Ff]eat|ca|Mr|Dr|St)(?<=\p{L}{2}|[)“"])\.\s+|(?<=\bu\.\s?a|\bu\.\s?a\.|\busw|\busw\.)\.\s+""")

        /** The open-list mark after a room's last act: `Marvel Gold u.a.`, `usw.`. */
        val OPEN_LIST_END = Regex("""\s+(?:u\.\s?a|usw)\.*$""")

        /** `<room>: <acts>`, the room before the first colon that is not inside a clock: `Afterhour from [9:00]: …` (#6456). */
        val ROOM_LABEL = Regex("""^((?:[^:]|(?<=\d):(?=\d)){1,60}):\s+(.+)$""")

        val GENERIC_ROOM = Regex("""(?:weitere\s+)?decks?|djs?|$LINE_UP_WORD|w/""", RegexOption.IGNORE_CASE)

        /** The label of the team that looks after the guests, who play no set. */
        val AWARENESS = Regex("""awareness(?:[\s-]*team)?""", RegexOption.IGNORE_CASE)

        const val MAX_ROOM_WORDS = 3

        /** A lone dash between two parts of a room, `Prisma Bar - Afterhour`, is not a word of it. */
        val DASHES = setOf("-", "–", "—")

        const val MAX_ACT_WORDS = 5

        /**
         * A quotation or a clock time marks prose (`Classical music at the pool „The Naked String Quartet“`), and so does
         * an act still unnamed (`secret act by *zurKlappe*`).
         */
        val PROSE_MARK = Regex("""[„“"]|\bUhr\b|\d{1,2}:\d{2}|^secret\s+acts?\b""", RegexOption.IGNORE_CASE)
    }
}

private val KITKATCLUB_NAMES = setOf("KitKat", "KitKatClub", "KitKat Club")

/** The DJ of one line-up part, on [room]. */
private fun SlotPart.toArtist(room: String?) = ScrapedArtist(name = text, role = ArtistRole.DJ, stage = room, b2bWithPrevious = b2bWithPrevious)

/** The non-blank lines of a free-text [field], each trimmed and without a list bullet. */
private fun JsonNode.textLines(field: String): List<String> =
    stringOrNull(field)
        ?.lines()
        ?.map { it.trim().removePrefix(BULLET).trim() }
        ?.filter { it.isNotBlank() }
        .orEmpty()

private fun JsonNode.clockTime(field: String): LocalTime? = stringOrNull(field)?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

private const val BULLET = "•"

/** The square or the triangles that open a floor's heading line. */
private val FLOOR_HEADING = Regex("""^[▪◢◤]+\s*""")

/** The hollow square that opens an act's line under a floor. */
private const val ACT_MARK = "▫"

private fun isFloorHeading(line: String): Boolean = FLOOR_HEADING.containsMatchIn(line)

private val HOST_LINE = Regex("""^w/:\s*(.+)$""", RegexOption.IGNORE_CASE)

/** The names after a `w/:` line that opens [lines], when floors follow it; `null` otherwise. */
private fun hostLine(lines: List<String>): String? =
    lines
        .firstOrNull()
        ?.let { line -> HOST_LINE.find(line)?.groupValues?.get(1) }
        ?.takeIf { lines.any(::isFloorHeading) }

private fun hosts(names: String): List<String> = crewNames(names) { name -> KITKATCLUB_NAMES.any { it.equals(name.trim(), ignoreCase = true) } }

/** `20-22 Uhr`, `ab 22 Uhr`, `(ab ca. 1 Uhr)`, and a clock without `Uhr`: `from [9:00]`, `from 9:00`, `(9:00)`. */
private val TIME_PHRASE =
    Regex(
        """\(?\b(?:ab\s+(?:ca\.\s*)?)?\d{1,2}(?:[:.]\d{2})?(?:\s*-\s*\d{1,2}(?:[:.]\d{2})?)?\s*Uhr\)?""" +
            """|(?:\b(?:from|ab)\s+)?[\[(]\d{1,2}:\d{2}[\])]|\b(?:from|ab)\s+\d{1,2}:\d{2}\b""",
        RegexOption.IGNORE_CASE
    )

/** The crew that runs a room for the night: `DRAGON feat. Haus of Audacity`. */
private val CURATOR_TAIL = Regex("""\s+feat\.\s.*$""", RegexOption.IGNORE_CASE)

/** A label without the crew after `feat.` and without its time slot. */
private fun roomName(label: String): String =
    label
        .replace(CURATOR_TAIL, "")
        .replace(TIME_PHRASE, " ")
        .collapseWhitespace()
