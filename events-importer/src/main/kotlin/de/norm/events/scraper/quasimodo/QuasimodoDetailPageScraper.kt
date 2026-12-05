package de.norm.events.scraper.quasimodo

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.PRESENTS_VERBS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.detailTableCell
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.promoterFromCredit
import de.norm.events.scraper.splitPromoterCredit
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document

/**
 * Pure HTML parser for Quasimodo Berlin event detail pages (`/events/<slug>-<postId>`).
 *
 * Each page adds what the card cannot carry: the prose `.description`, the `… präsentiert:`
 * `.promoter`, the full-size poster, and a `<table>` of `Beginn` / `Einlass` / `Vorverkauf` /
 * `Tageskasse` rows — a real presale *and* box-office price.
 *
 * Also the only page carrying the **category**, as an `event-categories-<slug>` class on its
 * `<article>`. The venue marks DJ nights `party` and leaves most concerts untagged, and a band night
 * can carry both (`Disco Inferno`, a nine-piece band, is `concerts party`) — so `concerts` wins, and
 * an untagged event falls back to title inference rather than `OTHER`.
 *
 * A cancelled show keeps its card and its page; the page alone adds `.alert-danger` with
 * `Achtung: Abgesagt!`. Only that alert sets the status. The description is not read, because a
 * postponed show's text can quote an old cancellation.
 *
 * The description stays plain text on purpose (#5983). A sweep of five upcoming pages found one bold span, the
 * title set again above the copy, "**We Love 80s**": a heading the page repeats, not the venue's emphasis.
 *
 * @see QuasimodoOverviewPageScraper for the listing parser (discovery, date, genre, thumbnail).
 * @see QuasimodoWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://quasimodo.club/events/otis-kane-7410">Example detail page</a>
 */
class QuasimodoDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without a title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val rawTitle = document.textAt(".information h1") ?: document.textAt("h1")
        if (rawTitle == null) {
            logger.warn { "Quasimodo detail page has no title, skipping" }
            return null
        }
        val slug = extractEventSlug(sourceUrl, "/events/")
        val cleanedTitle = cleanEventTitle(rawTitle)
        val title = cleanedTitle.text
        val eventType = parseCategory(document) ?: inferConcertVenueType(title)
        val presale = document.detailTableCell(PRESALE_LABEL)

        return ScrapedEvent(
            title = title,
            description = document.selectFirst(".panel-collapse.description")?.descriptionText(),
            eventType = eventType,
            status = document.textAt(".alert-danger")?.let(::parseEventStatus) ?: EventStatus.SCHEDULED.name,
            // The listing's mobile block is the date source; the sentinel lets it backstop this page.
            eventDate = UNRESOLVED_EVENT_DATE,
            doorsTime = parseTime(document.detailTableCell(DOORS_LABEL)),
            startTime = parseTime(document.detailTableCell(START_LABEL)),
            imageUrl = document.hrefAt(".event-image a"),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.QUASIMODO.sourceIdPrefix}$slug",
            ticketUrl = document.hrefAt("a.ticket"),
            pricePresale = parsePriceValue(presale),
            priceBoxOffice = parsePriceValue(document.detailTableCell(BOX_OFFICE_LABEL)),
            // The presale is written "ab 30€ (zzgl. Gebühr)"; the numeric field cannot carry the "from" or
            // the booking-fee caveat, so the venue's own wording is kept alongside it.
            priceNote = presale,
            soldOut = cleanedTitle.soldOut,
            genre = document.select(".tags a").joinToString(", ") { it.text().trim() }.takeIf { it.isNotBlank() },
            promoters = parsePromoters(document),
            artists = buildArtistsForEventType(title, subtitle = null, eventType = eventType)
        )
    }

    /**
     * Maps the `event-categories-<slug>` class on the `<article>` to an [EventType], or `null`
     * when untagged. `concerts` is checked first: the venue files a band's dance night under
     * `party` too, and only the concert reading bills the band (#5121).
     */
    private fun parseCategory(document: Document): String? {
        val classes = document.selectFirst("article.type-event")?.classNames().orEmpty()
        return when {
            classes.contains("event-categories-concerts") -> EventType.CONCERT.name
            classes.contains("event-categories-party") -> EventType.PARTY.name
            classes.contains("event-categories-wuehlmaeuse") -> EventType.SHOW.name
            else -> null
        }
    }

    /**
     * The promoters from the `.promoter` line, one per `"… präsentiert:"` credit (`"FKP Scorpio
     * präsentiert:"` → `"FKP Scorpio"`), each split by [splitPromoterCredit]; none when absent — in-house
     * nights name no promoter. Two presenters run together with no space after the inner colon
     * (`"FKP Scorpio präsentiert:Trinity Music präsentiert:"`), so every colon credit is a split point (#5296).
     */
    private fun parsePromoters(document: Document): List<String> =
        document
            .textAt(".promoter")
            ?.split(PRESENTER_CREDIT_END)
            ?.mapNotNull(::promoterFromCredit)
            ?.flatMap(::splitPromoterCredit)
            .orEmpty()
}

/** The end of one `"… präsentiert:"` credit on the `.promoter` line: a [PRESENTS_VERBS] verb and its colon. */
private val PRESENTER_CREDIT_END = Regex("""(?<!\p{L})(?:$PRESENTS_VERBS)\s*:""", RegexOption.IGNORE_CASE)

/** Label of the detail table's doors row. */
private const val DOORS_LABEL = "Einlass"

/** Label of the detail table's start row. */
private const val START_LABEL = "Beginn"

/** Label of the detail table's presale-price row. */
private const val PRESALE_LABEL = "Vorverkauf"

/** Label of the detail table's box-office-price row. */
private const val BOX_OFFICE_LABEL = "Tageskasse"
