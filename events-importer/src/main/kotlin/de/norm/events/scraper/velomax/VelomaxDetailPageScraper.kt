package de.norm.events.scraper.velomax

import de.norm.events.event.EventType
import de.norm.events.scraper.HH_MM_LENGTH
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseSchemaEventStatus
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLinesAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure parser for a Velomax hall's `/events/event/<slug>` detail page.
 *
 * The event is **schema.org Microdata** — one `[itemtype=https://schema.org/Event]` block with
 * `name`, `alternateName`, `performer`, `eventStatus`, and `startDate` / `doorTime` as
 * `<time datetime="2026-08-29 20:00:00">` — so the structured data is read, not the rendered
 * markup (ADR-007 §"Selector Strategy" priority 1). Only description, ticket link and poster
 * come from the surrounding HTML.
 *
 * Everything is scoped to that block: the page also renders a `section.additional-content` of
 * teasers for *other* events, each with its own date, title and image, and an unscoped read
 * would mix a neighbouring show in.
 *
 * A video embed carries a caption, mostly `Act - Track`, in the text beside it. The caption is not
 * part of the description ([withoutVideoCaptions]).
 *
 * A moved show names only the hall it left ("aus der Max-Schmeling-Halle verlegt"), and not the
 * new one, so it reads as moved to a venue not yet announced.
 *
 * @see VelomaxOverviewPageScraper for the shared listing (discovery, hall filter, fallback).
 * @see <a href="https://www.velodrom.de/events/event/joji-velodrom-2026-08-29">Example detail page</a>
 */
class VelomaxDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without a schema.org `Event` block
     * or a name in it.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and its [ScrapedEvent.sourceId].
     * @param hall the hall this source imports, supplying the `sourceId` prefix.
     */
    fun scrape(
        document: Document,
        sourceUrl: String,
        hall: VelomaxHall
    ): ScrapedEvent? {
        val event = document.selectFirst("[itemtype='https://schema.org/Event']")
        if (event == null) {
            logger.warn { "Detail page has no schema.org Event block, skipping" }
            return null
        }
        val cleanedTitle = event.textAt("[itemprop=name]")?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        if (title == null) {
            logger.warn { "Detail page has no event name, skipping" }
            return null
        }

        val slug = extractEventSlug(sourceUrl, EVENT_PATH_PREFIX)
        val subtitleLines = event.textLinesAt("[itemprop=alternateName]")
        val subtitle = subtitleLines.firstOrNull()
        val startedAt = event.attrAtProp("startDate", "datetime")
        val tattoo = isMilitaryTattoo(title)
        val eventType = if (tattoo) EventType.SHOW.name else inferConcertVenueType(title)

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            subtitle = subtitle,
            // Scoped to the single-event block: the teaser strip carries other events' prose.
            description = document.selectFirst(".eventSingle .event-content")?.withoutVideoCaptions()?.descriptionText(keepMarkup = true),
            eventType = eventType,
            // `datetime` is a machine-readable "yyyy-MM-dd HH:mm:ss"; the rendered text is only "20:00 Uhr".
            eventDate = startedAt?.let { parseIsoDate(it.substringBefore(' ')) } ?: UNRESOLVED_EVENT_DATE,
            doorsTime = parseTime(event.attrAtProp("doorTime", "datetime")?.clockTime()),
            startTime = parseTime(startedAt?.clockTime()),
            imageUrl = parseImageUrl(document, sourceUrl),
            sourceUrl = sourceUrl,
            // Show-level on purpose: one page per production, which is why a same-day run of sessions
            // cannot be keyed from here. The importer keeps the listing's session-keyed id
            // (`AbstractVelomaxHallImporter.fillGapsFromOverview`); this one stands in only when the
            // page is parsed alone.
            sourceId = "${hall.eventSource.sourceIdPrefix}$slug",
            ticketUrl = parseTicketUrl(document),
            status = parseSchemaEventStatus(event.attrAtProp("eventStatus", "content")),
            artists = if (tattoo) emptyList() else buildArtistsForEventType(title, subtitleLines.joinToString("\n"), eventType),
            promoters = listOfNotNull(event.textAt("[itemprop=organizer] [itemprop=name]"))
        )
    }

    /**
     * The event's poster from the stage banner. Scoped to `section.stage`: the teaser strip
     * carries the *next* events' images, and the first `<img>` would belong to whichever of
     * those rendered first. Paths are site-relative (`/fileadmin/…`).
     */
    private fun parseImageUrl(
        document: Document,
        sourceUrl: String
    ): String? {
        val src =
            document
                .selectFirst("section.stage img[src]")
                ?.attr("src")
                ?.blankToNull() ?: return null
        return runCatching { resolveUrl(sourceUrl, src) }.getOrNull()
    }

    /**
     * The hall's own Tickets button, whatever shop it names; a sold-out button keeps its link.
     * Only a page without that button falls back to a known shop host in the block. That fallback
     * stays narrow because the prose also links artist sites and the organizer's homepage (#5108).
     */
    private fun parseTicketUrl(document: Document): String? =
        document.selectFirst(".eventSingle .ticket-link a[href]")?.attr("href")?.let(::absoluteTicketUrl)
            ?: document
                .select(".eventSingle a[href]")
                .firstOrNull { TICKET_HOST.containsMatchIn(it.attr("href")) }
                ?.attr("href")
                ?.takeIf { it.startsWith("http") }

    /** The editors sometimes type a bare host such as `dienervigen.myticket.de`. */
    private fun absoluteTicketUrl(href: String): String? {
        val trimmed = href.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            BARE_HOST.containsMatchIn(trimmed) -> "https://$trimmed"
            else -> null
        }
    }

    /**
     * A copy of the content without the text beside a video embed when that text is only a caption: every line at most
     * [MAX_CAPTION_LENGTH] characters (`Dream Theater - Night Terror`, event 16284). Text with a longer line is prose and stays.
     */
    private fun Element.withoutVideoCaptions(): Element =
        clone().apply {
            select(".ce-textmedia:has(figure.video) .ce-bodytext")
                .filter { text ->
                    text
                        .select("p")
                        .ifEmpty { listOf(text) }
                        .map { it.text() }
                        .filter { line -> line.any(Char::isLetterOrDigit) }
                        .all { it.trim().length <= MAX_CAPTION_LENGTH }
                }.forEach { it.remove() }
        }

    private companion object {
        /** The longest caption seen was 65 characters; the shortest prose line beside a video, 119. */
        const val MAX_CAPTION_LENGTH = 80

        /** Ticket-shop hosts the halls link to. */
        val TICKET_HOST = Regex("""eventim\.|ticketmaster\.|reservix\.|tickets\.""", RegexOption.IGNORE_CASE)

        val BARE_HOST = Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)+(/|$)""", RegexOption.IGNORE_CASE)
    }
}

/** Reads [attribute] off the first descendant carrying `itemprop="[prop]"`, or `null`. */
private fun Element.attrAtProp(
    prop: String,
    attribute: String
): String? =
    selectFirst("[itemprop=$prop]")
        ?.attr(attribute)
        ?.blankToNull()

/** The `HH:mm` clock part of a Microdata `yyyy-MM-dd HH:mm:ss` timestamp. */
private fun String.clockTime(): String? = substringAfter(' ', "").takeIf { it.isNotBlank() }?.take(HH_MM_LENGTH)
