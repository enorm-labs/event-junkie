package de.norm.events.scraper.gorki

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseExhibitionRuns
import de.norm.events.scraper.endOn
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parser for the Maxim Gorki Theater's Spielplan (`/de/spielplan`). A `li[data-day]` is
 * one date, with its ISO day in the attribute. The class names carry a hash that changes with
 * each build of the site, so the fields are selected on the stable part, as `[class*=__work]`.
 *
 * The page also carries JSON-LD, but it stops at 60 entries, about four weeks. The date list
 * reaches eight. The Galerie shows an exhibition every open day: those days fold into one run.
 */
class GorkiSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("li[data-day]")
            .parseListing(logger, "Maxim Gorki Theater date", url = baseUrl, ::parseRow)
            .collapseExhibitionRuns { event -> event.sourceUrl.takeIf { event.eventType == EventType.EXHIBITION.name }?.let(::runId) }

    private fun parseRow(row: Element): ScrapedEvent? {
        val work = row.selectFirst("[class*=__work]")?.clone()
        work?.select("[class*=__premiere]")?.remove()
        val title = work?.text().blankToNull()
        val page = row.selectFirst("a[class*=__what][href]")?.absUrl("href").blankToNull()
        val date = parseIsoDate(row.attr("data-day"))
        if (title == null || page == null || date == null) {
            logger.warn { "Maxim Gorki Theater row without a title, a page or a day ($title, $page, $date), skipping it" }
            return null
        }
        val room = row.selectFirst("[class*=__where]")?.text().blankToNull()
        if (isOutOfScope(title, room)) {
            logger.info { "Skipping Maxim Gorki Theater date on $date: out of scope ($title, $room)" }
            return null
        }
        val type = if (room == GALLERY) EventType.EXHIBITION else eventType(title)
        val clock = row.select("[class*=__time] > span").map { it.text() }
        val startTime = parseClockPrefix(clock.getOrNull(0)).takeUnless { type == EventType.EXHIBITION }
        val endTime = parseClockPrefix(clock.getOrNull(1)).takeUnless { type == EventType.EXHIBITION }
        val statuses = row.select("[class*=__ticketStatus]").joinToString(" · ") { it.text() }
        return ScrapedEvent(
            title = title,
            subtitle =
                row
                    .selectFirst("[class*=__who]")
                    ?.text()
                    ?.replace(" • ", " · ")
                    .blankToNull(),
            eventType = type.name,
            eventDate = date,
            startTime = startTime,
            endDate = endTime?.let { endOn(date, startTime, it) },
            endTime = endTime,
            room = room,
            sourceUrl = page,
            sourceId = "${EventSource.MAXIM_GORKI_THEATER.sourceIdPrefix}${slug(page)}-$date-${startTime?.toString()?.replace(":", "") ?: "day"}",
            ticketUrl = row.attrAt("a[class*=__ticketLink][href]", "href"),
            soldOut = SOLD_OUT.containsMatchIn(statuses),
            free = hasFreeEntryPhrase(statuses),
            status = parseEventStatus(statuses)
        )
    }

    private companion object {
        const val GALLERY = "Galerie"

        /** The stages and rooms in the house. The Kronprinzenpalais and other places in the city are not this venue. */
        val HOUSE_ROOM = Regex("""Bühne|Studio.*|Galerie|\p{L}*foyer|Kantine|Garten""", RegexOption.IGNORE_CASE)

        /** A workshop or a guided tour, and the talk before or after one performance (EVENT_SCOPE.md §3.2). */
        val OUT_OF_SCOPE = Regex("""\bworkshop\b|\bführung\b|^einführung\b|^nachgespräch\b""", RegexOption.IGNORE_CASE)
        val TALK = Regex("""\b(?:lesung|gespräch|diskussion|vortrag)\b""", RegexOption.IGNORE_CASE)
        val SOLD_OUT = Regex("""ausverkauft""", RegexOption.IGNORE_CASE)

        fun isOutOfScope(
            title: String,
            room: String?
        ): Boolean = (room != null && !HOUSE_ROOM.matches(room)) || OUT_OF_SCOPE.containsMatchIn(title)

        fun eventType(title: String): EventType = if (TALK.containsMatchIn(title)) EventType.READING else EventType.SHOW

        /** The last path segment: a series episode is `/de/bam-bam-bam/bam-bam-bam-zweite-folge`. */
        fun slug(page: String): String = page.trimEnd('/').substringAfterLast('/')

        fun runId(page: String): String = "${EventSource.MAXIM_GORKI_THEATER.sourceIdPrefix}${slug(page)}"
    }
}
