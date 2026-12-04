package de.norm.events.scraper.radialsystem

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** The price of one performance, as its production page prints it. */
data class RadialsystemPrice(
    val presale: BigDecimal?,
    val note: String?
)

/** What one Radialsystem production page adds to its performances: a price per date and start, and the text a calendar row can lack. */
data class RadialsystemProduction(
    val prices: Map<Pair<LocalDate, LocalTime?>, RadialsystemPrice>,
    val description: String? = null
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent {
        val described = if (event.description.isNullOrBlank() && description != null) event.copy(description = description) else event
        val price = prices[event.eventDate to event.startTime] ?: return described
        return described.copy(pricePresale = price.presale ?: event.pricePresale, priceNote = price.note ?: event.priceNote)
    }
}

/**
 * Pure parser for a Radialsystem production page (`/de/veranstaltungen/<slug>/`). Its `datesTickets` block lists the
 * dates as `a.dateselect`, and one `Ticketpreise` box per date shown by `x-show="isAppointmentSelected(<n>)"`. A box reads
 * `42 Euro ermäßigt 30 Euro` per category. The price is the lowest full price; a line `für` one group is a concession.
 * The production's text is the `inset` box without a label; a festival's calendar rows leave their own text empty (event 16876).
 */
class RadialsystemProductionPageScraper {
    fun scrape(document: Document): RadialsystemProduction? {
        val tickets = document.selectFirst("[x-data=datesTickets]") ?: return null
        val dates = tickets.select("a.dateselect").map(::dateAndStart)
        val prices =
            tickets
                .select("div.inset:has(> p.small)")
                .mapNotNull { box ->
                    val index =
                        APPOINTMENT
                            .find(box.attr("x-show"))
                            ?.groupValues
                            ?.get(1)
                            ?.toIntOrNull() ?: return@mapNotNull null
                    val slot = dates.getOrNull(index) ?: return@mapNotNull null
                    val lines =
                        box
                            .selectFirst(".richtext p")
                            ?.descriptionText()
                            ?.lines()
                            .orEmpty()
                    slot.first?.let { (it to slot.second) to price(lines) }
                }.toMap()
        val description = document.selectFirst("div.inset.from-desktop:not(:has(> p.small)) > div.richtext")?.descriptionText()
        return RadialsystemProduction(prices, description.blankToNull())
    }

    private fun dateAndStart(link: Element): Pair<LocalDate?, LocalTime?> {
        val day = link.textAt(".mday")?.toIntOrNull()
        val month = link.textAt(".month")?.toIntOrNull()
        val year = link.textAt(".year")?.toIntOrNull()
        val date = if (day != null && month != null && year != null) dateOrNull { LocalDate.of(year, month, day) } else null
        return date to parseTime(link.textAt(".special"))
    }

    private fun price(lines: List<String>): RadialsystemPrice {
        val full = lines.filterNot { CONCESSION.containsMatchIn(it) }.flatMap { euroAmounts(it.substringBefore("ermäßigt")) }
        val note = lines.joinToString(" / ").takeIf { lines.isNotEmpty() && euroAmounts(it).size != 1 }
        return RadialsystemPrice(presale = full.minOrNull(), note = note)
    }

    private companion object {
        val APPOINTMENT = Regex("""isAppointmentSelected\((\d+)\)""")
        val CONCESSION = Regex("""\bfür\b""", RegexOption.IGNORE_CASE)
    }
}
