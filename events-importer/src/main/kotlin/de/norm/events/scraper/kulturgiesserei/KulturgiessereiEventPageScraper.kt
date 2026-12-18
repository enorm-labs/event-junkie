package de.norm.events.scraper.kulturgiesserei

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.performersListed
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Reads an event's own page for the doors and start, the price line, the ticket shop, the text, the full-size image and the
 * acts: the ones the house links to its artist pages (`/kuenstler/Engerling/35`), then the items of a list under a
 * `Line Up 2027:` heading in the text. Such a night bills local bands the house has no page for (event 19079). A play
 * bills its ensemble by the link and its cast on an `Es spielen:` line (events 19090, 19093–19095).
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
            artists = if (event.eventType == EventType.SCREENING.name) emptyList() else artistsOf(head, document.selectFirst(DESCRIPTION))
        )
    }

    private fun artistsOf(
        head: Element,
        text: Element?
    ): List<ScrapedArtist> =
        ((head.select(ARTIST_LINK) + lineupItemsOf(text)).mapNotNull { it.text().blankToNull() } + castOf(text))
            .filterNot(::isNonArtistName)
            .distinct()
            .map { ScrapedArtist(it, ArtistRole.HEADLINER) }

    /** The names on the text's `Es spielen:` line; a trailing comma closes the list. */
    private fun castOf(text: Element?): List<String> =
        text
            ?.descriptionText()
            ?.lines()
            ?.firstNotNullOfOrNull { CAST_LINE.find(it)?.groupValues?.get(1) }
            ?.let { performersListed(it.trim().trimEnd(',')) }
            ?.map { it.name }
            .orEmpty()

    /** The items of the first list after a line-up heading; an empty paragraph can stand between the two. */
    private fun lineupItemsOf(text: Element?): List<Element> =
        text
            ?.select(HEADINGS)
            ?.firstOrNull { LINEUP_HEADING.matches(it.text()) }
            ?.nextElementSiblings()
            ?.firstOrNull { it.normalName() in LISTS }
            ?.select("li")
            .orEmpty()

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
        const val HEADINGS = "h1, h2, h3, h4, h5, h6"
        val LISTS = setOf("ul", "ol")

        /** `Line Up 2027:`, `Lineup:`, `Line-up`. */
        val LINEUP_HEADING = Regex("""^\s*$LINE_UP_WORD(?:\s+\d{4})?\s*:?\s*$""", RegexOption.IGNORE_CASE)

        /** The house's own page about ticket prices, linked beside every price. */
        const val HOUSE_SITE = "kulturgiesserei.de/"

        /** Reservix's page of box offices, linked on every night. */
        const val BOX_OFFICES = "vorverkaufsstellen"

        val CAST_LINE = Regex("""^\s*Es spielen\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

        val DOORS = Regex("""Einlass:\s*(\d{1,2}):(\d{2})""")
        val START = Regex("""Start:\s*(\d{1,2}):(\d{2})""")
    }
}
