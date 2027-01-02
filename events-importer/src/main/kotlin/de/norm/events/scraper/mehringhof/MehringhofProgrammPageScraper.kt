package de.norm.events.scraper.mehringhof

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseNumericDate
import de.norm.events.scraper.performersListed
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Pure HTML parser for one month of the Mehringhof-Theater programme, a table on an IONOS
 * MyWebsite page (`/programm/`, `/programm/november-2026/`).
 *
 * Each row is `01.10. 20 Uhr` | the act and programme, linked to the ticket shop | an empty cell
 * whose background colour is the availability: green plenty, yellow few, red sold out. The table
 * is hand-edited and carries no classes, so cells are read by position. The year is not printed,
 * but a shop link's slug ends in the full date (`…-am-03-10-2026`), and its product id is the
 * performance's identity. A `keine Vorstellung` row is a dark day and is skipped, with a clock
 * (event 22818) or without; a show row without a link takes the year of the page's other rows.
 *
 * A title reads `<Act> mit <Programme>`, `<Act>: <Programme>` or a series with guests (`FUN FACTS
 * mit …`), see [mehringhofActs]. The table names no format, so a row is comedy unless its title names a concert.
 */
class MehringhofProgrammPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val rows = document.select("tr").filter { row -> row.selectFirst("td")?.text()?.let { CLOCK.containsMatchIn(it) } == true }
        logger.info { "Found ${rows.size} Mehringhof performance(s) on $baseUrl" }
        // Every row of a page is one month; a row without a shop link takes its year from one with.
        val pageYear =
            document
                .select("a[href*=/produkte/]")
                .firstNotNullOfOrNull { PRODUCT.find(it.attr("href")) }
                ?.groupValues
                ?.get(YEAR)
                ?.toInt()

        return rows.mapSkippingFailures(logger, "Mehringhof row") { row ->
            parseRow(row, baseUrl, pageYear)
        }
    }

    private fun parseRow(
        row: Element,
        pageUrl: String,
        pageYear: Int?
    ): ScrapedEvent? {
        val cells = row.select("> td")
        if (cells.size < CELLS) return null
        val title =
            cells[1]
                .text()
                .collapseWhitespace()
                .blankToNull()
                ?.takeUnless { DARK_DAY.containsMatchIn(it) } ?: return null
        val ticketUrl = cells[1].selectFirst("a[href*=/produkte/]")?.absUrl("href")
        val product = ticketUrl?.let { PRODUCT.find(it) }
        val year = product?.groupValues?.get(YEAR)?.toInt() ?: pageYear ?: return null
        val date = parseNumericDate(cells[0].text(), year) ?: return null
        val start =
            CLOCK.find(cells[0].text())?.destructured?.let { (hour, minute) ->
                LocalTime.of(hour.toInt(), minute.ifEmpty { "0" }.toInt())
            }
        return ScrapedEvent(
            title = title,
            eventType = if (CONCERT_TITLE.containsMatchIn(title)) EventType.CONCERT.name else EventType.COMEDY.name,
            eventDate = date,
            startTime = start,
            sourceUrl = ticketUrl ?: pageUrl,
            // The shop's product id where the row links one; a row without a link is keyed by its date and clock.
            sourceId = "${EventSource.MEHRINGHOF.sourceIdPrefix}${product?.groupValues?.get(1) ?: "$date-${start?.hour}"}",
            ticketUrl = ticketUrl,
            soldOut = SOLD_OUT_RED in cells[2].attr("style").replace(" ", ""),
            artists = mehringhofActs(title)
        )
    }

    private companion object {
        const val CELLS = 3
        const val YEAR = 4
        const val SOLD_OUT_RED = "background-color:rgb(255,0,0)"
        val PRODUCT = Regex("""/produkte/(\d+)-[^?#]*-am-(\d{2})-(\d{2})-(\d{4})""")

        /** `20 Uhr`, `19.30 Uhr`. */
        val CLOCK = Regex("""(\d{1,2})(?:[.:](\d{2}))?\s*Uhr""")
        val DARK_DAY = Regex("""^keine Vorstellung\b""", RegexOption.IGNORE_CASE)
    }
}

/**
 * The acts of a title. A series bills the guests after ` mit `: `FUN FACTS mit Victoria Reichelt & Maik Martschinkowsky`.
 * Any other head is the act, and what follows is its programme, also where that looks like a name: `Eva Karl Faltermeier mit
 * Ding Dong` (event 22811). The ticket page's [description] can confirm a stage name or a duo (`AHNE mit Bananen sind aus`);
 * one plain word before ` mit ` is not checked against it, because `Verprügelt mit Drachen` is a podcast.
 */
internal fun mehringhofActs(
    title: String,
    description: String? = null
): List<ScrapedArtist> {
    val head = title.substringBefore(BILLED_WITH)
    val billed = title.substringAfter(BILLED_WITH, "")
    if (billed.isNotEmpty() && SERIES.containsMatchIn(head)) return performersListed(billed.replace(ALIAS, ""))
    val confirming = description.takeUnless { billed.isNotEmpty() && PLAIN_WORD.matches(head) }
    val names = head.substringBefore(" - ").takeIf { billed.isNotEmpty() || CONCERT_TITLE.containsMatchIn(title) }
    return performersListed(names.orEmpty()).ifEmpty {
        buildArtistsForEventType(if (billed.isEmpty()) title else "$head – $billed", null, EventType.COMEDY.name, confirming)
    }
}

private const val BILLED_WITH = " mit "

/** `Max Prosa mit Wildwuchs (Konzert)`, `Dota Kehr & Regis Damasceno - Liederabend`. */
private val CONCERT_TITLE = Regex("""\b(?:Konzert|Liederabend)\b""")

/** Two shouted words or more, `FUN FACTS`, or a phrase that opens with an article, `Ein Abend`. */
private val SERIES = Regex("""^(?:Eine?\s|[^\p{Ll}\s]+(?:\s+[^\p{Ll}\s]+)+$)""")

/** A guest's other name: `Tüllin Sezgin aka Conny from the Block`. */
private val ALIAS = Regex("""\s+aka\s.*$""")

private val PLAIN_WORD = Regex("""\p{Lu}\p{Ll}+""")
