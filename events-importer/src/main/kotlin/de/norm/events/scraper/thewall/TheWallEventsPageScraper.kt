package de.norm.events.scraper.thewall

import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.schemaOfferPrices
import de.norm.events.scraper.schemaOffers
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.LocalTime

/**
 * Pure parser for one page of The Wall Comedy Club's programme on Spotagig, the ticketing platform
 * that serves the club's site. Every event on a page has a schema.org `Event` JSON-LD block, which
 * is all this reads.
 *
 * - The `startDate` carries `+00:00`, but its clock is Berlin time: the 20:00 show reads
 * `T20:00:00+00:00`. The offset is ignored, as `schemaTime` does.
 * - Each producer enters their own clock, doors for some and the start for others. The text
 * states both where the producer cares: `DOORS 19:30 | SHOW 20:30`, `Doors: 17:30 Show starts: 18:00`,
 * `Doors 7pm Showtime 8pm`. A show time in the text is the start, over the JSON-LD clock, which
 * matches neither stated time for _Saying the Wrong Thing_ (#6686). A doors time in the text is the doors.
 * - Without a show label, a `Time:` clock is the start: _Saturday Night Live Standup_ states
 * `Time: 6:30 PM (doors open 6pm)` beside a JSON-LD clock of 18:00. `Running time:` is no start.
 * - A show clock without a meridiem is read in the evening beside a later doors or JSON-LD clock:
 * `Doors 7pm` and `Showtime 8:30` is 20:30. A malformed clock (`Doors: 6 .30`) is not read.
 * - `url` points at spotagig.eu; the club's own domain serves the same slug under `/events/`.
 * - The club's own productions name it as organizer, and only a guest producer is kept as promoter.
 * - The platform can name `localhost` as the `image` host (#3132). The same path is served from
 * `spotagig.eu`, so the parser puts that host back.
 * - `offers` names the Eventbrite page and its price (events 17748, 17749). A price of `0` is a free
 * reservation for a show paid after it, so it is no price and does not make the show free. A €2
 * reservation is the presale, as it is what the seat costs.
 * - A show paid after it can suggest what to pay: "we recommend 12-15 EUR", "suggested contribution:
 * €10-15". That clause is the price note whatever the reservation costs (event 17748, #6686). It
 * starts at the verb, because the words before it can hold "free", which would mark the show as free.
 */
class TheWallEventsPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val events = document.jsonLdEvents()
        return events.parseListing(logger, "The Wall event", url = baseUrl) { event ->
            toScrapedEvent(event)
        }
    }

    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val cleanedTitle = event.schemaName()?.let(::cleanEventTitle) ?: return null
        val title = cleanedTitle.text
        val eventDate = event.schemaDate("startDate") ?: return null
        val slug =
            event
                .stringOrNull("url")
                ?.let { URI(it).path.trimEnd('/').substringAfterLast('/') }
                ?.takeIf { it.isNotBlank() } ?: return null
        val endDate = event.schemaDate("endDate")
        val price = event.schemaOfferPrices().firstOrNull()
        val description = event.stringOrNull("description")
        val platformStart = event.schemaTime("startDate")
        val (doors, show) = statedTimes(description, platformStart)
        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            description = description,
            eventType = EventType.COMEDY.name,
            eventDate = eventDate,
            doorsTime = doors,
            startTime = show ?: platformStart,
            endDate = endDate,
            endTime = endDate?.let { event.schemaTime("endDate") },
            imageUrl = event.schemaImageUrl()?.let(::withPlatformHost),
            sourceUrl = "$SITE/events/$slug/",
            sourceId = "${EventSource.THE_WALL.sourceIdPrefix}$slug",
            status = event.schemaStatus(),
            ticketUrl = event.schemaOffers().firstNotNullOfOrNull { offer -> offer.stringOrNull("url")?.takeIf { it.startsWith("http") } },
            pricePresale = price?.takeIf { it.signum() > 0 },
            priceNote = description?.let(::suggestedPayment),
            promoters = listOfNotNull(event.path("organizer").stringOrNull("name")?.takeUnless { it.startsWith(HOUSE_ORGANIZER) })
        )
    }

    /** The image URL on the platform's real host when the JSON-LD names `localhost`; otherwise unchanged. */
    private fun withPlatformHost(url: String): String {
        val uri = URI(url)
        return if (uri.host == "localhost") PLATFORM + uri.rawPath + uri.rawQuery?.let { "?$it" }.orEmpty() else url
    }

    /**
     * The doors and the show clock [text] states, either null where it states none. A morning clock
     * is read in the evening beside a later evening clock: the doors, or else the [platformStart].
     */
    private fun statedTimes(
        text: String?,
        platformStart: LocalTime?
    ): Pair<LocalTime?, LocalTime?> {
        val doors = labelledClock(text, DOORS_LABELS)
        val show = labelledClock(text, START_LABELS) ?: labelledClock(text, TIME_LABEL)
        return doors?.eveningBefore(show) to show?.eveningAfter(doors ?: platformStart)
    }

    /** This clock 12 hours later when it is a morning clock and [show] is at least that late. */
    private fun LocalTime.eveningBefore(show: LocalTime?): LocalTime =
        if (show != null && hour < NOON && plusHours(HALF_DAY) <= show) plusHours(HALF_DAY) else this

    /** This clock 12 hours later when it is a morning clock earlier than [earlier]. */
    private fun LocalTime.eveningAfter(earlier: LocalTime?): LocalTime = if (earlier != null && hour < NOON && this < earlier) plusHours(HALF_DAY) else this

    /** The clause of [text] that suggests an amount to pay after the show, from its verb to its last amount. */
    private fun suggestedPayment(text: String): String? = SUGGESTED_PAYMENT.find(text)?.value?.replaceFirstChar(Char::uppercaseChar)

    private companion object {
        const val AMOUNT = """(?:€\s*\d+(?:[.,]\d+)?(?:\s*[-–]\s*\d+(?:[.,]\d+)?)?|\d+(?:[.,]\d+)?\s*(?:[-–]\s*\d+(?:[.,]\d+)?\s*)?(?:€|eur\b|euro\b))"""

        val SUGGESTED_PAYMENT =
            Regex("""(?:\bwe\s+)?\b(?:recommend|suggest)(?:ed)?\b[^.!?]*?$AMOUNT(?:[^.!?]*?$AMOUNT)*""", RegexOption.IGNORE_CASE)

        /** `Time:` on its own, not after a word such as `Running`. */
        const val TIME_LABEL = """(?<!\p{L}\s)time(?=\s*:)"""

        const val NOON = 12
        const val HALF_DAY = 12L

        const val SITE = "https://thewallcomedy.com"
        const val PLATFORM = "https://spotagig.eu"
        const val HOUSE_ORGANIZER = "The Wall Comedy"
    }
}
