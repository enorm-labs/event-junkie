package de.norm.events.scraper.buergerhausneuenhagen

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.billsMarket
import de.norm.events.scraper.billsTradeFairOrConference
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for the Verwaltungsportal event tiles on `/veranstaltungen/index.php`. Each tile prints the date, a start
 * and often an end clock, the title, an image and the event's link, whose path starts with the event's numeric id.
 *
 * The site files no category, so the title types the night and decides its scope. Out are the classical concerts
 * (EVENT_SCOPE.md §3.4), the markets, the fairs, the dance-along and the lecture series (§3.2, §3.3), the blood drive, the
 * choir's open rehearsal and the tax office's session. Dropped here, so they cost no page fetch.
 */
class BuergerhausNeuenhagenListingPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(TILE)
            .parseListing(logger, "Bürgerhaus Neuenhagen tile", url = baseUrl) { toScrapedEvent(it) }
            .filter(::inScope)
            .distinctBy { it.sourceId }

    private fun toScrapedEvent(tile: Element): ScrapedEvent? {
        val link = tile.selectFirst(TITLE_LINK) ?: return null
        val url = link.absUrl("href").takeIf { it.startsWith("http") } ?: return null
        val id = EVENT_ID.find(url)?.groupValues?.get(1) ?: return null
        val cleaned = cleanEventTitle(link.text())
        val title = cleaned.text.blankToNull() ?: return null
        val clocks = tile.select(CLOCK).mapNotNull { runCatching { LocalTime.parse(it.text().trim()) }.getOrNull() }
        val date = tile.selectFirst(DATE)?.attr("datetime")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val start = clocks.getOrNull(0)
        val end = clocks.getOrNull(1)
        return ScrapedEvent(
            title = title,
            eventType = typeOf(title),
            typeIsFallback = true,
            eventDate = date,
            startTime = start,
            endTime = end,
            endDate = end?.let { if (start != null && it < start) date.plusDays(1) else date },
            imageUrl = BACKGROUND_IMAGE.find(tile.selectFirst(IMAGE)?.attr("style").orEmpty())?.groupValues?.get(1),
            sourceUrl = url,
            sourceId = "${EventSource.BUERGERHAUS_NEUENHAGEN.sourceIdPrefix}$id",
            soldOut = cleaned.soldOut
        )
    }

    private fun inScope(event: ScrapedEvent): Boolean {
        val reason =
            when {
                CLASSICAL.containsMatchIn(event.title) -> "a classical concert"
                billsMarket(event.title) -> "a market"
                billsTradeFairOrConference(event.title, null) -> "a fair"
                PARTICIPATION.containsMatchIn(event.title) -> "a format the audience takes part in"
                NO_PROGRAMME.containsMatchIn(event.title) -> "not a programme"
                else -> return true
            }
        logger.info { "Dropping Bürgerhaus Neuenhagen entry '${event.title}' (${event.sourceId}): $reason" }
        return false
    }

    private companion object {
        const val TILE = "div.event-entry-new-1"
        const val TITLE_LINK = ".event-entry-new-1-headline a[href]"
        const val DATE = ".event-entry-new-1-time time[datetime]"
        const val CLOCK = ".event-entry-new-1-daytime time"
        const val IMAGE = ".event-entry-new-1-image"

        val EVENT_ID = Regex("""/veranstaltungen/(\d+)/""")
        val BACKGROUND_IMAGE = Regex("""url\((https?://[^)\s]+)\)""")

        /** The house's chamber series and the state orchestra's New Year concert. */
        val CLASSICAL = Regex("""^Kammerkonzerte\b|\bStaatsorchester""", RegexOption.IGNORE_CASE)

        /** The `MITMACH` folk dance, taught by dance leaders, and the Förderverein's afternoon lectures. */
        val PARTICIPATION = Regex("""\bmitmach|\bSenioren-Universit""", RegexOption.IGNORE_CASE)

        /** The blood drive, the choir's open rehearsal and the tax office's ELSTER session for pensioners (event 19014). */
        val NO_PROGRAMME = Regex("""\bBlutspende|\bChorprobe|\bFinanzamt vor Ort\b|\bSteuererkl(?:ä|ae)rung""", RegexOption.IGNORE_CASE)

        /** The title words of the house's formats, beside the shared ones ([inferConcertVenueType]). */
        val VENUE_KEYWORDS: Map<String, String> =
            mapOf(
                "Kabarett" to EventType.COMEDY.name,
                "Pfeffermühle" to EventType.COMEDY.name,
                "Puppentheater" to EventType.SHOW.name,
                "Familienmusical" to EventType.SHOW.name,
                "Musical" to EventType.SHOW.name,
                "Irish Dance" to EventType.SHOW.name,
                "Travestie" to EventType.SHOW.name,
                "Burlesque" to EventType.SHOW.name,
                "Magier" to EventType.SHOW.name,
                "Operette" to EventType.SHOW.name,
                "DJ" to EventType.PARTY.name,
                "Talk" to EventType.READING.name,
                "Rechtsmediziner" to EventType.READING.name,
                "Multivisionsshow" to EventType.READING.name,
                "Kurzfilmtag" to EventType.SCREENING.name
            )

        fun typeOf(title: String): String = inferConcertVenueType(title, null, VENUE_KEYWORDS)
    }
}
