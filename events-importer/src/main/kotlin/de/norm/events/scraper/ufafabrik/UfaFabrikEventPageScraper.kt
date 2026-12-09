package de.norm.events.scraper.ufafabrik

import de.norm.events.common.stripMarkup
import de.norm.events.scraper.LIST_ITEM
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.textLines
import de.norm.events.scraper.writeMarkup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Pure parser for one show page, `/veranstaltung/<node>/<slug>`: the blurb in the article's
 * `field--name-body`, a blank line after each paragraph or heading, a `<br>` in one a line break. A move is set as a heading — "Verlegt auf den
 * 02.04.2027." — and `toEventEntity` reads the new date from it (#4268). A bare link, a photo credit,
 * the link to the new date's page and the house's line on which vouchers it does not take are dropped;
 * they are not about the show. A guest production that
 * sells through its own shop writes `Ticketlink: <url>` or `Zum Ticket-Vorverkauf: <url>` in the
 * blurb instead of the month row's "Karten kaufen" banner (#2626). That URL becomes the ticket link,
 * and a line holding only label and URL leaves the blurb. The month row owns every other field, and
 * its own ticket link wins over this one.
 *
 * The blurb keeps its bold and italic (#6023): the house bolds a show's title in the prose (`„**SHOW DOWN – Wettstreit der
 * Magier**“`) and sets a press quote in italic. The filters and the artist rule read the plain copy.
 *
 * A list item is a line that opens with [LIST_ITEM], and one list's items share a paragraph (#6185).
 */
class UfaFabrikEventPageScraper(
    private val keepMarkup: Boolean = true
) {
    fun scrape(
        document: Document,
        url: String
    ): ScrapedEvent? {
        val paragraphs =
            document
                .select("article .field--name-body :is(p, h2, li)")
                .filter { it.normalName() == "li" || it.closest("li") == null }
        val description = description(paragraphs)
        val ticketUrl = paragraphs.firstNotNullOfOrNull(::ticketUrl)
        if (description == null && ticketUrl == null) return null
        return ScrapedEvent(
            title = "",
            description = description,
            eventDate = UNRESOLVED_EVENT_DATE,
            sourceUrl = url,
            sourceId = "",
            ticketUrl = ticketUrl
        )
    }

    private fun description(paragraphs: List<Element>): String? =
        paragraphs
            .map { paragraph -> paragraph to blockText(paragraph) }
            .filterNot { (_, text) -> text.isEmpty() || NOT_ABOUT_THE_SHOW.containsMatchIn(stripMarkup(text)) }
            .fold(null as Pair<Element, String>?) { joined, (element, text) ->
                val (previous, sofar) = joined ?: return@fold element to text
                element to sofar + (if (isSameList(previous, element)) "\n" else "\n\n") + text
            }?.second

    private fun isSameList(
        previous: Element,
        next: Element
    ): Boolean = previous.normalName() == "li" && next.normalName() == "li" && previous.parent() === next.parent()

    /** The element's kept lines, a list item's first one after [LIST_ITEM]. */
    private fun blockText(paragraph: Element): String {
        val text = lines(paragraph).filterNot { (plain, _) -> TICKET_LINE.containsMatchIn(plain) }.joinToString("\n") { it.second }
        return if (paragraph.normalName() == "li" && text.isNotEmpty()) LIST_ITEM + text else text
    }

    /**
     * The paragraph's lines, each as plain text and as stored: with its bold and italic where [keepMarkup]. A line whose
     * markers would not read back to its plain words stays plain, so a marker the venue misplaced never reaches the page.
     */
    private fun lines(paragraph: Element): List<Pair<String, String>> {
        val plain = paragraph.textLines()
        val marked = if (keepMarkup) paragraph.clone().also { it.writeMarkup() }.textLines() else plain
        if (marked.size != plain.size) return plain.map { it to it }
        return plain.zip(marked) { line, stored -> line to if (stripMarkup(stored) == line) stored else line }
    }

    /** The anchor right after a ticket label, else a URL written as text after one. */
    private fun ticketUrl(paragraph: Element): String? =
        paragraph
            .select("a[href]")
            .firstOrNull { it.previousSibling()?.labelText()?.let(TICKET_LABEL_BEFORE_LINK::containsMatchIn) == true }
            ?.absUrl("href")
            ?.ifEmpty { null }
            ?: paragraph.textLines().firstNotNullOfOrNull { TICKET_LINE.find(it)?.groupValues?.get(1) }

    private fun Node.labelText(): String? =
        when (this) {
            is TextNode -> text()
            is Element -> text()
            else -> null
        }

    private companion object {
        val NOT_ABOUT_THE_SHOW =
            Regex("""^(?:https?://\S+|fotos?\s*:.*|link zum neuen termin\s*:.*)$|können nicht eingelöst werden""", RegexOption.IGNORE_CASE)
        const val TICKET_LABEL = """(?:zum\s+)?ticket(?:-?link|-?vorverkauf|s)?\s*:"""
        val TICKET_LINE = Regex("""^$TICKET_LABEL\s*(https?://\S+)$""", RegexOption.IGNORE_CASE)
        val TICKET_LABEL_BEFORE_LINK = Regex("""$TICKET_LABEL\s*$""", RegexOption.IGNORE_CASE)
    }
}
