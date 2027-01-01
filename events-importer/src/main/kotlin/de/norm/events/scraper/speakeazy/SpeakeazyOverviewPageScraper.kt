package de.norm.events.scraper.speakeazy

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.endOn
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.lazyImgSrcAt
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure parser for Speakeazy's Squarespace events page, which lists the upcoming nights and then the past ones.
 *
 * - **Each upcoming `article` holds the title, the ISO date, the start and end time and the image.** The blurb and the
 *   door price are on the event page only ([SpeakeazyEventPageScraper]).
 * - **A private party is listed too**, members only, and is dropped.
 * - **A programme name follows the act after a colon**, `Stock & Pankow : Annäherung an Bob Dylan`; only the act is billed.
 * - **A title that ends in `Session` is a house night with changing guests** (`Bassball …`, `Last Call Session`), so it names no act.
 * - **An extra date reads `Junia _ Zusatzshow`**; the underscore is the venue's dash.
 * - **A `Tanztee` names a format**, so its band comes from the event page (event 22520).
 */
class SpeakeazyOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> =
        document.select("article.eventlist-event--upcoming").parseListing(logger, "a Speakeazy upcoming event", url = sourceUrl) { article ->
            parseArticle(article, sourceUrl)
        }

    private fun parseArticle(
        article: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val link = article.selectFirst("a.eventlist-title-link[href]") ?: error("No event link found")
        val cleanedTitle = cleanEventTitle(link.text())
        val title = cleanedTitle.text.replace(SPACED_COLON, ": ").replace(SPACED_UNDERSCORE, " – ")
        if (title.isBlank()) {
            logger.warn { "Speakeazy event on $sourceUrl has no title, skipping" }
            return null
        }
        if (PRIVATE.containsMatchIn(title)) {
            logger.debug { "Skipping '$title': a private party" }
            return null
        }
        val eventDate = article.attrAt("time.event-date", "datetime")?.let(::parseIsoDate)
        if (eventDate == null) {
            logger.warn { "No parseable date for Speakeazy event '$title', skipping" }
            return null
        }
        val url = link.absUrl("href").ifEmpty { error("No absolute event URL for '$title' on $sourceUrl") }
        val eventType = inferConcertVenueType(title)
        val startTime = parseTime(article.textAt("time.event-time-localized-start"))
        val endTime = parseTime(article.textAt("time.event-time-localized-end"))

        return ScrapedEvent(
            title = title,
            eventType = eventType,
            eventDate = eventDate,
            startTime = startTime,
            endDate =
                endTime?.let {
                    article.attrAt("time.event-time-localized-end", "datetime")?.let(::parseIsoDate) ?: endOn(eventDate, startTime, it)
                },
            endTime = endTime,
            imageUrl = article.lazyImgSrcAt("img[data-src]"),
            sourceUrl = url,
            sourceId = "${EventSource.SPEAKEAZY.sourceIdPrefix}${extractEventSlug(url)}",
            soldOut = cleanedTitle.soldOut,
            artists =
                if (HOUSE_SESSION.containsMatchIn(title) ||
                    TEA_DANCE.containsMatchIn(title)
                ) {
                    emptyList()
                } else {
                    buildArtistsForEventType(title.substringBefore(": "), null, eventType)
                }
        )
    }

    private companion object {
        val PRIVATE = Regex("""\bprivate\s+party\b|\bprivatparty\b""", RegexOption.IGNORE_CASE)

        val SPACED_COLON = Regex("""\s+:\s+""")

        val SPACED_UNDERSCORE = Regex("""\s+_\s+""")

        val HOUSE_SESSION = Regex("""\bsession$""", RegexOption.IGNORE_CASE)

        val TEA_DANCE = Regex("""\btanztee\b""", RegexOption.IGNORE_CASE)
    }
}
