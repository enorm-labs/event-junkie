package de.norm.events.scraper.scheinbar

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.GERMAN_MONTH_NAMES
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.Month

/**
 * Pure HTML parser for the Scheinbar Varieté programme (`/programm/`), a ProcessWire page that lists
 * about three months under `h2.month` headings (`Oktober 2026`). Each `li` is one evening: weekday,
 * day and clock, two text lines, the box-office price, an `ausverkauft` badge, and a reservation
 * link per date.
 *
 * The two lines take two shapes. The Open Stage nights read `Open Stage Varieté präsentiert von` /
 * `<host>`: the host is the one constant act of the night and is billed. A night whose host is not named yet reads
 * `Scheinbar` / `Open Stage Varieté`: it is titled `Open Stage Varieté` and bills nobody (#5871). A guest show reads
 * `<performers>` / `<programme>`, and the performers are split from the first line. A first line
 * `<presenter> präsentiert:` bills the presenter alone, and an `& Gäste` tail bills nobody: the programme page names the guests.
 */
class ScheinbarProgrammPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val headings = document.select("h2.month")
        logger.info { "Found ${headings.size} Scheinbar month(s) on $baseUrl" }
        return headings.flatMap { heading ->
            val month = parseMonth(heading.text())
            val list = heading.nextElementSibling()?.takeIf { it.hasClass("programm_uebersicht") }
            if (month == null || list == null) {
                logger.warn { "Scheinbar month heading '${heading.text()}' has no readable programme, skipping" }
                emptyList()
            } else {
                list.select("> li").mapSkippingFailures(logger, "Scheinbar evening") { item -> parseItem(item, month) }
            }
        }
    }

    private fun parseItem(
        item: Element,
        month: Pair<Month, Int>
    ): ScrapedEvent? {
        val first = item.textAt(".prog_desc .h3") ?: return null
        val second = item.textAt(".prog_desc .h2")
        val day = item.textAt(".date_time .date")?.toIntOrNull() ?: return null
        val eventDate = LocalDate.of(month.second, month.first, day)
        val sourceUrl = item.selectFirst("a[href^=/programm/]")?.absUrl("href") ?: return null
        val host = second?.takeIf { first.endsWith(PRESENTED_BY) }
        val unhostedOpenStage = host == null && second == OPEN_STAGE
        val priceText = item.selectFirst(".preis")?.ownText()?.trim()
        val prices = AMOUNT.findAll(priceText.orEmpty()).mapNotNull { it.value.germanDecimalOrNull() }.toList()
        return ScrapedEvent(
            title =
                when {
                    host != null -> "$first $host"
                    unhostedOpenStage -> OPEN_STAGE
                    else -> first
                },
            subtitle = second.takeIf { host == null && !unhostedOpenStage },
            eventType = EventType.SHOW.name,
            eventDate = eventDate,
            startTime = parseTime(item.textAt(".date_time .time")),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.SCHEINBAR.sourceIdPrefix}$eventDate",
            ticketUrl = item.selectFirst("a.reservieren-link[href]")?.absUrl("href"),
            priceBoxOffice = prices.firstOrNull(),
            // `18,00 / 15,00 €` is the full and the reduced price.
            priceNote = priceText?.takeIf { prices.size > 1 },
            soldOut = item.selectFirst(".ausverkauft") != null,
            artists = if (unhostedOpenStage) emptyList() else billedActs(first, host)
        )
    }

    /** The host of an Open Stage night, the presenter of `<presenter> präsentiert:`, or the performers of a guest show. */
    private fun billedActs(
        first: String,
        host: String?
    ): List<ScrapedArtist> {
        val presenter = PRESENTER.matchEntire(first)?.groupValues?.get(1)
        return when {
            host != null -> listOf(ScrapedArtist(name = host))
            presenter != null -> listOf(ScrapedArtist(name = presenter))
            else -> headlinersFromTitle(first.replace(GUESTS_TAIL, ""))
        }
    }

    /** `Oktober 2026` as month and year. */
    private fun parseMonth(text: String): Pair<Month, Int>? {
        val parts = text.trim().split(' ')
        val month = GERMAN_MONTHS.indexOf(parts.first().lowercase()).takeIf { it >= 0 }?.let { Month.of(it + 1) }
        val year = parts.getOrNull(1)?.toIntOrNull()
        return if (parts.size == 2 && month != null && year != null) month to year else null
    }

    private companion object {
        const val PRESENTED_BY = "präsentiert von"
        const val OPEN_STAGE = "Open Stage Varieté"
        val PRESENTER = Regex("""(.+?)\s+präsentiert:""")
        val GUESTS_TAIL = Regex("""\s+(?:&|und)\s+Gäste\s*$""", RegexOption.IGNORE_CASE)
        val AMOUNT = Regex("""\d+,\d{2}""")
        val GERMAN_MONTHS = GERMAN_MONTH_NAMES.map { it.lowercase() }
    }
}
