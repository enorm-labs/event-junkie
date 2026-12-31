package de.norm.events.scraper.speakeazy

import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isBoxOfficeLabel
import de.norm.events.scraper.parseLabelledPrices
import org.jsoup.nodes.Document

/**
 * Reads a Speakeazy event page into its listing event: the blurb, the door price and the ticket shop.
 *
 * - **The admission is a text block of its own**, `Abendkasse 20€`. It is read as the door price and kept out of the blurb.
 *   The venue also types it `Abenbkasse`.
 * - **A blurb still to come reads `folgt`**, and is dropped.
 * - **The `Tickets` button links the venue's Eventim Light shop**, or a link in the blurb does.
 * - **A night whose title names no act takes the band of `mit musikalischer Unterstützung der Berlin Jive Company`** (event 22520).
 *
 * A page without an `article.eventitem` yields null, so the run keeps what the page stored last time.
 *
 * The blurb stays plain on purpose (#6023): its bold is layout, each act's name set in capitals above its bio
 * (`**JONAKI**`).
 */
class SpeakeazyEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val article = document.selectFirst("article.eventitem") ?: return null
        val blocks = article.select(".sqs-html-content").mapNotNull { htmlParagraphText(it.html())?.replace("Abenbkasse", "Abendkasse") }
        val (priceBlocks, textBlocks) = blocks.partition { isBoxOfficeLabel(it) && it.length <= PRICE_BLOCK_MAX_LENGTH }
        val ticketUrl =
            article
                .select("a.sqs-block-button-element[href]")
                .firstOrNull { TICKETS.matches(it.text()) }
                ?.absUrl("href")
                ?.takeIf { it.startsWith("http") }
                ?: article.selectFirst(".sqs-html-content a[href*=eventim-light.com]")?.absUrl("href")
        return event.copy(
            description = textBlocks.filterNot { PLACEHOLDER.matches(it) }.joinToString("\n").ifEmpty { null },
            priceBoxOffice = (priceBlocks + textBlocks.flatMap(::priceLines)).firstNotNullOfOrNull { parseLabelledPrices(it).boxOffice },
            ticketUrl = ticketUrl ?: event.ticketUrl,
            artists = event.artists.ifEmpty { supportingBand(textBlocks) }
        )
    }

    /** The admission as the last line of a blurb, `Abenbkasse : EUR 20,00` (event 22520). */
    private fun priceLines(block: String): List<String> = block.lines().filter { isBoxOfficeLabel(it) && it.length <= PRICE_BLOCK_MAX_LENGTH }

    private fun supportingBand(textBlocks: List<String>): List<ScrapedArtist> =
        listOfNotNull(textBlocks.firstNotNullOfOrNull(SUPPORTING_BAND::find)?.let { ScrapedArtist(name = it.groupValues[1]) })

    private companion object {
        /** A price block is one line; a blurb that mentions the box office is longer. */
        const val PRICE_BLOCK_MAX_LENGTH = 60

        /** A blurb still to come: `folgt`. */
        val PLACEHOLDER = Regex("""(?i)\s*(?:text\s+)?folgt\.?\s*""")

        /** The band's name, two to four capitalised words after the article: `der Berlin Jive Company`. */
        val SUPPORTING_BAND = Regex("""mit musikalischer Unterstützung (?:der|des|von)\s+(\p{Lu}[\p{L}'’-]*(?:\s+\p{Lu}[\p{L}'’-]*){1,3})""")

        val TICKETS = Regex("""(?i)\s*tickets?\s*""")
    }
}
