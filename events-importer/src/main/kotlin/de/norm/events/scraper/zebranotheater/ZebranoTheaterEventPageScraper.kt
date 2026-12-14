package de.norm.events.scraper.zebranotheater

import de.norm.events.common.stripMarkup
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.writeMarkup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * Parser for a Zebrano-Theater `programm/<yyyyMMdd>.shtml` or `kinderprogramm/<slug>.shtml` page: the prose in `#spal2` as the
 * description and the `#bild` photo. The headings repeat the listing's billing, the `.tickets` box its
 * price, the `Mehr über … erfahren Sie hier.` (`… findest Du hier.`) lines link the performers' own sites, and `#back` the listing.
 *
 * The text keeps its bold and italic (#6023): the venue bolds each performer where a bio opens (`**Lukas Meister** ist Liedermacher`).
 * A reading stage's page lists its cast under a `Mit:` line, one `Name: role` per line (#6312); the names join the listing's acts.
 */
class ZebranoTheaterEventPageScraper {
    fun scrape(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val column = document.selectFirst("#spal2") ?: return null
        val description = paragraphs(column).joinToString("\n\n").blankToNull()
        val imageUrl = document.selectFirst("#bild img[src]")?.absUrl("src")?.blankToNull()
        val cast = cast(column)
        if (description == null && imageUrl == null && cast.isEmpty()) return null
        return event.copy(
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            artists = (event.artists + cast.map { ScrapedArtist(name = it) }).distinctBy { it.name.lowercase() }
        )
    }

    /** The names of the `Name: role` lines under a `Mit:` line, up to the paragraph's end. */
    private fun cast(column: Element): List<String> =
        columnText(column, keepMarkup = false)
            .split(PARAGRAPH_BREAK)
            .map { paragraph -> paragraph.lines().map { it.trim() }.filter { it.isNotEmpty() } }
            .firstNotNullOfOrNull { lines ->
                val header = lines.indexOfFirst { CAST_HEADER.matches(it) }
                if (header < 0) {
                    null
                } else {
                    lines.drop(header + 1).mapNotNull {
                        CAST_LINE
                            .matchEntire(it)
                            ?.groupValues
                            ?.get(1)
                            ?.trim()
                    }
                }
            }.orEmpty()
            .filterNot { isNonArtistName(it) }

    /**
     * The column's own text, a paragraph per blank line; a single `br` keeps the paragraph together. With [keepMarkup] the
     * text carries the column's bold and italic, and a `Mehr über` line is found by its plain copy.
     */
    internal fun paragraphs(
        column: Element,
        keepMarkup: Boolean = true
    ): List<String> =
        columnText(column, keepMarkup)
            .split(PARAGRAPH_BREAK)
            .map { paragraph ->
                paragraph
                    .lines()
                    .map { it.trim() }
                    .filterNot { MORE_ABOUT.containsMatchIn(stripMarkup(it)) }
                    .joinToString(" ")
                    .replace(WHITESPACE, " ")
                    .trim()
            }.filter { it.isNotEmpty() }

    /** The column's own text, a `br` as a line break, without its headings, ticket box and back link. */
    private fun columnText(
        column: Element,
        keepMarkup: Boolean
    ): String {
        val text = StringBuilder()
        val source = if (keepMarkup) column.clone().also { it.writeMarkup() } else column
        source.childNodes().forEach { node ->
            when {
                node is TextNode -> text.append(node.text())

                node !is Element || node.tagName() in SKIPPED_TAGS || node.selectFirst(
                    "h2"
                ) != null || node.hasClass("tickets") || node.id() == BACK_LINK -> Unit

                node.tagName() == "br" -> text.append('\n')

                else -> text.append(node.text())
            }
        }
        return text.toString()
    }

    private companion object {
        const val BACK_LINK = "back"
        val SKIPPED_TAGS = setOf("h2", "h3", "script", "style")
        val PARAGRAPH_BREAK = Regex("""\n\s*\n""")
        val MORE_ABOUT = Regex("""^Mehr über .+ (?:erfahren Sie|findest Du)""")
        val CAST_HEADER = Regex("""^Mit:$""")

        /** `Teo Vadersen: böser Onkel Scrooge`: a name of at most five words before the colon. */
        val CAST_LINE = Regex("""^(\p{Lu}[\p{L}'.-]*(?:\s+[\p{L}'.-]+){0,4}):\s+\S.*$""")
    }
}
