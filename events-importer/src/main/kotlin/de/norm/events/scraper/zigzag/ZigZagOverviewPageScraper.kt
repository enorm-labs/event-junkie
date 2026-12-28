package de.norm.events.scraper.zigzag

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.ENGLISH_LONG_DATE
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.lazyImgSrcAt
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate

/**
 * Pure parser for Zig Zag's `/programmneu` page: Squarespace summary blocks, one per month plus a
 * featured one, listing the events collection under `/program-mai/`.
 *
 * Each item prints the title, an English date with its year (`October 1, 2026`), a thumbnail and an
 * excerpt whose first paragraph is the style in brackets (`(Soul, Jazz)`). The collection carries
 * both venues, and the venue titles most hall nights `ZIG ZAG HALL: …`. The club's run skips those.
 * The hall's run takes the prefix off and keeps every item, because the prefix can be missing
 * (#5474): an item without it is [ScrapedEvent.venueUnconfirmed] until its page names the hall. The
 * featured block repeats a night and can still show yesterday's, so a night is kept once and a past
 * one is dropped. A night with an added show names both after a bar, `… | Zusatzshow 18 Uhr · 20:30 Uhr ausverkauft`, and
 * that tail is cut: the event page gives each show its own row and sold-out flag (#7255). A booking note in brackets,
 * `… (Reservierungen noch möglich!)`, is cut too (#7544).
 */
class ZigZagOverviewPageScraper(
    private val eventSource: EventSource,
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val hall = eventSource == EventSource.ZIG_ZAG_HALL
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val items = document.select(".summary-item-record-type-event")
        val today = LocalDate.now(clock)

        return items
            .parseListing(logger, "a Zig Zag event item") { item ->
                parseItem(item, sourceUrl)
            }.filterNot { it.eventDate.isBefore(today) }
            .distinctBy { it.sourceId }
    }

    private fun parseItem(
        item: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val link = item.selectFirst("a.summary-title-link[href]") ?: error("No event link found")
        val listed = link.text().trim().ifEmpty { error("No title found") }
        val prefixed = listed.startsWith(HALL_PREFIX, ignoreCase = true)
        if (prefixed && !hall) return null
        val title = (if (prefixed) listed.substring(HALL_PREFIX.length).trim() else listed).replace(SHOWS_TAIL, "").replace(BOOKING_NOTE, "")

        val eventDate = parseDate(item.textAt("time.summary-metadata-item--date"))
        if (eventDate == null) {
            logger.warn { "No parseable date for Zig Zag event '$title', skipping" }
            return null
        }
        val url = link.absUrl("href").ifEmpty { error("No absolute event URL for '$title' on $sourceUrl") }
        return ScrapedEvent(
            title = title,
            eventType = EventType.CONCERT.name,
            eventDate = eventDate,
            imageUrl = item.lazyImgSrcAt("img.summary-thumbnail-image"),
            sourceUrl = url,
            sourceId = "${eventSource.sourceIdPrefix}${extractEventSlug(url, EVENT_PATH)}",
            genre =
                item
                    .textAt(".summary-excerpt p")
                    ?.let { STYLE.find(it.trim()) }
                    ?.groupValues
                    ?.get(1)
                    ?.trim(),
            artists = if (NO_ACT.containsMatchIn(title)) emptyList() else buildArtistsForEventType(actOf(title), null, EventType.CONCERT.name),
            venueUnconfirmed = hall && !prefixed
        )
    }

    /**
     * The act before a programme name: `Mirna Bogdanovic - Glimmerence`, `Ingrid Arthur & Band: Too hot to handle`,
     * `Jason Moran Plays Duke Ellington`.
     */
    private fun actOf(title: String): String = title.split(PROGRAMME_SEPARATOR, limit = 2).first().trim()

    private fun parseDate(text: String?): LocalDate? = dateOrNull { text?.let { LocalDate.parse(it.trim(), ENGLISH_LONG_DATE) } }

    private companion object {
        const val EVENT_PATH = "/program-mai/"
        const val HALL_PREFIX = "ZIG ZAG HALL:"

        /** The shows' clocks after the title, with a show's status: ` | Zusatzshow 18 Uhr · 20:30 Uhr ausverkauft`. */
        val SHOWS_TAIL = Regex("""\s*\|\s*zusatzshow\b.*$""", RegexOption.IGNORE_CASE)

        /** Seats still free, after the title: ` (Reservierungen noch möglich!)`. A style or band suffix in brackets stays. */
        val BOOKING_NOTE = Regex("""\s*\(\s*reservierung(?:en)?\b[^()]*\)\s*$""", RegexOption.IGNORE_CASE)

        /** A paragraph of its own, or one the blurb runs straight on from: `(Jazz)Tradition trifft …`. */
        val STYLE = Regex("""^\(([^()]+)\)""")
        val PROGRAMME_SEPARATOR = Regex("""\s+[-–]\s+|:\s+|\s+(?:plays|celebrates?)\s+""", RegexOption.IGNORE_CASE)

        /**
         * The weekly jam, the monthly `The JIB Sessions` and the tribute nights name a format or an honoree, not the band on stage:
         * `A Tribute to Wayne Shorter`, `Celebrating Buena Vista Social Club`, `Golden Voices: Sinatra, … & Beyond`,
         * `The Jazz Crusaders and Beyond`. A title the house's own name opens names its party: `Zig Zag Silvesterparty - …`.
         */
        val NO_ACT = Regex("""jam session|\bjib sessions?\b|tribute|^celebrating\s|(?:&|\band)\s*beyond$|^zig\s*zag\s""", RegexOption.IGNORE_CASE)
    }
}
