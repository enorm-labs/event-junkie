package de.norm.events.scraper.stachelschweine

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.YearMonth

/**
 * Pure HTML parser for the Stachelschweine Spielplan (`/spielplan`), a Contao page that holds every
 * month on one page, one `div[data-month-panel=2027-01]` per month and the month's buttons only
 * switching panels. A `.eventim-row` is one performance: the day, the clock, the title, an `ab 32,00 €`
 * price, the programme page and a ticket-shop link. A guest show carries `data-tags="gastspiele"`.
 *
 * The house has one stage, so the date and the clock are the performance's identity.
 */
class StachelschweineSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("[data-month-panel] .eventim-row")
            .parseListing(logger, "Stachelschweine performance", url = baseUrl) { parseRow(it, baseUrl) }

    private fun parseRow(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val month = row.closest("[data-month-panel]")?.attr("data-month-panel")?.let(::yearMonthOrNull)
        val day = row.textAt(".eventim-row__daynum")?.toIntOrNull()
        val title = row.textAt(".eventim-row__title")
        val date: LocalDate? = if (month != null && day != null && month.isValidDay(day)) month.atDay(day) else null
        if (date == null || title == null) {
            logger.warn { "Stachelschweine row without a title or a date ($title, $month, $day), skipping it" }
            return null
        }
        val time = parseClockPrefix(row.textAt(".eventim-row__time"))
        val price = row.textAt(".eventim-row__price-value")
        return ScrapedEvent(
            title = title,
            eventType = if (PODCAST.containsMatchIn(title)) EventType.READING.name else EventType.COMEDY.name,
            eventDate = date,
            startTime = time,
            sourceUrl = row.selectFirst("a.eventim-row__info-btn[href]")?.absUrl("href").blankToNull() ?: baseUrl,
            sourceId = "${EventSource.STACHELSCHWEINE.sourceIdPrefix}$date-${time?.toString()?.replace(":", "") ?: "day"}",
            ticketUrl = row.selectFirst("a.eventim-row__btn[href]")?.absUrl("href").blankToNull(),
            pricePresale = parsePriceValue(price),
            // `ab 32,00 €` is the cheapest category; the figure alone would drop the "from".
            priceNote = price,
            artists = soloArtist(title)
        )
    }

    private companion object {
        /** `Frank Lüdecke „Träumt Weiter!“`, `Frank Lüdecke - Neues Programm`: a soloist's name before the programme's title. */
        val SOLO_BILLING = Regex("""^(\p{Lu}[\p{L}.'-]+(?:\s+\p{Lu}[\p{L}.'-]+){1,2})\s+(?:„|[-–]\s)""")

        val PODCAST = Regex("""(?<!\p{L})podcast(?!\p{L})""", RegexOption.IGNORE_CASE)

        fun soloArtist(title: String): List<ScrapedArtist> =
            SOLO_BILLING
                .find(title)
                ?.groupValues
                ?.get(1)
                ?.let { listOf(ScrapedArtist(name = it)) }
                .orEmpty()

        fun yearMonthOrNull(value: String): YearMonth? = runCatching { YearMonth.parse(value) }.getOrNull()
    }
}
