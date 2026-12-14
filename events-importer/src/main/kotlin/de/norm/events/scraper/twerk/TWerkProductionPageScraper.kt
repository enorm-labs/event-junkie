package de.norm.events.scraper.twerk

import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.textAt
import org.jsoup.nodes.Document
import java.math.BigDecimal
import java.time.LocalTime
import java.time.MonthDay
import java.time.format.DateTimeFormatter

/** What a T-Werk production page adds to each of its dates. */
data class TWerkProduction(
    val description: String?,
    val imageUrl: String?,
    /** The line under the title: `Erzähltheater mit Figuren und Objekten (4+)`. */
    val genre: String?,
    val pricePresale: BigDecimal?,
    val priceBoxOffice: BigDecimal?,
    /** The house each date plays at, by day and clock: `T-Werk`, `Waschhaus Arena`, or a theatre on tour. */
    val houses: Map<Pair<MonthDay, LocalTime>, String>
)

/**
 * Pure HTML parser for a T-Werk production page (`/produktion/<slug>`, `/gast-produktion/<slug>`),
 * shared by every date of the production. `#infobox` lists the dates under the house they play
 * at, an `h5.termin_location` before each run, with tour dates in other towns among them.
 * `Eintritt:` names the full price first, and the box office adds `Tageskasse +1 Euro` or
 * `Abendkasse +2 Euro`.
 */
class TWerkProductionPageScraper {
    fun scrape(document: Document): TWerkProduction? {
        val main = document.selectFirst("#content_main") ?: return null
        val prices = document.textAt("div.small:contains(Eintritt)")?.replace('\u00a0', ' ')
        val presale =
            prices
                ?.let { ADULT.find(it) }
                ?.groupValues
                ?.get(1)
                ?.replace(',', '.')
                ?.toBigDecimalOrNull()
        val surcharge =
            prices
                ?.let { SURCHARGE.find(it) }
                ?.groupValues
                ?.get(1)
                ?.toBigDecimalOrNull()
        return TWerkProduction(
            description = main.selectFirst(".description")?.descriptionText(),
            imageUrl = document.selectFirst("div.image > img[src*=/images/production/]")?.absUrl("src")?.blankToNull(),
            genre = main.textAt("h3.hl"),
            pricePresale = presale,
            priceBoxOffice = presale?.let { price -> surcharge?.let { price + it } ?: price },
            houses = houses(document)
        )
    }

    private fun houses(document: Document): Map<Pair<MonthDay, LocalTime>, String> {
        var house: String? = null
        val houses = mutableMapOf<Pair<MonthDay, LocalTime>, String>()
        document.select("#infobox h5.termin_location, #infobox .info_termin .month").forEach { element ->
            if (element.tagName() == "h5") {
                house = element.text().blankToNull()
            } else {
                val at = dateTime(element.text())
                val current = house
                if (at != null && current != null) houses[at] = current
            }
        }
        return houses
    }

    private fun dateTime(text: String): Pair<MonthDay, LocalTime>? {
        val match = DATE_TIME.find(text.replace(' ', ' ')) ?: return null
        val (day, month, clock) = match.destructured
        val monthOfYear = parseGermanMonthAbbreviation(month) ?: return null
        val monthDay = runCatching { MonthDay.of(monthOfYear, day.toInt()) }.getOrNull() ?: return null
        return monthDay to LocalTime.parse(clock, CLOCK)
    }

    private companion object {
        val DATE_TIME = Regex("""(\d{1,2})\.\s*(\p{L}+)\.?\s+(\d{1,2}:\d{2})\s*Uhr""")
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")

        /** The first amount after `Eintritt:`, past `Vorstellungen im T-Werk:` and `Erwachsene`. */
        val ADULT = Regex("""Eintritt:\D*?(\d+(?:[.,]\d{1,2})?)\s*(?:Euro|€)""", RegexOption.IGNORE_CASE)
        val SURCHARGE = Regex("""(?:Tages|Abend)kasse\s*\+\s*(\d+)\s*(?:Euro|€)""", RegexOption.IGNORE_CASE)
    }
}
