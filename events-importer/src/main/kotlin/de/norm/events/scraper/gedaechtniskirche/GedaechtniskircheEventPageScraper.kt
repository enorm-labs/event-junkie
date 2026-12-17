package de.norm.events.scraper.gedaechtniskirche

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.endOn
import de.norm.events.scraper.euroAmounts
import org.jsoup.nodes.Document
import java.time.LocalTime

/**
 * Pure parser for an event's page, `article.detail-page`. Its text opens with fact lines (the date again,
 * `Einlass: 19 Uhr`, `Dauer: 90 Minuten`, `Tickets: 35€/29€ erm.`, a `Zum Ticketverkauf` link) before the prose.
 * The facts fill the doors, the end and the price, and stay out of the description. A blank `img` is no image.
 */
class GedaechtniskircheEventPageScraper {
    fun scrape(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val article = document.selectFirst("article.detail-page") ?: return null
        val text = article.selectFirst("div.text:not(.event-detail)")
        val lines = text?.descriptionText()?.lines().orEmpty()
        val (facts, prose) = lines.partition { line -> FACT_LINES.any { it.containsMatchIn(line) } }
        val factText = facts.joinToString("\n")
        val priceLine = TICKETS.find(factText)?.value?.trim()
        val prices = euroAmounts(priceLine)
        val doors = DOORS.find(factText)?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].ifEmpty { "0" }.toInt()) }
        val minutes =
            DURATION
                .find(factText)
                ?.groupValues
                ?.get(1)
                ?.toLong()
                ?.takeIf { it > 0 }
        val end = event.startTime?.let { start -> minutes?.let(start::plusMinutes) }
        val ticketUrl =
            text
                ?.select("a[href]")
                ?.firstOrNull { TICKET_LINK.containsMatchIn(it.text()) }
                ?.absUrl("href")
                ?.blankToNull()
        val image =
            article
                .select("img")
                .firstOrNull { it.attr("src").isNotBlank() }
                ?.absUrl("src")
        return event.copy(
            description =
                prose
                    .joinToString("\n")
                    .replace(BLANK_RUN, "\n\n")
                    .trim()
                    .blankToNull(),
            doorsTime = doors ?: event.doorsTime,
            endDate = end?.let { endOn(event.eventDate, event.startTime, it) } ?: event.endDate,
            endTime = end ?: event.endTime,
            imageUrl = image ?: event.imageUrl,
            ticketUrl = ticketUrl ?: event.ticketUrl,
            pricePresale = prices.firstOrNull() ?: event.pricePresale,
            priceNote = priceLine ?: event.priceNote,
            free = if (priceLine == null) event.free else detectFree(pricePresale = prices.firstOrNull(), priceNote = priceLine)
        )
    }

    private companion object {
        val DOORS = Regex("""^Einlass:?\s*(\d{1,2})(?:[:.](\d{2}))?\s*Uhr""", RegexOption.MULTILINE)
        val DURATION = Regex("""^Dauer:?\s*(\d{1,3})\s*Min""", RegexOption.MULTILINE)
        val TICKETS = Regex("""^(?:Tickets|Eintritt|Karten)\b.*$""", RegexOption.MULTILINE)
        val TICKET_LINK = Regex("""ticket|karten""", RegexOption.IGNORE_CASE)
        val BLANK_RUN = Regex("""\n{3,}""")

        /** The lines above the prose: the date (`Montag, 25. Januar, 20 Uhr`), the doors, the length, the price, the shop link. */
        val FACT_LINES =
            listOf(
                Regex("""^\p{L}+[.,]\s+\d{1,2}\.\s+\p{L}+,\s+\d{1,2}(?:[:.]\d{2})?\s+Uhr$"""),
                Regex("""^(?:Einlass|Dauer|Tickets|Eintritt|Karten)\b:?""", RegexOption.IGNORE_CASE),
                Regex("""^Zum Ticketverkauf$""", RegexOption.IGNORE_CASE)
            )
    }
}
