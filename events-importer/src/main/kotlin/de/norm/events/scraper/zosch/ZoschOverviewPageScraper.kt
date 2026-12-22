package de.norm.events.scraper.zosch

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isClosureNotice
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Pure parser for the Zosch start page, a Bootstrap accordion where each `div.event` is one night.
 *
 * The date comes from the id of the night's collapse body, `.accordion-collapse#e20261028`, or from
 * the header's `data-bs-target` that points at it (#3929). The clock prints seconds (`20:00:00 Uhr`).
 * The `.theme` beside the title is the genre, the `.subtitle` the band's own style line.
 * The `.links` anchor is the band's website, not a ticket shop, so it is not read.
 *
 * A page without the `.eventContainer` fails the run: the container is part of the layout, so a week with nothing on
 * keeps it empty, while its absence means a different page came back. The clusters were sent one for days (#4952).
 */
class ZoschOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val container =
            checkNotNull(document.selectFirst(".eventContainer")) {
                "No '.eventContainer' on the Zosch page (title '${document.title()}', ${document.outerHtml().length} chars) — not the programme"
            }
        val nights = container.select("div.event")
        return nights.parseListing(logger, "Zosch night") { parseNight(it, baseUrl) }
    }

    private fun parseNight(
        night: Element,
        baseUrl: String
    ): ScrapedEvent? {
        // The band name is bare text beside the `.theme` genre span.
        val title = night.selectFirst(".title > div")?.ownText().blankToNull()
        if (title.isNullOrBlank()) {
            logger.warn { "Zosch night has no title, skipping" }
            return null
        }
        // A house break is a night of its own: `Programm pausiert` over a Christmas greeting (event 20728).
        if (isClosureNotice(title) || PAUSE_NOTICE.containsMatchIn(title)) {
            logger.debug { "Zosch night '$title' is a closure or break notice, skipping" }
            return null
        }
        val bodyId = night.attrAt(".accordion-collapse[id]", "id") ?: night.attrAt("[data-bs-target]", "data-bs-target")?.removePrefix("#")
        val date = bodyId?.let(::parseBodyId)
        if (date == null) {
            logger.warn { "Zosch night '$title' has no dated body id, skipping" }
            return null
        }
        val subtitle = night.textAt(".subtitle")
        val eventType = mapEventType(night.textAt(".subHeader .category"), CATEGORY_TYPES)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            eventType = eventType,
            eventDate = date,
            startTime = night.select(".subHeader span").firstNotNullOfOrNull { parseTime(CLOCK.find(it.text())?.value) },
            imageUrl = night.imgSrcAt(".imageWrapper img"),
            sourceUrl = baseUrl,
            sourceId = EventSource.ZOSCH.dateTitleId(date, title),
            genre = night.textAt(".theme"),
            artists = buildArtistsForEventType(title, subtitle, eventType)
        )
    }

    private fun parseBodyId(id: String): LocalDate? = dateOrNull { LocalDate.parse(id.removePrefix("e"), BODY_ID_DATE) }

    private companion object {
        val BODY_ID_DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        val CLOCK = Regex("""^\d{2}:\d{2}""")
        val PAUSE_NOTICE = Regex("""\bpausiert\b|\b(?:winter|sommer|weihnachts|betriebs)pause\b""", RegexOption.IGNORE_CASE)

        /** The site's three categories, `Musik`, `Lesung` and `Party`; the last two are in the shared table. */
        val CATEGORY_TYPES = mapOf("musik" to EventType.CONCERT.name)
    }
}
