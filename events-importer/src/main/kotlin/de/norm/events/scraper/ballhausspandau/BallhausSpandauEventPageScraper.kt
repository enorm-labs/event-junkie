package de.norm.events.scraper.ballhausspandau

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.genretag.isGenreLabel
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
 *
 * - **The styles stand under `Musik:` or on a line of their own**, `Charts | 80th | 90th | Black` (event 22493), which can
 *   open with the DJ: `Music by DJ OGB: Charts | …` (event 22494). A `… Nacht` title names its style too: `Classic Rock Nacht`.
 * - **A night without a `Line-up:` names its DJ** on that line, or as `DJ UPEK präsentiert …` (event 22496).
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
        val lines = paragraphs.flatMap { it.textLines() }.map(String::trim)
        val musicBy = lines.firstNotNullOfOrNull(MUSIC_BY::matchEntire)
        val styles = fact(MUSIC_LABEL) ?: musicBy?.groupValues?.get(2)?.ifBlank { null } ?: lines.firstOrNull(::isStyleLine)
        val lineup = fact(LINE_UP_LABEL) ?: musicBy?.groupValues?.get(1) ?: lines.firstNotNullOfOrNull(PRESENTING_DJ::find)?.groupValues?.get(1)
        return event.copy(
            description = description(paragraphs),
            priceBoxOffice = fact(PRICE_LABEL)?.let(::parsePriceValue),
            genre =
                styles?.let(::genre) ?: TITLE_STYLE
                    .matchEntire(event.title)
                    ?.groupValues
                    ?.get(1)
                    ?.takeIf(::isGenreLabel),
            artists = lineup?.let(::lineup).orEmpty(),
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
            .filterNot { p -> p.textLines().any { isFactLine(it.trim()) } || BOILERPLATE.containsMatchIn(p.text()) }
            .joinToString("\n\n") { it.text().trim() }
            .ifBlank { null }

    private fun isFactLine(line: String): Boolean = FACT.matches(line) || MUSIC_BY.matches(line) || isStyleLine(line)

    private fun isStyleLine(line: String): Boolean = STYLE_LINE.matches(line) && line.split('|').any { isGenreLabel(it.trim()) }

    /** `BEST OF 90’S | 2000’S | CHARTS` as `90s, 2000s, Charts`; the venue also writes a decade as `80th`. */
    private fun genre(styles: String): String? =
        styles
            .replace(BEST_OF, "")
            .split('|')
            .map { it.trim().replace(DECADE, "$1s") }
            .filter(String::isNotEmpty)
            .joinToString(", ") { deshoutLabel(it) }
            .ifEmpty { null }

    private fun lineup(text: String): List<ScrapedArtist> = splitDjList(text).map { ScrapedArtist(deshoutLabel(it), ArtistRole.DJ) }

    private fun deshoutLabel(text: String): String = if (text.any(Char::isLowerCase)) text else deshout(text)
}

/** One line of the facts block: `Wann: Samstag, 09.01.2027`, `EINTRITT: 25,00 €uro`, `LINE-UP: DJ REEMON`. */
private val FACT = Regex("""^(Wo|Wann|Datum|Zeit|Beginn|Einlass|Eintritt|$LINE_UP_WORD|Musik|Bus|Tischreservierung)\s*:\s*(.*)$""", RegexOption.IGNORE_CASE)

/** `Music by DJ OGB: Charts | 80th`. A name without `DJ` is not billed: `Music by Micha`. */
private val MUSIC_BY = Regex("""Music by (DJ\s[^:|]+?)\s*(?::\s*(.*))?""", RegexOption.IGNORE_CASE)

/** Three or more entries between pipes, and no label. */
private val STYLE_LINE = Regex("""[^|:]+(?:\|[^|:]+){2,}""")

private val PRESENTING_DJ = Regex("""^(DJ\s+\p{Lu}[\p{L}\d.]*)\s+präsentiert\b""")
private val TITLE_STYLE = Regex("""(.+)\s+Nacht""", RegexOption.IGNORE_CASE)
private val BEST_OF = Regex("""^best of\s+""", RegexOption.IGNORE_CASE)
private val DECADE = Regex("""\b(\d0|\d{3}0)(?:th|['’]?s)\b""", RegexOption.IGNORE_CASE)

private val PRICE_LABEL = Regex("""einlass|eintritt""", RegexOption.IGNORE_CASE)
private val MUSIC_LABEL = Regex("""musik""", RegexOption.IGNORE_CASE)
private val LINE_UP_LABEL = Regex(LINE_UP_WORD, RegexOption.IGNORE_CASE)

/** The lines every page repeats about the box office and the AI-made poster. */
private val BOILERPLATE = Regex("""^Tickets sind |Eventplakat wurde mit KI""", RegexOption.IGNORE_CASE)
