package de.norm.events.scraper.ohm

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.B2B_SEPARATOR
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.crewPairFromTitle
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.hostingCrewsFromTitle
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelNightCrew
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stripLineupBracket
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLinesAt
import de.norm.events.scraper.withTitleCrews
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate
import java.time.MonthDay

/**
 * Pure HTML parser for OHM Berlin's home-page programme.
 *
 * The whole upcoming programme is a `ul.event-list`, each `li.event-item` carrying an
 * `.event-date` (`31/07`), an `.event-time` (`23:00`), an `.event-title` and a `<br>`-separated
 * `.event-lineup` of DJs, and an `.event-poster` image (#1777). No per-event URLs, prices or ticket
 * links, so this page is the whole source and `sourceId` is the resolved date plus slugified title.
 * The poster appears twice; the copy under `.event-item-hidden` is the mobile layout's and is not read.
 *
 * **The date carries no year and no weekday.** The year comes from [inferYearForWeekday]'s
 * weekday-less path — the occurrence nearest today — so a night that has just happened stays in
 * the current year rather than rolling twelve months forward. The venue leaves the night in
 * progress on the page until it is over, exactly the case that rule protects.
 *
 * @see OhmWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://ohmberlin.com/">OHM Berlin</a>
 */
class OhmOverviewPageScraper(
    /** Clock for year inference on the year-less dates; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events from the programme page, one per listed night.
     *
     * @param baseUrl the URL the document was fetched from; every event's `sourceUrl`, since no
     * per-event pages exist.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val items = document.select("ul.event-list li.event-item")
        return items.parseListing(logger, "OHM event item") { item ->
            parseItem(item, baseUrl)
        }
    }

    /** Parses one `li.event-item` into a [ScrapedEvent], or `null` without a title or date. */
    private fun parseItem(
        item: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val rawTitle = item.textAt(".event-title")
        if (rawTitle == null) {
            logger.warn { "OHM event item has no title, skipping" }
            return null
        }
        val cleanedTitle = cleanEventTitle(rawTitle)
        val title = cleanedTitle.text
        val eventDate = parseEventDate(item.textAt(".event-date"))
        if (eventDate == null) {
            logger.warn { "OHM event '$title' has no parseable date, skipping" }
            return null
        }

        return ScrapedEvent(
            title = title,
            // Every OHM night is a DJ programme; the venue publishes no categories.
            eventType = EventType.PARTY.name,
            // The venue names no style, but it programmes techno, so the venue is the default (as Tresor's rooms are).
            eventDate = eventDate,
            startTime = parseTime(item.textAt(".event-time")),
            imageUrl = item.imgSrcAt(".event-poster img"),
            // No per-event pages, so the listing itself is the canonical URL.
            sourceUrl = baseUrl,
            sourceId = EventSource.OHM.dateTitleId(eventDate, title),
            soldOut = cleanedTitle.soldOut,
            artists = parseLineup(item, title)
        ).withTitleCrews(
            OHM_NAMES,
            hostingCrewsFromTitle(title, OHM_NAMES)
                .ifEmpty { crewPairFromTitle(title, OHM_NAMES) }
                .ifEmpty { labelNightCrew(title, OHM_NAMES) }
        )
    }

    /**
     * Resolves the year-less `DD/MM` date. `null` when missing or not a day/month pair.
     */
    private fun parseEventDate(text: String?): LocalDate? {
        val match = DAY_MONTH_PATTERN.find(text.orEmpty())
        val monthDay =
            match?.let {
                runCatching { MonthDay.of(it.groupValues[2].toInt(), it.groupValues[1].toInt()) }.getOrNull()
            }
        // No weekday is rendered, so the null-weekday path applies: the occurrence nearest today.
        return monthDay?.let { inferYearForWeekday(it, weekday = null, clock = clock) }
    }

    /**
     * The roster from the `<br>`-separated `.event-lineup` block. The *title* is a party or
     * collective name (`"Ouch x FemmeDecks"`), never an act, so not minted. A bracket annotates
     * a line (#1756): `(Live Painting)` or `(Art Exhibition)` is not a music act and is dropped,
     * `(OPERA live)` bills a `LIVE` act, every other line a `DJ`. The bracket comes off the name.
     *
     * A night in parts heads each part with its start (`Panel Talk [ 20:00 ]`, `Club [ 22:00 ]`).
     * A heading is never an act, and the lines under a talk heading are speakers, not DJs.
     * A night that mixes disciplines heads them with `::` instead: see [musicLines].
     *
     * A line wholly in square
     * brackets (`[ All Night Long ]`) is a set note on the line above, never a performer (#2417).
     * A set length in round brackets (`Pariah (4h set)`) comes off the act, or it mints a second one (#2439).
     * A room heading its acts in brackets (`Vorraum (Harba & Delta Division Live)`) bills each act on that stage.
     * A guest or resident slot (`+ Guest 1`, `Surprise Resident`) is a placeholder, never an act (#3512, #5763).
     * A trailing `/` is the venue's punctuation (`Rabih Beaini/`, `TBA/`), a `& friends` names nobody, and a credit
     * opening `Live Visuals by` is not a music act (#4505).
     */
    private fun parseLineup(
        item: Element,
        title: String
    ): List<ScrapedArtist> {
        var inTalk = false
        return musicLines(item.textLinesAt(".event-lineup").map { it.replace(TRAILING_SLASH, "") }, title)
            .filter { line ->
                val heading = SECTION_HEADING.containsMatchIn(line)
                if (heading) inTalk = TALK_HEADING.containsMatchIn(line)
                !heading && !inTalk
            }.filterNot { SET_NOTE.matches(it) }
            .map { it.replace(SET_LENGTH_NOTE, "").replace(FRIENDS_TAIL, "").trim() }
            .flatMap { it.split(SPECIAL_GUEST_JOIN) }
            .filterNot { isNonArtistName(it) || NON_MUSIC_ANNOTATION.containsMatchIn(it) || GUEST_SLOT.matches(it) || VISUALS_CREDIT.containsMatchIn(it) }
            .flatMap(::lineupEntries)
            .filterNot { isNonArtistName(it.name) }
    }

    /**
     * The lines under a `:: music` heading, when a night has `::` headings at all (#4505). The lines above the first
     * heading are a tagline (`a greeting to a shadow...`) and the lines under `:: art` are visual artists. A night
     * with no such heading is every line.
     */
    private fun musicLines(
        lines: List<String>,
        title: String
    ): List<String> {
        if (lines.none { it.startsWith(DISCIPLINE_HEADING_MARK) }) return lines
        var inMusic = false
        val music =
            lines.filter { line ->
                val heading = line.startsWith(DISCIPLINE_HEADING_MARK)
                if (heading) inMusic = MUSIC_HEADING.containsMatchIn(line)
                !heading && inMusic
            }
        if (music.isEmpty()) logger.warn { "OHM night '$title' has :: headings and no act under a music heading, billing nobody" }
        return music
    }

    private fun lineupEntries(line: String): List<ScrapedArtist> {
        val room = ROOM_GROUP.matchEntire(line)
        if (room == null) {
            val role = if (LIVE_ANNOTATION.containsMatchIn(line)) ArtistRole.LIVE else ArtistRole.DJ
            return actsOfLine(stripLineupBracket(line)).map { ScrapedArtist(it, role) }
        }
        val (stage, acts) = room.destructured
        val role = if (LIVE_WORD.containsMatchIn(acts)) ArtistRole.LIVE else ArtistRole.DJ
        return splitSegmentOnConjunctions(acts).map { ScrapedArtist(stripLineupBracket(it.replace(LIVE_WORD, "")), role, stage = stage) }
    }

    /**
     * [name] cut into its co-billed acts. A `b2b` line stays whole here: the import boundary splits it, and the pair on
     * either side of the `b2b` is one slot (`Shuray & Walle b2b Naomi`).
     */
    private fun actsOfLine(name: String): List<String> = if (B2B_SEPARATOR.containsMatchIn(name)) listOf(name) else splitSegmentOnConjunctions(name)
}

/** A bracket naming a contribution that is not music: `(Live Painting)`, `(Sonic Visual Installation)`, `(Art Exhibition)`. */
private val NON_MUSIC_ANNOTATION =
    Regex("""\([^()]*\b(?:painting|visuals?|installation|vjs?|art|exhibition|sculpture|photography)\b[^()]*\)""", RegexOption.IGNORE_CASE)

/** A line crediting the visuals: `Live Visuals by Traynor`. */
private val VISUALS_CREDIT = Regex("""^(?:live\s+)?visuals?\s+by\b""", RegexOption.IGNORE_CASE)

/** What opens a heading over one discipline of a night: `:: music`, `:: art`. */
private const val DISCIPLINE_HEADING_MARK = "::"

/** A `::` heading whose lines are acts. */
private val MUSIC_HEADING = Regex("""\bmusi[ck]\b""", RegexOption.IGNORE_CASE)

/** The venue's punctuation at the end of a line: `Rabih Beaini/`. `AC/DC` keeps its slash. */
private val TRAILING_SLASH = Regex("""\s*/+\s*$""")

/** A `& friends` that names nobody, before the end of the line or a bracket: `Tim Reaper & friends`. */
private val FRIENDS_TAIL = Regex("""\s+(?:&|\+|and|und)\s+friends(?=\s*(?:\(|$))""", RegexOption.IGNORE_CASE)

/** A guest joined to the act before it, outside a bracket: `Viiaan, special guest Dakn`. */
private val SPECIAL_GUEST_JOIN = Regex("""\s*,\s*special\s+guests?:?\s+(?![^()]*\))""", RegexOption.IGNORE_CASE)

/** An unnamed guest or resident slot: `+ Guest 1`, `Guests`, `+Special Guest`, `Surprise Resident`. `Guest Lister` is an act. */
private val GUEST_SLOT = Regex("""\+?\s*(?:(?:special|surprise|secret)\s+)?(?:guests?|residents?)(?:\s*\d+)?""", RegexOption.IGNORE_CASE)

/** A line wholly in square brackets: `[ All Night Long ]`, a note on the set billed above it. */
private val SET_NOTE = Regex("""\s*\[[^\[\]]*]\s*""")

/** A trailing set length: `(4h set)`, `(4 hours)`, `(all night long)`. */
private val SET_LENGTH_NOTE =
    Regex(
        """\s*\(\s*(?:\d+(?:[.,]\d+)?\s*(?:h|hrs?|hours?|std\.?|stunden)(?:\s+set)?|all\s+(?:night|day)\s+long)\s*\)\s*$""",
        RegexOption.IGNORE_CASE
    )

/** A line heading one part of the night with its start time: `Club [ 22:00 ]`. */
private val SECTION_HEADING = Regex("""\[\s*\d{1,2}[:.]\d{2}\s*]\s*$""")

/** A heading whose part is spoken, not played: `Panel Talk [ 20:00 ]`. */
private val TALK_HEADING = Regex("""\b(?:talk|panel|lecture|discussion|vortrag|gespräch|lesung)\b""", RegexOption.IGNORE_CASE)

/** A room of the club in front of the acts it hosts: `Vorraum (Harba & Delta Division Live)`. */
private val ROOM_GROUP = Regex("""^(Vorraum)\s*\((.+)\)\s*$""", RegexOption.IGNORE_CASE)

/** A trailing `Live` on an act inside a [ROOM_GROUP]. */
private val LIVE_WORD = Regex("""\s+live\s*$""", RegexOption.IGNORE_CASE)

/** A bracket marking a live act: `(OPERA live)`, `(live)`. */
private val LIVE_ANNOTATION = Regex("""\([^()]*\blive\b[^()]*\)""", RegexOption.IGNORE_CASE)

/** The year-less `DD/MM` date rendering, tolerating single-digit parts. */
private val DAY_MONTH_PATTERN = Regex("""(\d{1,2})\s*/\s*(\d{1,2})""")

/** Tresor shares the building and co-hosts nights here, so it is the house too (#5080). */
private val OHM_NAMES = setOf("OHM", "Tresor")
