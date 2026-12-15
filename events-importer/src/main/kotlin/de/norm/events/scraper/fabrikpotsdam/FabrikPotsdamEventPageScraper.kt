package de.norm.events.scraper.fabrikpotsdam

import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.textAt
import org.jsoup.nodes.Document
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** What a fabrik Potsdam event page adds to each of its dates. */
data class FabrikPotsdamEventPage(
    val description: String?,
    val imageUrl: String?,
    val genre: String?,
    val pricePresale: BigDecimal?,
    val priceBoxOffice: BigDecimal?,
    val free: Boolean,
    /** The room of each date the page lists, by its start. */
    val rooms: Map<LocalDateTime, String>
)

/**
 * Pure HTML parser for a fabrik Potsdam event page (`/event/<id>`), one per production. The text is
 * `#maincontent`, the picture the first photo in `#imagecarousel` (a video's still comes first on
 * some pages) or, on a page with no carousel photo, the `#pagecover` above the menu. `#priceinfo`
 * names the prices in prose: `Advance sale: 16 € / red. 8 €`, `Evening box office: 17 €`, `Fee: 4 €`. The full price is the first figure after its label.
 * `#datelist` gives the room of every date, which the listing shows on some rows only.
 */
class FabrikPotsdamEventPageScraper {
    fun scrape(document: Document): FabrikPotsdamEventPage? {
        val content = document.selectFirst("#content") ?: return null
        val prices = content.textAt("#priceinfo .inner")
        val presale =
            prices
                ?.let { PRESALE.find(it) }
                ?.groupValues
                ?.get(1)
                ?.let(::euro)
        val boxOffice =
            prices
                ?.let { BOX_OFFICE.find(it) }
                ?.groupValues
                ?.get(1)
                ?.let(::euro)
        return FabrikPotsdamEventPage(
            description = content.selectFirst("#maincontent")?.descriptionText(),
            imageUrl =
                content.selectFirst("#imagecarousel a[data-type=image][href]")?.absUrl("href")?.blankToNull()
                    ?: document.selectFirst("#pagecover img[src]")?.absUrl("src")?.blankToNull(),
            genre = content.textAt("#contentheader .genre"),
            pricePresale = presale,
            priceBoxOffice = boxOffice,
            free = detectFree(pricePresale = presale, priceBoxOffice = boxOffice, priceNote = prices),
            rooms =
                content
                    .select("#datelist time[datetime]")
                    .mapNotNull { date ->
                        val start = runCatching { LocalDateTime.parse(date.attr("datetime").trim(), DATE_TIME) }.getOrNull()
                        val room = date.textAt(".location")
                        if (start != null && room != null) start to room else null
                    }.toMap()
        )
    }

    private fun euro(amount: String): BigDecimal? = amount.replace(',', '.').toBigDecimalOrNull()

    private companion object {
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /** `Advance sale:`, `Advance booking:`, and once `Advance bookin:`. */
        val PRESALE = Regex("""Advance (?:sale|book\w*):\s*(\d+(?:[.,]\d{1,2})?)\s*€""", RegexOption.IGNORE_CASE)
        val BOX_OFFICE = Regex("""(?:box office|\bFee):\s*(\d+(?:[.,]\d{1,2})?)\s*€""", RegexOption.IGNORE_CASE)
    }
}
