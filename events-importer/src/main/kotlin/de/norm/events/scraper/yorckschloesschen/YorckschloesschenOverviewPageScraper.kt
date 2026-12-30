package de.norm.events.scraper.yorckschloesschen

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.weekdayDayMonth
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock

/**
 * Pure parser for the Yorckschlösschen live-music page, a Jimdo site. Each night is a three-column `div.j-hgrid`.
 *
 * - **The first column holds a year-less date and a block of lines**: `Mi. 30.12.`, then the act, any `mit …`, `feat. …` or
 *   `Gast …` line, any programme line, and the style last. The weekday picks the year. The page writes Tuesday as `Die`.
 * - **The act line names one band**, `Woman in Blues and Boogie`, `Stef Rosen & The Lonesome Millionaires`, so it is not split.
 * - **The second column holds the start time and the hat**: `Beginn: 20 Uhr`, `Die Band sammelt`.
 * - **The third column holds the picture**. Most have a lightbox link to the original size.
 */
class YorckschloesschenOverviewPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> =
        document
            .select("#content_area div.j-hgrid")
            .parseListing(logger, "a Yorckschlösschen night", url = sourceUrl) { row -> parseNight(row, sourceUrl) }

    private fun parseNight(
        row: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val columns = row.select(".cc-m-hgrid-column")
        val paragraphs = columns.firstOrNull()?.select("p").orEmpty()
        val dateText =
            paragraphs
                .firstOrNull()
                ?.text()
                ?.collapseWhitespace()
                .orEmpty()
        val date =
            DATE.matchEntire(dateText)?.destructured?.let { (weekday, day, month) ->
                weekdayDayMonth(weekday.take(2), day.toInt(), month.toInt(), clock)
            }
        if (date == null) {
            logger.warn { "Yorckschlösschen night with date '$dateText' has no readable date, skipping" }
            return null
        }
        val lines = paragraphs.drop(1).flatMap(::lines)
        val act = lines.firstOrNull()?.replace(TRAILING_MIT, "")
        if (act.isNullOrBlank()) {
            logger.warn { "Yorckschlösschen night on $date has no act, skipping" }
            return null
        }
        val genre = lines.drop(1).lastOrNull()?.takeIf { STYLE_WORD.containsMatchIn(it) && !GUEST.matches(it) }
        val middle = lines.subList(1, lines.size - if (genre != null) 1 else 0)
        val programme = if (lines.first().contains(TRAILING_MIT)) listOfNotNull(middle.firstOrNull()?.let { "mit $it" }) + middle.drop(1) else middle
        val guests = programme.mapNotNull { GUEST.matchEntire(it)?.groupValues?.get(1) }.filterNot { GROUP.containsMatchIn(it) }
        val details =
            columns
                .getOrNull(1)
                ?.select("p")
                ?.flatMap(::lines)
                .orEmpty()
        val eventType = inferConcertVenueType(act)
        return ScrapedEvent(
            title = act,
            subtitle = programme.joinToString(" · ").blankToNull(),
            eventType = eventType,
            eventDate = date,
            startTime = labelledClock(details.joinToString("\n"), "beginn"),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.YORCKSCHLOESSCHEN.sourceIdPrefix}$date",
            genre = genre?.replace(PARTY, "")?.trim()?.blankToNull(),
            priceNote = details.firstOrNull { HAT.containsMatchIn(it) },
            imageUrl = columns.getOrNull(2)?.let(::picture),
            artists =
                if (NO_ACT.containsMatchIn(lines.joinToString(" "))) {
                    emptyList()
                } else {
                    listOf(ScrapedArtist(act, ArtistRole.HEADLINER)) + guests.map { ScrapedArtist(it, ArtistRole.GUEST) }
                }
        )
    }

    /** The original behind the lightbox link, or else the widest size of the `srcset`: some pictures have no link. */
    private fun picture(column: Element): String? =
        column.selectFirst("a[data-href]")?.absUrl("data-href").blankToNull()
            ?: column
                .selectFirst("img[srcset]")
                ?.attr("srcset")
                ?.split(',')
                ?.mapNotNull { SRCSET_ENTRY.matchEntire(it.trim())?.destructured }
                ?.maxByOrNull { (_, width) -> width.toInt() }
                ?.component1()

    /** The lines of a paragraph, split at its `<br>`s. */
    private fun lines(paragraph: Element): List<String> =
        paragraph
            .wholeText()
            .lines()
            .mapNotNull { it.collapseWhitespace().blankToNull() }

    private companion object {
        /** `Mi. 30.12.`, `Fr. 1.1.`, `Die 19.1.` */
        val DATE = Regex("""^(\p{L}{2,3})\.?\s+(\d{1,2})\.(\d{1,2})\.?$""")
        val TRAILING_MIT = Regex("""\s+mit$""")

        /** A guest line: `feat. Rolan Satterwhite`, `mit Anja Tschenisch`, `Gast Paula Stellar`. */
        val GUEST = Regex("""^(?:feat\.?|mit|Gast:?)\s+(.+)$""", RegexOption.IGNORE_CASE)

        /** A band's members, `Jan Hirte, K.C. Miller, Matthias Falkenau und Michael Maass`, are no guest. */
        val GROUP = Regex(""",|\s+und\s+""")

        /** The style line ends the block. A programme line such as `Teil 1` or `The King of Cool` names no style word. */
        val STYLE_WORD =
            Regex(
                """\b(?:blues|jazz|soul|rnb|r&b|rnr|funk|swing|boogie|reggae|latin|salsa|cubano|grooves?|roots|rock|gospel|folk|country)\b""",
                RegexOption.IGNORE_CASE
            )
        val PARTY = Regex("""\s*\bParty\b""", RegexOption.IGNORE_CASE)
        val SRCSET_ENTRY = Regex("""^(https?://\S+)\s+(\d+)w$""")
        val HAT = Regex("""\bsammel""", RegexOption.IGNORE_CASE)

        /** A school's end-of-term concert names its students nowhere: `Jazzschule Berlin – Semesterabschlusskonzert`. */
        val NO_ACT = Regex("""schule\b|semesterabschluss""", RegexOption.IGNORE_CASE)
    }
}
