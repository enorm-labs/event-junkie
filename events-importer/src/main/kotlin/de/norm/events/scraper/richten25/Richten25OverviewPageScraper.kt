package de.norm.events.scraper.richten25

import de.norm.events.event.EventType
import de.norm.events.scraper.ENGLISH_LONG_DATE
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.endOn
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseClock
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import java.time.LocalDate

/**
 * Pure parser for the Richten25 events page, a Hostinger site builder page. The programme is a hand-written HTML
 * embed whose source sits in the `props` of the page's Astro island, not in the rendered markup: a
 * `section.event-list` with an "Upcoming Events" heading and one `li` per night.
 *
 * Each night is `<strong>October 8, 2026: </strong>` and a lineup, its sets parted by `//`. A date line can drop the comma and
 * name the start before its colon: `November 19 2026 (starts at 19:30):` (#5297). A set reads either
 * `Name, Name & Name`, which bills each musician, or `Band: members`, which bills the band. A prefix with a word such as
 * `Series`, `Special`, `Evening`, `Benefit` or `presents` names the night, not an act, so its members are billed: `Solidarity Evening in Support
 * of …: Laura.aLL, Carla Boregas, … and more..` (#3280). So does a count of sets, such as `3 SOLOS: Siri Salminen / Jean-Luc
 * Guionnet / …` (#4421), whose members a single `/` parts. The `and more..` tail announces nobody and is cut before the
 * split, because a bare `more..` would read as the band More. A set that is only a night's name bills nobody:
 * `LIMINAL Series`, `New Year's Eve Party! RSVP only!`.
 * A second embed lists past nights and is not read.
 * The text cannot tell a band from a work's title, so `Work: performers` bills the title. Such a night needs a lineup pin (ADR-042).
 * A night whose text after its first colon holds clock times is a timetable, not a lineup: `Taiwanese Music in Live Exchange:
 * Workshops: 14:30–17:30 Concert: 19:30–21:00` names no performer, so it bills nobody, keeps the name as its title, starts at the
 * `Concert:` time (#5274), or else at the date line's time, and ends at the concert's end when it names one (#5845).
 * Every other night starts at the date line's time, if it names one.
 * The page names no price or image.
 */
class Richten25OverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val embed = document.select("astro-island[props]").firstNotNullOfOrNull { upcomingEmbed(it.attr("props")) }
        if (embed == null) {
            logger.warn { "No 'Upcoming Events' embed in the Richten25 page props" }
            return emptyList()
        }
        val nights = Jsoup.parseBodyFragment(embed).select("section.event-list li:has(strong)").mapNotNull { night(it.text(), baseUrl) }
        logger.info { "Found ${nights.size} Richten25 night(s)" }
        return nights
            .groupBy { it.eventDate }
            .values
            .flatMap { sameDay -> sameDay.mapIndexed { index, event -> if (index == 0) event else event.copy(sourceId = "${event.sourceId}-${index + 1}") } }
    }

    /** The embed's HTML, found by its heading anywhere in the island's props, whose shape is the builder's. */
    private fun upcomingEmbed(props: String): String? {
        val root =
            try {
                SCRAPER_JSON.readTree(props)
            } catch (e: JacksonException) {
                logger.warn(e) { "Unreadable Astro island props on the Richten25 page" }
                return null
            }
        return strings(root).firstOrNull { "event-list" in it && UPCOMING in it }
    }

    private fun strings(node: JsonNode): Sequence<String> = if (node.isString) sequenceOf(node.asString("")) else node.asSequence().flatMap(::strings)

    private fun night(
        text: String,
        baseUrl: String
    ): ScrapedEvent? {
        val match = NIGHT.find(text.trim())
        val date = match?.let { dateOf("${it.groupValues[1]} ${it.groupValues[2]}, ${it.groupValues[3]}") }
        if (match == null || date == null) {
            logger.warn { "Richten25 night '$text' has no readable date, skipping" }
            return null
        }
        val startTime = parseClock(match.groupValues[4])
        val lineup = match.groupValues[5].trim()
        val event =
            ScrapedEvent(
                title = lineup,
                eventType = EventType.CONCERT.name,
                eventDate = date,
                sourceUrl = baseUrl,
                sourceId = "${EventSource.RICHTEN25.sourceIdPrefix}$date",
                startTime = startTime,
                artists = artistsOf(lineup)
            )
        val timetable = PREFIX.find(lineup)?.takeIf { CLOCK.containsMatchIn(it.groupValues[2]) } ?: return event
        val concert = CONCERT_TIME.find(timetable.groupValues[2])
        val concertStart = concert?.let { parseClock(it.groupValues[1]) } ?: startTime
        val concertEnd = concert?.let { parseClock(it.groupValues[2]) }
        return event.copy(
            title = timetable.groupValues[1].trim(),
            startTime = concertStart,
            endDate = concertEnd?.let { endOn(date, concertStart, it) },
            endTime = concertEnd,
            artists = emptyList()
        )
    }

    private fun dateOf(text: String): LocalDate? = dateOrNull { LocalDate.parse(text, ENGLISH_LONG_DATE) }

    private fun artistsOf(lineup: String): List<ScrapedArtist> =
        lineup
            .split(SET_SEPARATOR)
            .flatMap { set ->
                val prefixed = PREFIX.find(set)
                when {
                    prefixed == null && NAMED_NIGHT.containsMatchIn(set) -> emptyList()
                    prefixed == null -> set.replace(MORE_TAIL, "").split(MEMBER_SEPARATOR)
                    namesNoAct(prefixed.groupValues[1]) -> prefixed.groupValues[2].replace(MORE_TAIL, "").split(MEMBER_SEPARATOR)
                    else -> listOf(prefixed.groupValues[1])
                }
            }.map { it.trim() }
            .filter { it.isNotEmpty() && !isNonArtistName(it) }
            .distinct()
            .map { ScrapedArtist(name = it) }

    /** A night's name, or a count of sets such as `3 SOLOS`: either way the members after the colon are the acts. */
    private fun namesNoAct(prefix: String): Boolean = NIGHT_NAME.containsMatchIn(prefix) || FORMAT_LABEL.matches(prefix)

    private companion object {
        const val UPCOMING = "Upcoming Events"
        val NIGHT = Regex("""^([A-Z][a-z]+) (\d{1,2}),? (\d{4})(?:\s*\((?i:starts at)\s*(\d{1,2}:\d{2})\))?:\s*(.+)$""")
        val SET_SEPARATOR = Regex("""\s*//\s*""")
        val PREFIX = Regex("""^\s*([^:,&]+?):\s*(.+)$""")
        val NIGHT_NAME = Regex("""\b(?:series|special|evening|night|benefit|solidarity|festival|presents)\b""", RegexOption.IGNORE_CASE)

        /** A set that is only a night's name, `LIMINAL Series`, `XMAS Special`, `New Year's Eve Party! RSVP only!`: it names no performer. */
        val NAMED_NIGHT = Regex("""\b(?:series|special)\s*$|\brsvp\b""", RegexOption.IGNORE_CASE)
        val FORMAT_LABEL = Regex("""\d+\s+(?:solos?|duos?|trios?|sets?)""", RegexOption.IGNORE_CASE)
        val MORE_TAIL = Regex("""\s+(?:and|&)\s+more\.*\s*$""", RegexOption.IGNORE_CASE)
        val CLOCK = Regex("""\b\d{1,2}:\d{2}\b""")
        val CONCERT_TIME = Regex("""\bConcert:\s*(\d{1,2}:\d{2})(?:\s*[-–]\s*(\d{1,2}:\d{2}))?\b""", RegexOption.IGNORE_CASE)
        val MEMBER_SEPARATOR = Regex(""",\s*|\s+&\s+|\s+and\s+|\s+/\s+|\s+\+\s+""")
    }
}
