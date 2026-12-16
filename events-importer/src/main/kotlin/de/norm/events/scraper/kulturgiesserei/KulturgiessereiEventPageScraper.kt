package de.norm.events.scraper.kulturgiesserei

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseLabelledPrices
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Reads an event's own page for the doors and start, the price line, the ticket shop, the text, the full-size image and the
 * acts the house links to its artist pages (`/kuenstler/Engerling/35`).
 *
 * - The price line reads `VVK 25 € | AK 30 € | Erm. 20 €`, or `freier Eintritt`.
 * - The box below it always holds an `AUSVERKAUFT` banner, hidden by CSS on a night with tickets, so the listing's badge
 *   decides sold out.
 * - The page's JSON-LD is not valid JSON (raw line breaks in strings, `20:00-23:00` as a time), so it is not read.
 *
 * Null when the page holds no event.
 */
class KulturgiessereiEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val head = document.selectFirst(HEAD) ?: return null
        val schedule = head.selectFirst(SCHEDULE)?.text().orEmpty()
        val start = clock(START, schedule) ?: event.startTime
        val priceLine = document.selectFirst(PRICE)?.text().blankToNull()
        val prices = parseLabelledPrices(priceLine)
        return event.copy(
            startTime = start,
            doorsTime = clock(DOORS, schedule)?.takeIf { start != null && it < start },
            description = document.selectFirst(DESCRIPTION)?.descriptionText().blankToNull() ?: event.description,
            imageUrl = document.selectFirst(IMAGE)?.absUrl("src")?.takeIf { it.startsWith("http") } ?: event.imageUrl,
            ticketUrl = ticketUrlOf(document) ?: event.ticketUrl,
            pricePresale = prices.presale,
            priceBoxOffice = prices.boxOffice,
            priceNote = priceLine?.takeIf { euroAmounts(it).size > 1 },
            free = hasFreeEntryPhrase(priceLine),
            artists = if (event.eventType == EventType.SCREENING.name) emptyList() else artistsOf(head)
        )
    }

    private fun artistsOf(head: Element): List<ScrapedArtist> =
        head
            .select(ARTIST_LINK)
            .mapNotNull { it.text().blankToNull() }
            .filterNot(::isNonArtistName)
            .distinct()
            .map { ScrapedArtist(it, ArtistRole.HEADLINER) }

    private fun ticketUrlOf(document: Document): String? =
        document
            .select(SHOP_LINK)
            .map { it.absUrl("href") }
            .firstOrNull { it.startsWith("http") && !it.contains(HOUSE_SITE) && !it.contains(BOX_OFFICES) }

    private fun clock(
        label: Regex,
        text: String
    ): LocalTime? = label.find(text)?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }

    private companion object {
        const val HEAD = "#vt"
        const val SCHEDULE = ".colstr_con"
        const val PRICE = "#vp span.preis"
        const val SHOP_LINK = "#vp a[href]"
        const val DESCRIPTION = "#bt .readableTxt"
        const val IMAGE = "#sls figure img[src]"
        const val ARTIST_LINK = "h2 a[href*=/kuenstler/]"

        /** The house's own page about ticket prices, linked beside every price. */
        const val HOUSE_SITE = "kulturgiesserei.de/"

        /** Reservix's page of box offices, linked on every night. */
        const val BOX_OFFICES = "vorverkaufsstellen"

        val DOORS = Regex("""Einlass:\s*(\d{1,2}):(\d{2})""")
        val START = Regex("""Start:\s*(\d{1,2}):(\d{2})""")
    }
}
