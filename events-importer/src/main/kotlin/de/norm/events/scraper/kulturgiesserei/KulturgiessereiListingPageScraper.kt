package de.norm.events.scraper.kulturgiesserei

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for `/veranstaltungen`, one page of rows under month headings (`Januar 2027`). A row prints the full title in
 * its link's `title` (the heading cuts it), the house's category, `Do 17.12. | 15:00 Uhr` and a status badge. The year
 * comes from the month heading above the row, and the link ends in the event's numeric id.
 *
 * The categories `Treffen` (the Café INTERNATIONAL, the FLINTA*-Tresen, the bar evenings, the Musikwerkstatt) and `Aktion`
 * (the blood drive) are no programme (EVENT_SCOPE.md §3.2), so their rows cost no page fetch. `Für Kinder` marks a night
 * for children and types nothing, so the title does.
 */
class KulturgiessereiListingPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(ROW)
            .filter(::inScope)
            .parseListing(logger, "Kulturgießerei row", url = baseUrl) { toScrapedEvent(it) }

    private fun inScope(row: Element): Boolean {
        val category = categoryOf(row)
        if (category == null || category !in OUT_OF_SCOPE) return true
        logger.info { "Dropping Kulturgießerei row '${row.attr("title")}' (${row.attr("href")}): category '$category'" }
        return false
    }

    private fun toScrapedEvent(row: Element): ScrapedEvent? {
        val url = row.absUrl("href").takeIf { it.startsWith("http") } ?: return null
        val id = EVENT_ID.find(url)?.groupValues?.get(1) ?: return null
        val cleaned = cleanEventTitle(row.attr("title"))
        val title = cleaned.text.blankToNull() ?: return null
        val dateLine = row.selectFirst(DATE_LINE)?.text().orEmpty()
        val date = dateOf(row, dateLine) ?: return null.also { logger.warn { "Kulturgießerei row '$title' ($url) has no parseable date, skipping" } }
        val badge = row.selectFirst(STATUS)?.text().orEmpty() + " " + dateLine
        val category = categoryOf(row)
        val eventType = mapEventType(category, CATEGORY_TYPES) ?: inferConcertVenueType(title, null, VENUE_KEYWORDS)
        return ScrapedEvent(
            title = title,
            eventType = eventType,
            eventDate = date,
            startTime = CLOCK.find(dateLine)?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) },
            imageUrl = row.selectFirst(IMAGE)?.absUrl("src")?.takeIf { it.startsWith("http") },
            sourceUrl = url,
            sourceId = "${EventSource.KULTURGIESSEREI.sourceIdPrefix}$id",
            soldOut = cleaned.soldOut || SOLD_OUT.containsMatchIn(badge),
            status = parseEventStatus(badge)
        ).forChildrenIf(category?.takeIf { it == CHILDREN } ?: childrensShowPhrase(title, null))
    }

    /** The row's `dd.MM.` in the year of the month heading above it. */
    private fun dateOf(
        row: Element,
        dateLine: String
    ): LocalDate? {
        val dayMonth = DAY_MONTH.find(dateLine) ?: return null
        val year =
            row
                .previousElementSiblings()
                .firstOrNull { it.`is`(MONTH_HEADING) }
                ?.let { YEAR.find(it.text())?.value?.toInt() } ?: return null
        return runCatching { LocalDate.of(year, dayMonth.groupValues[2].toInt(), dayMonth.groupValues[1].toInt()) }.getOrNull()
    }

    private fun categoryOf(row: Element): String? = row.selectFirst(CATEGORY)?.text().blankToNull()

    private companion object {
        const val ROW = "div.col2 > a.col2row[href]"
        const val MONTH_HEADING = "div.vs-monat"
        const val CATEGORY = "h3.rubrik"
        const val DATE_LINE = "p.date"
        const val STATUS = ".eventsStatusText"
        const val IMAGE = "img.prev"
        const val CHILDREN = "Für Kinder"

        val OUT_OF_SCOPE = setOf("Treffen", "Aktion")
        val EVENT_ID = Regex("""/veranstaltung/[^/]+/(\d+)$""")
        val DAY_MONTH = Regex("""\b(\d{1,2})\.(\d{1,2})\.""")
        val CLOCK = Regex("""\b(\d{1,2}):(\d{2})\s*Uhr""")
        val YEAR = Regex("""\b\d{4}\b""")
        val SOLD_OUT = Regex("""ausverkauft""", RegexOption.IGNORE_CASE)

        /** `Konzert` and `Kabarett` are in the shared table; the house's amateur and touring plays are shows. */
        val CATEGORY_TYPES = mapOf("theater" to EventType.SHOW.name)

        /** The `Für Kinder` rows: the monthly KinderKino film and the children's concerts. */
        val VENUE_KEYWORDS = mapOf("KinderKino" to EventType.SCREENING.name, "Puppentheater" to EventType.SHOW.name)
    }
}
