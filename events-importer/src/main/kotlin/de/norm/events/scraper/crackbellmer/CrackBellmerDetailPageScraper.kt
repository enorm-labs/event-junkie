package de.norm.events.scraper.crackbellmer

import de.norm.events.scraper.FREE_ENTRY_PHRASE
import de.norm.events.scraper.SENTENCE_BREAK
import de.norm.events.scraper.isTicketShop
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.mathAlphanumericsAsMarkup
import org.jsoup.nodes.Document
import java.time.LocalTime

/**
 * Pure HTML parser for a Crack Bellmer `/events/<slug>` page.
 *
 * The page renders the same `.event-detail-wrapper` card as the listing — title, time, genre,
 * lineup, poster — plus one thing the listing omits: a rich-text blurb. It spells the date
 * without a year, so it is no date source. It contributes the **blurb, the doors line in it, its free-entry line and its
 * ticket-shop link**,
 * which is why [CrackBellmerWebsiteImporter] implements `EventImporter` directly rather than
 * extending [AbstractTwoPageWebsiteImporter][de.norm.events.scraper.AbstractTwoPageWebsiteImporter],
 * whose detail scraper is the primary source and must return a whole event (ADR-007 §"Shared
 * Detail Pages" makes the same split for Bar jeder Vernunft).
 *
 * @see CrackBellmerOverviewPageScraper for the listing parser, which supplies every other field.
 * @see <a href="https://www.crackbellmer.de/events/bad-dad-yr8lk">A Crack Bellmer event page</a>
 */
class CrackBellmerDetailPageScraper {
    /**
     * The event's blurb, or `null`. Scoped to `.event-content-wrapper` so the `.hidden-event-list`
     * below — Webflow's previous/next navigation links — stays out. A paragraph holding only a
     * zero-width joiner is how the Webflow rich-text editor stores a blank spacer line, so it becomes
     * the blank line between two paragraphs; paragraphs with no spacer between them are lines (event
     * 15834). The fake bold and italic letters the venue pastes become markup ([mathAlphanumericsAsMarkup]).
     */
    fun scrapeDescription(document: Document): String? =
        document
            .select(BLURB_PARAGRAPH)
            .joinToString("\n") { paragraph ->
                paragraph
                    .text()
                    .trim()
                    .takeIf(::hasText)
                    .orEmpty()
            }.replace(BLANK_LINES, "\n\n")
            .trim()
            .takeIf { it.isNotBlank() }
            ?.let(::mathAlphanumericsAsMarkup)

    /**
     * The doors time from the first blurb paragraph that prints one (`Door opens at 19:00`,
     * `Doors open at 3 pm`, `Doors 19:00`), with the free-entry clause of that paragraph, or `null`
     * when no paragraph does. Most nights print no doors line.
     */
    fun scrapeDoors(document: Document): DoorsLine? =
        blurbParagraphs(document).firstNotNullOfOrNull { paragraph ->
            labelledClock(paragraph, DOORS_LABEL)?.let { DoorsLine(it, FREE_ENTRY_CLAUSE.find(paragraph)?.value) }
        }

    /**
     * The first blurb sentence that states free entry ([FREE_ENTRY_PHRASE]), or `null`. It is the
     * price note of a night whose doors line carries none: `Free entry with a 2 € donation on the
     * first drink` stands in a paragraph of its own (#6248). A sentence, not the paragraph, because
     * some nights put the whole blurb in one paragraph. Whether the night is free stays with
     * `detectFree`, which reads a donation as not free.
     */
    fun scrapeFreeEntryNote(document: Document): String? =
        blurbParagraphs(document)
            .flatMap { it.split(SENTENCE_BREAK) }
            .map(String::trim)
            .firstOrNull(FREE_ENTRY_PHRASE::containsMatchIn)

    /**
     * The first blurb link to a ticket shop ([TICKET_SHOPS]), or `null`. Most nights link none; a workshop
     * sells through Eventbrite (event 18932). A link to anywhere else, an act's Instagram or RA, is no ticket link.
     */
    fun scrapeTicketUrl(document: Document): String? =
        document
            .select(BLURB_LINK)
            .map { it.absUrl("href") }
            .firstOrNull { isTicketShop(it, TICKET_SHOPS) }

    private fun blurbParagraphs(document: Document): List<String> =
        document
            .select(BLURB_PARAGRAPH)
            .map { it.text().trim() }
            .filter(::hasText)

    /** Whether [paragraph] holds a letter or a digit, a fake bold one too: `𝗙𝗔𝗤𝘀` is two chars a letter (event 15834). */
    private fun hasText(paragraph: String): Boolean = paragraph.codePoints().anyMatch(Character::isLetterOrDigit)

    /** A blurb's doors line: the [time] and the [freeEntryNote] beside it (`Free entry until 22:00`). */
    data class DoorsLine(
        val time: LocalTime,
        val freeEntryNote: String?
    )

    private companion object {
        const val BLURB_PARAGRAPH = ".event-content-wrapper .w-richtext p"
        const val BLURB_LINK = ".event-content-wrapper .w-richtext a[href]"
        val TICKET_SHOPS = setOf("eventbrite.com", "eventbrite.de")

        val BLANK_LINES = Regex("""\n{3,}""")

        /**
         * "Door", "Doors", "Door opens", "Doors open". Not after "the": `Tickets at the door from
         * 10pm` says when the ticket sale starts, not when the doors open.
         */
        const val DOORS_LABEL = """(?<!the\s)doors?(?:\s+open)?"""

        /** Free entry for the early guests: `Free entry until 22:00`, `free entry 'til 10 PM`, `FREE ENTRY UNTILL 22:00`. */
        val FREE_ENTRY_CLAUSE =
            Regex(
                """\bfree\s+entry\s+(?:until+|till?|'til)\s+(?:\d{1,2}(?:[:.]\d{2})?(?:\s*[ap]\.?m\.?(?!\p{L}))?|midnight)""",
                RegexOption.IGNORE_CASE
            )
    }
}
