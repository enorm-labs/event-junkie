package de.norm.events.scraper.urania

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for a Urania `/event/<slug>/` page.
 *
 * Restates everything the calendar shows and adds what it cannot: the poster, the full prose,
 * and the admission line at the foot of that prose (`"Eintritt: 8 €, ermäßigt: 5 €,
 * Mitglieder: 3 €"`, or `"Eintritt frei"`). A school-class event states it at the head of the
 * prose instead, as `"Kostenfreie Tickets: anmeldung@…"`.
 *
 * The prose credits the moderator under a `Moderation:` label, and the billing line can name them beside the speakers. The
 * moderator hosts and is not billed ([uraniaModerators]).
 *
 * The poster is **lazy-loaded**, so its URL is in `data-src` and never `src`. The page opens
 * with an `h2` intro summarising the evening, not repeated in the body, so it is kept at the
 * head of the description rather than dropped.
 *
 * The prose keeps its bold and italic (#6023): the venue bolds each speaker's name where the prose
 * introduces them. The admission line reads the plain copy, [stripMarkupOrNull] of the prose.
 *
 * @see UraniaCalendarPageScraper for the calendar (discovery, date, start time).
 * @see UraniaWebsiteImporter for the HTTP fetch orchestrator.
 */
class UraniaEventPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses an event page into a [ScrapedEvent], or `null` without a heading — the marker that
     * the request did not return a real event page.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and its `sourceId`.
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val cleanedTitle = document.textAt("h1.c-event-article_content_title")?.let { cleanEventTitle(it) }
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Urania event page at $sourceUrl has no heading, skipping" }
            return null
        }
        val slug = extractEventSlug(sourceUrl, "/event/")
        val billing = document.textAt("p.c-event-article_content_artist")
        // A school-class screening has no format label and names its audience in the billing line instead.
        val format = document.textAt("h6.c-event-article_content_format") ?: billing?.takeIf { isSchoolClassAudience(it) }
        val textBox = document.selectFirst(".c-text-box")
        // One paragraph per `p` (event 16599); a box without any keeps its text as one.
        val body = textBox?.let(::uraniaProse)
        val admissionLine = admissionLineOf(stripMarkupOrNull(body))
        val price = uraniaPrice(admissionLine)
        val eventType = uraniaEventType(format, title)

        return ScrapedEvent(
            title = title,
            subtitle = uraniaSubtitle(series = document.textAt(".c-event-article_content_group"), format = format),
            description = joinIntroAndBody(document.textAt("h2.c-event-article_content_intro"), body),
            eventType = eventType,
            eventDate = parseDateLine(document.textAt("h4.c-event-article_content_date-time")) ?: UNRESOLVED_EVENT_DATE,
            startTime = parseTimeLine(document.textAt("h4.c-event-article_content_date-time")),
            // The poster is lazy-loaded: its URL is in `data-src` and never in `src`.
            imageUrl = document.attrAt(".c-event-article_header .c-image img", "data-src"),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.URANIA.sourceIdPrefix}$slug",
            ticketUrl = document.hrefAt("a.c-event-article_content_ticket"),
            pricePresale = price,
            priceNote = admissionLine,
            free = detectFree(pricePresale = price, priceNote = admissionLine, title = title),
            soldOut = cleanedTitle.soldOut,
            artists = uraniaSpeakers(billing, eventType, uraniaModerators(textBox))
        )
    }

    /** The date out of the page's `"Do, 03.09.2026 | 19:30 Uhr"` line. */
    private fun parseDateLine(line: String?): LocalDate? = parseGermanDate(DOTTED_DATE.find(line.orEmpty())?.value)

    /** The clock out of the same line. */
    private fun parseTimeLine(line: String?): LocalTime? = parseTime(H_MM_CLOCK.find(line.orEmpty())?.value)
}

/** The text box's paragraphs with their bold and italic, a blank line between each; its whole text when it has no `p`. */
internal fun uraniaProse(textBox: Element): String? =
    textBox
        .select("p")
        .mapNotNull { it.descriptionText(keepMarkup = true) }
        .joinToString("\n\n")
        .ifBlank { textBox.text().ifBlank { null } }

/**
 * The admission line from the foot of the prose, matched on the `Eintritt` label rather than a
 * euro sign, so `"Eintritt frei"` — no figure — is captured too and can drive the free-entry flag.
 */
internal fun admissionLineOf(body: String?): String? =
    ADMISSION_LINE
        .find(body.orEmpty())
        ?.value
        ?.trim()
        ?.trimEnd('.', ' ')
        ?.takeIf { it.isNotBlank() }

/** Puts the page's one-line intro ahead of the prose, which does not repeat it. */
private fun joinIntroAndBody(
    intro: String?,
    body: String?
): String? =
    listOfNotNull(intro?.takeIf { it.isNotBlank() }, body?.takeIf { it.isNotBlank() })
        .joinToString("\n\n")
        .takeIf { it.isNotBlank() }

/** `"03.09.2026"` inside the page's date line. */
private val DOTTED_DATE = Regex("""\d{1,2}\.\d{1,2}\.\d{4}""")

/**
 * The `"Eintritt …"` sentence at the foot of the prose, ending at the next sentence or line, or
 * the bare `"Kostenfreie Tickets"` label: `[^.\n]*` would cut the address after it at `urania-berlin.`.
 */
private val ADMISSION_LINE = Regex("""Eintritt[^.\n]*|Kostenfreie\s+Tickets?""", RegexOption.IGNORE_CASE)
