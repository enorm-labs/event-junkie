package de.norm.events.scraper.ausland

import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLines
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal

/**
 * Pure parser for one ausland event page, `article.event`: the event text, and the times and price the text states.
 *
 * The text is every paragraph of the right column below the line-up, up to the venue's standard accessibility notes.
 * A `<p>` is a paragraph and a `<br>` a line in it, so paragraphs are a blank line apart (event 8080).
 * A concert night states `Doors open 19h | Concert+Talks 20h | Tickets (only at the door) from 10+ €`, and the listing's
 * one clock is then the doors time. The price is that `€` or "free entry" segment, kept verbatim as the note. When it holds
 * one euro figure (`12€ at door only`, `€12.-`, `12+ €`) the figure is also the box-office price, a `+` marking a "from"
 * price (#6308). Two figures, a range, a donation (`Donation suggestion: € 5,00 - € 20`) or a presale figure stay a note.
 * The date is the listing's.
 *
 * The text stays plain on purpose (#6023). A sweep of five upcoming pages found 14 bold spans, all layout: a label
 * (`**Accessibility:**`), a time line (`**We start at 15:00 and end 19:00**`) and each act's name set above its bio as a
 * heading (`**Chiseling Clouds**`), not words the venue stresses.
 */
class AuslandEventPageScraper {
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val column = document.selectFirst("article.event .col50.right") ?: return null
        val title = column.textAt("h2") ?: return null
        val lines = paragraphs(column)
        val text = lines.joinToString(PARAGRAPH_BREAK)
        val priceLine = lines.flatMap { it.split(" | ") }.map(String::trim).firstOrNull { it.length <= MAX_PRICE_NOTE && PRICE_CUE.containsMatchIn(it) }
        return ScrapedEvent(
            title = title,
            description = text.blankToNull(),
            eventDate = UNRESOLVED_EVENT_DATE,
            doorsTime = labelledClock(text, DOORS_LABELS_WITH_OPEN),
            startTime = labelledClock(text, START_LABELS_WITH_CONCERT),
            priceBoxOffice = priceLine?.let(::lonePrice),
            priceNote = priceLine,
            sourceUrl = sourceUrl,
            sourceId = auslandSourceId(sourceUrl)
        )
    }

    /** The event text alone, for the page in the second language. */
    fun description(document: Document): String? =
        document
            .selectFirst("article.event .col50.right")
            ?.let { paragraphs(it) }
            ?.joinToString(PARAGRAPH_BREAK)
            .blankToNull()

    /** The one euro figure of [priceLine], or `null` when it has none or several, a range, a donation or a presale cue. */
    private fun lonePrice(priceLine: String): BigDecimal? {
        if (listOf(PRICE_RANGE, DONATION_CUE, PRESALE_CUE).any { it.containsMatchIn(priceLine) }) return null
        val figure = EURO_FIGURE.findAll(priceLine).singleOrNull() ?: return null
        return figure.groupValues
            .drop(1)
            .first(String::isNotEmpty)
            .germanDecimalOrNull()
            ?.takeIf { it.signum() > 0 }
    }

    private fun paragraphs(column: Element): List<String> =
        column
            .select("p")
            .filterNot { it.hasClass("date") || it.hasClass("artistinfo") || it.closest(NOT_TEXT) != null }
            .map { it.textLines().joinToString("\n") }
            .takeWhile { !ACCESSIBILITY_NOTES.containsMatchIn(it) }
            .filterNot { it.isBlank() || LINE_UP_CHANGE_NOTE.containsMatchIn(it) }

    private companion object {
        const val PARAGRAPH_BREAK = "\n\n"

        /** "Concert+Talks 20h" and "Konzert+Gespräche 20 Uhr" are the start of a concert night. */
        const val START_LABELS_WITH_CONCERT = """$START_LABELS|(?:konzert|concert)(?:\s*\+\s*\p{L}+)?"""

        /**
         * "Open : 20:00 / Start : 20:30" is a doors time (#6249). Local, because in the shared [DOORS_LABELS] a bare "open" would
         * reach every source where "Open Air" or "Open Stage" sits near a clock.
         */
        const val DOORS_LABELS_WITH_OPEN = """$DOORS_LABELS|open"""

        /** Pasted texts nest their paragraphs in `div`s; these blocks around them are the page's own furniture. */
        const val NOT_TEXT = ".supportedby, .sharebuttons, .news-list-category"

        /** A price line is short; a `€` in a longer paragraph is prose about something else, such as a test kit. */
        const val MAX_PRICE_NOTE = 80

        /** An amount beside a `€`: `12€`, `12+ €`, `€12.-`, `€ 5,00`. */
        val EURO_FIGURE = Regex("""€\s*(\d+(?:[.,]\d{1,2})?)|(\d+(?:[.,]\d{1,2})?)\+?\s*€""")

        /** Two amounts joined by a dash, with or without a `€` between: `10-15 €`, `€ 5 - € 20`. */
        val PRICE_RANGE = Regex("""\d\s*[-–—]\s*€?\s*\d""")

        val DONATION_CUE = Regex("""\b(?:donation|spende|sliding)""", RegexOption.IGNORE_CASE)

        /** A figure named as the presale price is not the door's: the line is split at ` | `, so `Door 12€` may be cut off. */
        val PRESALE_CUE = Regex("""\b(?:pre-?sale|advance|vvk|vorverkauf)""", RegexOption.IGNORE_CASE)

        val PRICE_CUE = Regex("""€|\bfree entry\b|\beintritt frei\b""", RegexOption.IGNORE_CASE)

        /** The standard accessibility notes that close a concert night's text, and everything after them. */
        val ACCESSIBILITY_NOTES = Regex("""^(?:Accessibility|Barrierefreiheit|Zugänglichkeit)\s*:""", RegexOption.IGNORE_CASE)

        /** The German pages' standard "line-up subject to change" line. */
        val LINE_UP_CHANGE_NOTE = Regex("""^\*\*\s*Änderungen der Line-ups""")
    }
}
