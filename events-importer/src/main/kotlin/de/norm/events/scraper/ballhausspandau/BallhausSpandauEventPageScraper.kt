package de.norm.events.scraper.ballhausspandau

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.textLines
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * An event page's `.entry-content`: a heading (`h2` or `h3`), the text paragraphs, then a block of `Label: value` lines (`Wann:`, `Zeit:`,
 * `Einlass: 10,00€`), and a button to the Tickera shop on `tickets.ballhaus-spandau.club`. The venue writes the price
 * under `Einlass` as often as under `Eintritt`, so neither label is read as a doors time. The date and times come from
 * the listing, because the page writes the date in a different form on each night.
 */
class BallhausSpandauEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val content = document.selectFirst(".entry-content:has(.wp-block-heading)") ?: return null
        val paragraphs = content.select("p").filter { it.text().isNotBlank() }
        val facts = paragraphs.flatMap { it.textLines() }.mapNotNull { FACT.matchEntire(it.trim()) }
        val fact = { label: Regex ->
            facts
                .firstOrNull { label.matches(it.groupValues[1]) }
                ?.groupValues
                ?.get(2)
                ?.trim()
        }
        return event.copy(
            description = description(paragraphs),
            priceBoxOffice = fact(PRICE_LABEL)?.let(::parsePriceValue),
            genre =
                fact(MUSIC_LABEL)
                    ?.split('|')
                    ?.map { it.trim() }
                    ?.filter(String::isNotEmpty)
                    ?.joinToString(", ") { deshoutLabel(it) },
            artists = fact(LINE_UP_LABEL)?.let(::lineup).orEmpty(),
            ticketUrl =
                content
                    .select("a[href*=tickets.ballhaus-spandau.club]")
                    .firstOrNull()
                    ?.absUrl("href")
                    ?.ifBlank { null }
        )
    }

    private fun description(paragraphs: List<Element>): String? =
        paragraphs
            .filterNot { p -> p.textLines().any { FACT.matches(it.trim()) } || BOILERPLATE.containsMatchIn(p.text()) }
            .joinToString("\n\n") { it.text().trim() }
            .ifBlank { null }

    private fun lineup(text: String): List<ScrapedArtist> = splitDjList(text).map { ScrapedArtist(deshoutLabel(it), ArtistRole.DJ) }

    private fun deshoutLabel(text: String): String = if (text.any(Char::isLowerCase)) text else deshout(text)
}

/** One line of the facts block: `Wann: Samstag, 09.01.2027`, `EINTRITT: 25,00 €uro`, `LINE-UP: DJ REEMON`. */
private val FACT = Regex("""^(Wo|Wann|Datum|Zeit|Beginn|Einlass|Eintritt|$LINE_UP_WORD|Musik|Bus|Tischreservierung)\s*:\s*(.*)$""", RegexOption.IGNORE_CASE)

private val PRICE_LABEL = Regex("""einlass|eintritt""", RegexOption.IGNORE_CASE)
private val MUSIC_LABEL = Regex("""musik""", RegexOption.IGNORE_CASE)
private val LINE_UP_LABEL = Regex(LINE_UP_WORD, RegexOption.IGNORE_CASE)

/** The lines every page repeats about the box office and the AI-made poster. */
private val BOILERPLATE = Regex("""^Tickets sind |Eventplakat wurde mit KI""", RegexOption.IGNORE_CASE)
