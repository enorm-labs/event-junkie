package de.norm.events.scraper.pfefferbergtheater

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.schemaOffers
import de.norm.events.scraper.stringOrNull
import org.jsoup.nodes.Document
import java.math.BigDecimal
import java.net.URI

/** What a Pfefferberg Theater production page adds to its performances. */
data class PfefferbergTheaterProduction(
    val description: String?,
    val imageUrl: String?,
    val ticketUrl: String?,
    /** A guest show's flat door price, `Einheitspreis von 25,- € an der Abendkasse`; the house's own productions state none. */
    val priceBoxOffice: BigDecimal?,
    /** The audience line when it names a family or a school show, which EVENT_SCOPE.md §3.5 marks `for-children`. */
    val childrensAudience: String?
)

/**
 * Pure HTML parser for a production page (`/spielplan/kalender/<slug>/`), which all its dates share. The
 * text is the first `.richtext` under `main`, often German then an `ENGLISH VERSION`. The JSON-LD is read for the
 * offer link only: it cuts the text short, and a text with a line break makes it unparseable. A Märchen im Glaspalast page
 * states its audience in one line of the text: `Märchen für ALLE – Zutritt ab 4 Jahren`, `Schulvorstellung ab 4
 * Jahren`, `Nur für Erwachsene – Zutritt ab 14 Jahren`. The words decide, not the age: an adults-only comical is
 * `Zutritt ab 12 Jahren`.
 *
 * The text keeps its bold and italic (#6023): its prose has real emphasis (`Drehbuch von **Marion Brasch** nach ihrem
 * gleichnamigen Roman`), and the bold play titles and `Es spielen:` labels come with it. The audience reader takes the
 * plain copy.
 *
 * The ticket link is the billeto button of the house's own productions. A guest company sells in its own shop and
 * shows no button, so its link is the JSON-LD offer's `url` (#7325). When the block does not parse, the link is
 * read from its raw text. The organisation's `url`, the house's own site, is never a ticket link.
 */
class PfefferbergTheaterProductionPageScraper {
    fun scrape(document: Document): PfefferbergTheaterProduction {
        val description = htmlParagraphText(document.selectFirst("main .richtext")?.html(), keepMarkup = true)
        val plainDescription = stripMarkupOrNull(description)
        return PfefferbergTheaterProduction(
            description = description,
            imageUrl = document.selectFirst("main .slickgal img[data-lazy]")?.absUrl("data-lazy")?.blankToNull(),
            ticketUrl = document.selectFirst("main a.button[href*=billeto.net]")?.absUrl("href")?.blankToNull() ?: offerUrl(document),
            // A guest show states its door price in the ticket notes, a later `.richtext` than the text.
            priceBoxOffice =
                FLAT_DOOR_PRICE
                    .find(document.select("main .richtext").text().replace('\u00a0', ' '))
                    ?.let { euroAmounts(it.groupValues[1]).firstOrNull() },
            // The house sets a no-break space inside the line (`Schulvorstellung\u00a0ab 4 Jahren`).
            childrensAudience =
                plainDescription
                    ?.lines()
                    ?.map { it.replace('\u00a0', ' ') }
                    ?.firstOrNull { AUDIENCE.containsMatchIn(it) }
                    ?.takeIf { CHILDRENS_AUDIENCE.containsMatchIn(it) }
        )
    }

    private fun offerUrl(document: Document): String? {
        val parsed = document.jsonLdEvents().flatMap { it.schemaOffers() }.mapNotNull { it.stringOrNull("url") }
        return parsed.firstOrNull(::isShopUrl)
            ?: document.select(JSON_LD_SCRIPT).mapNotNull { RAW_OFFER_URL.find(it.data())?.groupValues?.get(1) }.firstOrNull(::isShopUrl)
    }

    private fun isShopUrl(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull() ?: return false
        return url.startsWith("http") && !host.endsWith(HOUSE_HOST)
    }

    private companion object {
        const val JSON_LD_SCRIPT = "script[type=application/ld+json]"
        const val HOUSE_HOST = "pfefferberg-theater.de"

        // The first `url` inside the offer object, so the organizer's `url` after it is never taken.
        val RAW_OFFER_URL = Regex(""""offers"\s*:\s*\[?\s*\{[^{}]*?"url"\s*:\s*"([^"\\]+)"""")
        val FLAT_DOOR_PRICE = Regex("""Einheitspreis\s+von\s+(\d+(?:,(?:\d{1,2}|-))?\s*€)\s+an\s+der\s+Abendkasse""")
        val AUDIENCE = Regex("""(?:Zutritt|Schulvorstellung)\s+ab\s+\d+\s+Jahren""")
        val CHILDRENS_AUDIENCE = Regex("""für alle|Schulvorstellung""", RegexOption.IGNORE_CASE)
    }
}
