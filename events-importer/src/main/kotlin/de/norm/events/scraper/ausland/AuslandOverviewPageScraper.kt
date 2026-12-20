package de.norm.events.scraper.ausland

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isPlaceholderName
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLinesAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure parser for ausland's TYPO3 news listing, `/program/all`: one `section.event` per event with the date
 * (`Thursday, 15 October, 2026 - 10:00`), the title, the venue's own line-up field (`p.artistinfo`, one act
 * per line) and the series it belongs to.
 *
 * The site names no category. A title with one of the house's other formats (a residency, an installation)
 * types it; any other night is a concert, which is what the house mostly programmes. A workshop is out of
 * scope (EVENT_SCOPE.md §3.2) and is dropped, and so is the notice that the house is on its break (event 20153).
 */
class AuslandOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val items = document.select("section.event.listitem")
        return items.parseListing(logger, "ausland event item") { parseItem(it, baseUrl) }
    }

    private fun parseItem(
        item: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val title = item.textAt("h2") ?: return null
        val href = item.selectFirst("a[itemprop=url][href*=/event/]")?.attr("href") ?: return null
        val url = resolveUrl(baseUrl, href)
        if (WORKSHOP in title.lowercase()) {
            logger.info { "Skipping ausland workshop $url: out of scope" }
            return null
        }
        if (BREAK_NOTICE.containsMatchIn(title)) {
            logger.info { "Skipping ausland break notice $url: the house is closed" }
            return null
        }
        val dateLine = item.textAt("p.date")
        val date = parseListingDate(dateLine)
        if (date == null) {
            logger.warn { "ausland event '$title' has no readable date '$dateLine', skipping" }
            return null
        }
        val format = VENUE_FORMATS.entries.firstOrNull { (word, _) -> word in title.lowercase() }?.value
        return ScrapedEvent(
            title = title,
            subtitle = item.textAt("p.addinfo.series"),
            eventType = format ?: inferConcertVenueType(title),
            typeIsFallback = format == null,
            eventDate = date,
            startTime = parseTime(dateLine?.substringAfter(" - ", "")),
            imageUrl = item.selectFirst("img[itemprop=image][src]")?.absUrl("src").blankToNull(),
            sourceUrl = url,
            sourceId = auslandSourceId(url),
            artists = lineup(item)
        )
    }

    private fun lineup(item: Element): List<ScrapedArtist> =
        item
            .textLinesAt("p.artistinfo")
            .flatMap { it.split(SPACED_DOUBLE_SLASH) }
            .map { it.trim() }
            .filterNot { isPlaceholderName(it) || isNonArtistName(it) }
            .distinct()
            .map { ScrapedArtist(name = it) }

    private companion object {
        const val WORKSHOP = "workshop"

        /** `ausland Winter Break`, anchored at the end, so a concert named `Summer Breakdown` or `Winter Break Session` stays. */
        val BREAK_NOTICE = Regex("""\b(?:winter|summer|christmas|holiday)\s+break\s*$|\b(?:winter|sommer|weihnachts)pause\s*$""", RegexOption.IGNORE_CASE)

        /** Two acts on one line-up line: `Caroline Cecilia Tallone // K Lì`. */
        val SPACED_DOUBLE_SLASH = Regex("""\s+//\s+""")

        val LISTING_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, dd MMMM, yyyy", Locale.ENGLISH)

        /** The house's words for its formats beside concerts, checked before the shared title cues. */
        val VENUE_FORMATS =
            linkedMapOf(
                "residency" to EventType.OTHER.name,
                "meetup" to EventType.OTHER.name,
                "record club" to EventType.OTHER.name,
                "research day" to EventType.OTHER.name,
                "installation" to EventType.EXHIBITION.name,
                "sound art project" to EventType.EXHIBITION.name
            )

        fun parseListingDate(line: String?): LocalDate? =
            line?.substringBefore(" - ")?.trim()?.let {
                dateOrNull { LocalDate.parse(it, LISTING_DATE) }
            }
    }
}

/** The event's slug under `/event/`, the same on the listing and on the event page. */
internal fun auslandSourceId(url: String): String = "${EventSource.AUSLAND.sourceIdPrefix}${URI(url).path.removePrefix("/event/").trimEnd('/')}"
