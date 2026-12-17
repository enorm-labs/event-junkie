package de.norm.events.scraper.kulturhausbabelsberg

import de.norm.events.common.stripMarkup
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.euroAmounts
import org.jsoup.nodes.Document
import java.time.LocalTime

/**
 * Reads an event's own page for the full text, the full-size image, the online shop (yesticket), the doors time and the
 * box-office price. The last two are lines in the text (`Einlasszeit 19:00 Uhr`, `Abendkasse: 12,00 Euro`). The text keeps
 * its bold and italic, and its reservation lines, with the house's phone and e-mail, are left out.
 *
 * Null when the page holds no event.
 */
class KulturhausBabelsbergEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val reader = document.selectFirst(READER) ?: return null
        val text = reader.selectFirst(TEXT)?.descriptionText(keepMarkup = true)
        val plain = text?.let(::stripMarkup).orEmpty()
        val start = event.startTime
        return event.copy(
            description = text?.let(::withoutContactLines).blankToNull() ?: event.description,
            imageUrl = reader.selectFirst(IMAGE)?.absUrl("src")?.takeIf { it.startsWith("http") } ?: event.imageUrl,
            ticketUrl = reader.selectFirst(SHOP)?.absUrl("href")?.takeIf { it.startsWith("http") } ?: event.ticketUrl,
            doorsTime =
                DOORS
                    .find(plain)
                    ?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
                    ?.takeIf { start != null && it < start },
            priceBoxOffice = BOX_OFFICE.find(plain)?.let { euroAmounts(it.value).firstOrNull() } ?: event.priceBoxOffice
        )
    }

    private fun withoutContactLines(text: String): String =
        text
            .lines()
            .filterNot { CONTACT_LINE.containsMatchIn(it) }
            .joinToString("\n")
            .replace(BLANK_RUN, "\n\n")
            .trim()

    private companion object {
        const val READER = "#event_teaser"
        const val TEXT = "div.mt-3"
        const val IMAGE = "figure img[src]"
        const val SHOP = "a[title=Online-Tickets][href]"

        val DOORS = Regex("""\bEinlass(?:zeit)?:?\s*(?:ab\s+)?(\d{1,2})[:.](\d{2})""", RegexOption.IGNORE_CASE)
        val BOX_OFFICE = Regex("""\bAbendkasse:?\s*\d[\d,]*\s*(?:€|Euro)""", RegexOption.IGNORE_CASE)

        /** A reservation or notes line: `Reservierung unter: 0331 …`, `Hinweise:`, or any line with an e-mail address. */
        val CONTACT_LINE = Regex("""Reservierung|^\s*\**\s*Hinweise:|@""", RegexOption.IGNORE_CASE)
        val BLANK_RUN = Regex("""\n{3,}""")
    }
}
