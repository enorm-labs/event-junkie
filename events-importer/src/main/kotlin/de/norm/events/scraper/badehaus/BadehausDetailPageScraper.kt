package de.norm.events.scraper.badehaus

import de.norm.events.common.stripMarkup
import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.EventStatus
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.labelledClockPattern
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseGermanShortDate
import de.norm.events.scraper.parseTitleStatus
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate

/**
 * Pure HTML parser for Badehaus Berlin event detail (`/events/<slug>/`) pages.
 *
 * The **primary source for the richer fields the card omits**: the full description, the start
 * time (`Beginn`, or `Start` on the pages that label in English — "Doors: 19:00h | Start
 * 20:00h") and the promoter (`a.promoterbtn`). It reuses the theme's `.em-event-single`
 * container and also carries title, date, doors time, image and ticket link as fallbacks. A time
 * printed in the English 12-hour form ("Start: 11:30 pm") keeps its meridiem (#1949).
 *
 * **The category** ("Categorised Party", a `rel="category"` link in the post meta) is the event
 * type when it is one [mapEventType] knows (#1950). The venue's own `Interactive` files a workshop or a community day, both
 * formats the visitor takes part in (EVENT_SCOPE.md §3.2), so [isOutOfScope] drops the event (#5608).
 * The listing card carries none, so the overview's inferred type is the fallback. The overview stays authoritative for what only it
 * exposes reliably — the sold-out flag (a CSS class on the card) and the subtitle. The card's `VERLEGT` class is one
 * flag for two changes, a date move and a house move; the notice the page opens with ("wurde
 * auf den 27.02.2027 verschoben", "vom Badehaus ins Mikropol verlegt") says which, so its first
 * sentence is read as the [status][ScrapedEvent.status] and kept as the
 * [statusNote][ScrapedEvent.statusNote] (#1578). [BadehausWebsiteImporter] merges.
 *
 * @see BadehausOverviewPageScraper for discovery + the authoritative fields.
 * @see BadehausWebsiteImporter for the HTTP fetch orchestrator.
 */
class BadehausDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` when the event container or its title
     * is missing, so the importer degrades to the overview data.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val event = document.selectFirst(".em-event-single") ?: return null
        val title = event.textAt("h1")
        if (title.isNullOrBlank()) {
            logger.warn { "Detail page has no event title, skipping" }
            return null
        }

        val metaText = event.text()
        val description = parseDescription(event)
        val plainDescription = stripMarkupOrNull(description)
        // Detail pages carry the real date; sentinel when absent so the overview value is used via
        // BadehausWebsiteImporter.fillGapsFromOverview.
        val eventDate = parseDate(event) ?: UNRESOLVED_EVENT_DATE
        val notice = plainDescription?.let(::parseNotice)
        val status = notice?.let { noticeStatus(it, eventDate) } ?: EventStatus.SCHEDULED.name

        return ScrapedEvent(
            title = title,
            description = description,
            status = status,
            statusNote = notice.takeIf { status != EventStatus.SCHEDULED.name },
            eventDate = eventDate,
            eventType = parseEventType(document),
            doorsTime = labelledClock(metaText, DOORS_LABELS),
            startTime = labelledClock(metaText, START_LABELS),
            priceNote = plainDescription?.let(::parseDonationNote),
            imageUrl = event.selectFirst(".single-event-image-wrap img")?.absUrl("src")?.takeIf { it.isNotBlank() },
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.BADEHAUS.sourceIdPrefix}${badehausEventSlug(sourceUrl)}",
            ticketUrl = event.selectFirst("a.ticketbtn")?.absUrl("href")?.takeIf { it.isNotBlank() },
            promoters = parsePromoters(event)
        )
    }

    /**
     * True for a page whose category is `Interactive`: Café com Samba is a dance workshop and a free-dance session, with no act on
     * stage. The category, not a word in the text, decides: a concert night can mention a workshop in passing.
     */
    fun isOutOfScope(document: Document): Boolean {
        val category = parseCategory(document)
        if (!category.equals(INTERACTIVE_CATEGORY, ignoreCase = true)) return false
        logger.info { "Skipping Badehaus '$category' event '${document.selectFirst(".em-event-single h1")?.text()}': out of scope" }
        return true
    }

    /**
     * The type the page's category names, or `null` when the page has none or names one the
     * vocabulary does not know. An unknown category is logged, not guessed: a new music label
     * read as `OTHER` would drop its artists silently (#3100).
     */
    private fun parseEventType(document: Document): String? {
        val category = parseCategory(document) ?: return null
        val type = mapEventType(category)
        // The page's URL reaches this line through the MDC that LogContext.forPage sets around the parse.
        if (type == null) logger.warn { "Category '$category' maps to no event type, the listing's type stays" }
        return type
    }

    /** The category the post meta links to: "Concert", "Party", "Interactive". */
    private fun parseCategory(document: Document): String? = document.selectFirst(".post-meta a[rel~=category]")?.text()?.takeIf { it.isNotBlank() }

    /**
     * Joins the description paragraphs, dropping the meta paragraph (the "Einlass"/"Beginn" times
     * and room) and social/blank lines. The meta paragraph goes whole, before its `<br>` lines are
     * split. A blank line sets the paragraphs apart, and every other `<br>` stays a line break, so
     * `Support: ZANDER HAWLEY` does not swallow the blurb's first sentence (#4776, #4778).
     *
     * The paragraphs keep their bold and italic (#5983): the venue bolds a notice, a support line or a recurring date.
     * Two paragraphs that differ only in markup are one, as they were before. The notice and the donation note read
     * the plain copy, [stripMarkupOrNull] of the description, so neither stores a `**`.
     */
    private fun parseDescription(event: Element): String? =
        event
            .select(".em-event-single-content p, .em-event-single > p, .single-event-content p")
            .ifEmpty { event.select("p") }
            .filter { paragraph -> paragraph.text().let { it.isNotBlank() && !DOORS_LINE.containsMatchIn(it) && !START_LINE.containsMatchIn(it) } }
            .mapNotNull { it.descriptionText(keepMarkup = true) }
            .distinctBy(::stripMarkup)
            .joinToString("\n\n")
            .takeIf { it.isNotBlank() }

    /**
     * The opening sentence of the description when it announces a status change, else `null`.
     * Only the first sentence: a blurb recalling an older postponement further down must not flip
     * a scheduled show. The whole sentence goes to [parseEventStatus], which reads "auf den <date>
     * verlegt" as a date move.
     */
    private fun parseNotice(description: String): String? =
        description
            .lineSequence()
            .first()
            .split(SENTENCE_END)
            .first()
            .trim()
            .takeIf { parseTitleStatus(it) != null }

    /**
     * The status a [notice] announces for the row dated [eventDate]. The notice stays on the page
     * after the move ("vom 25.02.26 auf den 22.09.26 verschoben" on the 22.09. row), so a
     * postponement whose target is this row's own date is history, not a change.
     */
    private fun noticeStatus(
        notice: String,
        eventDate: LocalDate
    ): String {
        val status = parseEventStatus(notice)
        val target =
            NOTICE_TARGET_DATE
                .find(notice)
                ?.groupValues
                ?.get(1)
                ?.let { parseGermanDate(it) ?: parseGermanShortDate(it) }
        return if (status == EventStatus.POSTPONED.name && target == eventDate) EventStatus.SCHEDULED.name else status
    }

    /**
     * Promoter names from `a.promoterbtn` anchors (icon markup dropped by `.text()`), deduplicated in order.
     */
    private fun parsePromoters(event: Element): List<String> =
        event
            .select("a.promoterbtn")
            .mapNotNull { it.text().trim().takeIf { name -> name.isNotBlank() } }
            .distinct()

    /** The `DD.MM.YYYY` date from the event header (e.g. "Fr. 04.12.2026 | 19:00 UHR"). */
    private fun parseDate(event: Element): LocalDate? = parseBadehausDate(event.selectFirst("h3")?.text().orEmpty())

    /**
     * What the description says about paying at the door, or `null` when it says nothing.
     *
     * A donation-based night sells no ticket, so no price field can hold it, and these sentences
     * are the only statement of what a visitor pays (#1681). Kept verbatim and whole, the way
     * Klunkerkranich keeps a banded tariff. A suggested donation is not free admission, so `free`
     * stays false.
     */
    private fun parseDonationNote(description: String): String? =
        description
            .split(SENTENCE_END)
            .filter { DONATION_MARKER.containsMatchIn(it) }
            .joinToString(" ") { it.trim() }
            .takeIf { it.isNotBlank() }

    private companion object {
        /** Badehaus's own label for a workshop or a community day, kept out of the shared vocabulary. */
        private const val INTERACTIVE_CATEGORY = "Interactive"

        /** A meta line that states the doors time ("Einlass: 19:00", "Doors: 19:00h"), dropped from the description. */
        private val DOORS_LINE = labelledClockPattern(DOORS_LABELS)

        /** A meta line that states the start time ("Beginn 20:00", "Quiz starts 20:00"), dropped from the description. */
        private val START_LINE = labelledClockPattern(START_LABELS)

        /** A sentence about what to pay where no ticket is sold: "The event is donation-based.", "Spende erwünscht". */
        private val DONATION_MARKER = Regex("""\bdonation|\bspende""", RegexOption.IGNORE_CASE)

        /** The date a notice moves the show to: "auf den 27.02.2027" or "auf den 22.09.26". */
        private val NOTICE_TARGET_DATE = Regex("""auf\s+den\s+(\d{1,2}\.\d{1,2}\.\d{2,4})""", RegexOption.IGNORE_CASE)

        /** A sentence boundary; a date's dots are followed by digits, so "27.02.2027" survives. */
        private val SENTENCE_END = Regex("""(?<=[.!?;])\s+""")
    }
}
