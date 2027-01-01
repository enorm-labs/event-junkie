package de.norm.events.scraper.paloma

import de.norm.events.common.ArtistLinkKind
import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.artistProfileLinks
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.stripLineupBracket
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.util.Locale

/**
 * Pure parser for Paloma's hand-coded `programm.php`. Each night is a block headed by a bold
 * `FREITAG 16/10 22:00` line, without a year, followed by a table of one or more party names
 * (bold cells) and the DJs under each (`td.kotti_online_td`). The year comes from the weekday.
 * The title joins the night's party names; every DJ of every party is billed. A line for a dance class or for `COMMUNITY
 * DJS` bills nobody. The cells beside a DJ's name hold the DJ's own links (#5564).
 * The time is missing while it is not set, and `00:00` is its placeholder.
 *
 * The PHP upper-cases names byte-wise, so accented letters stay lower case (`RENé LöWE`). The
 * parser upper-cases them again, and the artist normalizer de-shouts the result.
 */
class PalomaProgrammPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val headings = document.select("b").filter { HEADING.matches(it.text().collapseWhitespace()) }
        return headings.parseListing(logger, "a Paloma night") { parseNight(it, sourceUrl) }
    }

    private fun parseNight(
        heading: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val text = heading.text().collapseWhitespace()
        val match = HEADING.matchEntire(text) ?: return null
        val (weekday, day, month) = match.destructured
        val date = parseDate(day, month, weekday) ?: return null
        val block = heading.parent()?.parent() ?: error("No block around '$text'")
        val parties = block.namesIn("td > b")
        val linksByDj = block.linksByDj()
        val djs = block.namesIn(DJ_CELL).filterNot { isNonArtistName(it) || NO_ACT.containsMatchIn(it) }
        val title = parties.joinToString(TITLE_SEPARATOR).ifEmpty { djs.joinToString(", ") }.blankToNull()
        if (title == null) {
            logger.warn { "Paloma night '$text' names no party and no DJ, skipping" }
            return null
        }
        return ScrapedEvent(
            title = title,
            eventType = inferUnmarkedTitleType(title).takeUnless { it == EventType.OTHER.name } ?: EventType.PARTY.name,
            eventDate = date,
            startTime =
                match.groupValues[TIME_GROUP]
                    .blankToNull()
                    ?.let(::parseTime)
                    ?.takeUnless { it == LocalTime.MIDNIGHT },
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.PALOMA.sourceIdPrefix}$date",
            artists = djs.map { ScrapedArtist(name = stripLineupBracket(it), role = ArtistRole.DJ, links = linksByDj[it].orEmpty()) }
        )
    }

    private fun parseDate(
        day: String,
        month: String,
        weekday: String
    ): LocalDate? =
        try {
            inferYearForWeekday(MonthDay.of(month.toInt(), day.toInt()), parseGermanWeekday(weekday), clock)
        } catch (_: DateTimeException) {
            null
        }

    /** The upper-cased, distinct, non-blank texts of the cells [selector] matches. */
    private fun Element.namesIn(selector: String): List<String> = select(selector).mapNotNull { it.upperCasedName() }.distinct()

    private fun Element.upperCasedName(): String? = text().collapseWhitespace().uppercase(Locale.GERMAN).blankToNull()

    /** The profiles in the cells beside each DJ's name. A DJ named in two rows takes the links of both. */
    private fun Element.linksByDj(): Map<String, Map<ArtistLinkKind, String>> =
        select(DJ_CELL)
            .mapNotNull { cell -> cell.upperCasedName()?.let { it to cell.siblingElements().select("a[href]").eachAttr("href") } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, urls) -> artistProfileLinks(urls.flatten()) }

    private companion object {
        /** `FREITAG 16/10 22:00`, and `SONNTAG 06/12` while the time is not set. */
        val HEADING = Regex("""^(\p{L}+)\s+(\d{1,2})/(\d{1,2})(?:\s+(\d{1,2}:\d{2}))?$""")

        /** A line-up line that names no act: `HOUSE DANCE CLASS BY SONIA`, `COMMUNITY DJS`. */
        val NO_ACT = Regex("""\bclass\s+by\b|^community\s+djs$""", RegexOption.IGNORE_CASE)
        const val TIME_GROUP = 4
        const val DJ_CELL = "td.kotti_online_td"
        const val TITLE_SEPARATOR = " / "
    }
}
