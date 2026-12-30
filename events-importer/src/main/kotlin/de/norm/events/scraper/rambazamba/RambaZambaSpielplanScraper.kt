package de.norm.events.scraper.rambazamba

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FOUR_DIGIT_CLOCK
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.weekdayDayMonth
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock

/**
 * Pure HTML parser for the RambaZamba Spielplan (`/de/spielplan`), one Kirby page under month
 * headings. A row is the `div` around a `Calendar:eventLinks` link, with `Di 22.12. 19:30` and no
 * year. The year comes from the weekday: the page slug carries a date too, but with a mistyped year
 * (`-06-02-5027`), with none (`-06-03`, even `laengsten10-03`), or not at all (`drag-it-up`).
 * The title prints one `span` per letter and an `&nbsp` between words.
 * A label can follow it after a `<br>`: `→ Premiere`, `→ Theatertag`, `→ Karaoke für alle`.
 */
class RambaZambaSpielplanScraper(
    private val clock: Clock
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("div:has(> a[g-ref=\"Calendar:eventLinks\"])")
            .parseListing(logger, "RambaZamba performance", url = baseUrl, ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val link = row.selectFirst(":scope > a[g-ref=\"Calendar:eventLinks\"]") ?: return null
        val title = link.selectFirst(":scope > span")?.let(::plainText)
        val label =
            link
                .selectFirst(":scope > br ~ span")
                ?.let(::plainText)
                ?.removePrefix(ARROW)
                ?.trim()
                .blankToNull()
        val page = link.absUrl("href").blankToNull()
        val (weekday, dayMonth, time) = row.select("div.grid > span").map { it.text() } + List(DATE_PARTS) { "" }
        val day = DAY_MONTH.find(dayMonth)
        val date = day?.let { weekdayDayMonth(weekday, it.groupValues[1].toInt(), it.groupValues[2].toInt(), clock) }
        if (title == null || page == null || date == null) {
            logger.warn { "RambaZamba row without a title, a page or a date ($title, $page, $weekday $dayMonth), skipping it" }
            return null
        }
        val startTime = parseClockPrefix(time)
        val production = productionSlug(page)
        return ScrapedEvent(
            title = title,
            eventType = (if (PARTY.containsMatchIn("$title ${label.orEmpty()}")) EventType.PARTY else EventType.SHOW).name,
            eventDate = date,
            startTime = startTime,
            sourceUrl = page,
            sourceId = "${EventSource.RAMBAZAMBA.sourceIdPrefix}$production-$date${startTime?.format(FOUR_DIGIT_CLOCK)?.let { "-$it" }.orEmpty()}",
            ticketUrl = row.attrAt("a[href*=reservix]", "href"),
            subtitle = label,
            imageUrl =
                link.attr("data-img").let {
                    IMAGE_URL
                        .findAll(it)
                        .lastOrNull()
                        ?.groupValues
                        ?.get(1)
                }
        )
    }

    companion object {
        private const val NBSP = '\u00a0'
        private const val DATE_PARTS = 3
        private const val ARROW = "→"
        private val PARTY = Regex("""\bkaraoke\b|\bparty\b""", RegexOption.IGNORE_CASE)
        private val DAY_MONTH = Regex("""^(\d{1,2})\.(\d{1,2})\.$""")
        private val IMAGE_URL = Regex(""""url"\s*:\s*"([^"]+)"""")
        private val TRAILING_DATE = Regex("""-?\d{1,2}-\d{1,2}(-\d{4})?$""")

        private fun plainText(element: Element): String? =
            element
                .text()
                .replace(NBSP, ' ')
                .collapseWhitespace()
                .blankToNull()

        /**
         * `kasimir-und-karoline` from `/de/spielplan/kasimir-und-karoline-16-01-2027`, `…-16-01` or `…16-01`: every performance
         * of a production shares its text, so the importer fetches one page per key.
         */
        fun productionSlug(page: String): String = page.trimEnd('/').substringAfterLast('/').replace(TRAILING_DATE, "")
    }
}
