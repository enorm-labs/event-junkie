package de.norm.events.scraper.bricks

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.genretag.isGenreLabel
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.crewPairFromTitle
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.hostingCrewsFromTitle
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.textLines
import de.norm.events.scraper.withTitleCrews
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay

/**
 * Bricks' Squarespace events page: one `section[data-section-id]` per night, holding a poster, a `<p>` with the weekday and
 * `31.12. 10pm`, an `h3` title over the text paragraphs, and buttons. The date has no year, so the weekday picks it.
 * A section titled `CLOSED EVENT` is a private hire, not a public night. The few nights that name their DJs do so in the
 * running text ([djsIn]).
 */
class BricksOverviewPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("section[data-section-id]:has(h3)")
            .filter { DATE_LINE.containsMatchIn(it.text()) }
            .parseListing(logger, "Bricks event section", url = baseUrl) { parseSection(it, baseUrl) }

    private fun parseSection(
        section: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val heading = section.selectFirst("h3") ?: return null
        val (title, soldOut) =
            cleanEventTitle(
                heading
                    .textLines()
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .joinToString(" – ")
            )
        if (title.isBlank()) {
            logger.warn { "Bricks event section has no title, skipping" }
            return null
        }
        if (PRIVATE_HIRE.containsMatchIn(title)) {
            logger.info { "Bricks night '$title' is a private hire, skipping" }
            return null
        }
        val dateLine = section.select("p").firstOrNull { DATE_LINE.containsMatchIn(it.text()) }
        val match = dateLine?.let { DATE_LINE.find(it.text()) }
        val eventDate = match?.let { parseDate(it, dateLine.text()) }
        if (eventDate == null) {
            logger.warn { "Bricks night '$title' has no parseable date, skipping" }
            return null
        }
        val description = description(heading)
        return ScrapedEvent(
            title = title,
            description = description,
            eventType = EventType.PARTY.name,
            eventDate = eventDate,
            startTime = startTime(match),
            imageUrl = section.attrAt("img[data-image]", "data-image")?.takeIf { it.startsWith("http") },
            sourceUrl = baseUrl,
            sourceId = EventSource.BRICKS.dateTitleId(eventDate, title),
            ticketUrl =
                section
                    .select("a[href]")
                    .firstOrNull { TICKETS_BUTTON.matches(it.text()) }
                    ?.absUrl("href")
                    ?.takeIf { it.startsWith("http") },
            soldOut = soldOut,
            artists = djsIn(description)
        ).withTitleCrews(BRICKS_NAMES, crewPairFromTitle(title, BRICKS_NAMES).ifEmpty { hostingCrewsFromTitle(title, BRICKS_NAMES) })
    }

    private fun parseDate(
        match: MatchResult,
        line: String
    ): LocalDate? {
        val monthDay =
            runCatching { MonthDay.of(match.groupValues[MATCH_MONTH].toInt(), match.groupValues[MATCH_DAY].toInt()) }.getOrNull() ?: return null
        val weekday = parseGermanWeekday(line.substringBefore(match.value).trim().substringAfterLast(' '))
        return inferYearForWeekday(monthDay, weekday, clock)
    }

    private fun startTime(match: MatchResult): LocalTime? {
        val (_, _, hour, minute, meridiem) = match.destructured
        return parseClock("$hour:${minute.ifEmpty { "00" }}", meridiem)
    }

    /**
     * The DJs of `An den Decks stehen diesmal DJ Mercico und DJ Luvtime` (event 22484), or of a list in capitals after
     * `mit`: `Hip Hop & RnB mit REL, CHOPPA und SAMZZ` (event 22480). A list that holds a style names no one.
     */
    private fun djsIn(description: String?): List<ScrapedArtist> {
        val list = description?.let { DECKS.find(it) ?: SHOUTED_LIST.find(it) } ?: return emptyList()
        val names = splitDjList(list.groupValues[1])
        return if (names.any(::isGenreLabel)) emptyList() else names.map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
    }

    /** The paragraphs that follow the title in its text block, one per paragraph. */
    private fun description(heading: Element): String? =
        heading
            .nextElementSiblings()
            .filter { it.tagName() == "p" }
            .map { it.text().trim() }
            .filter(String::isNotEmpty)
            .joinToString("\n\n")
            .ifBlank { null }
}

/** `31.12. 10pm`, `01.01. 11pm`, `09.01. 11:30pm`. */
private val DATE_LINE = Regex("""\b(\d{1,2})\.(\d{1,2})\.\s+(\d{1,2})(?::(\d{2}))?\s*([ap])\.?m\b""", RegexOption.IGNORE_CASE)
private const val MATCH_DAY = 1
private const val MATCH_MONTH = 2

/** The title Bricks gives a night the club is hired out for: `CLOSED EVENT :(`. */
private val PRIVATE_HIRE = Regex("""^closed\s+event\b""", RegexOption.IGNORE_CASE)

private val TICKETS_BUTTON = Regex("""\s*tickets?\s*""", RegexOption.IGNORE_CASE)

/** One `DJ <Name>`, its name one or two words. */
private const val DJ_NAME = """DJ\s+[\p{Lu}\d][\p{L}\d.'’-]*(?:\s+\p{Lu}[\p{L}\d.'’-]*)?"""

private const val LIST_JOIN = """(?:\s*,\s*|\s+(?:und|&)\s+)"""

/** `An den Decks stehen diesmal DJ Mercico und DJ Luvtime`. */
private val DECKS = Regex("""An den Decks\b[^.!?\n]{0,40}?\b($DJ_NAME(?:$LIST_JOIN$DJ_NAME)*)""")

private const val SHOUTED_NAME = """\p{Lu}[\p{Lu}\d]{2,}(?![\p{L}\d])"""

/** Two or more names in capitals after `mit`. */
private val SHOUTED_LIST = Regex("""\bmit\s+($SHOUTED_NAME(?:$LIST_JOIN$SHOUTED_NAME)+)""")

private val BRICKS_NAMES = setOf("Bricks", "Bricks Berlin", "Bricks Club Berlin")
