package de.norm.events.scraper.flughafentempelhof

import de.norm.events.common.BERLIN
import de.norm.events.common.deshout
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseNumericDayMonth
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay

/**
 * The `sf_event_mgt` listing at `/aktuelles/veranstaltungen`: one slider of `.teaserCard`s per theme.
 *
 * A card can sit in two sliders, so the cards are deduplicated by their event page. Only a card tagged `Konzert` or
 * `TALK` is kept ([thfEventType]); the rest are fairs, tours, workshops and the airport's permanent offers. A card
 * prints `02.07.` without a year, so the year is the nearest one not in the past; the event page prints it in full.
 */
class FlughafenTempelhofOverviewPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(".teaserCard")
            .filter { thfEventType(it.textAt(".teaserCard-tag")) != null }
            .distinctBy { it.selectFirst(CARD_LINK)?.absUrl("href") }
            .parseListing(logger, "Flughafen Tempelhof event card", url = baseUrl) { parseCard(it) }

    private fun parseCard(card: Element): ScrapedEvent? {
        val title = card.textAt(".teaserCard-title")
        val url = card.selectFirst(CARD_LINK)?.absUrl("href")?.blankToNull()
        val dateText = card.textAt(".teaserCard-date").orEmpty()
        val eventDate = parseNumericDayMonth(dateText)?.let(::nearestUpcoming)
        if (title == null || url == null || eventDate == null) {
            logger.warn { "Event card '$title' lacks a title, a link or a date, skipping" }
            return null
        }
        val eventType = thfEventType(card.textAt(".teaserCard-tag"))
        val (act, tour) = splitThfTitle(title, eventType)
        return ScrapedEvent(
            title = act,
            subtitle = tour,
            description = card.textAt(".teaserCard-description"),
            eventType = eventType,
            eventDate = eventDate,
            startTime = thfStartTime(dateText),
            imageUrl = card.selectFirst(".teaserCard-image img[src]")?.absUrl("src")?.blankToNull(),
            sourceUrl = url,
            sourceId = thfSourceId(url),
            artists = thfArtists(act, tour, eventType)
        )
    }

    private fun nearestUpcoming(monthDay: MonthDay): LocalDate {
        val today = LocalDate.now(clock)
        val candidate = monthDay.atYear(today.year)
        return if (candidate.isBefore(today)) monthDay.atYear(today.year + 1) else candidate
    }

    private companion object {
        const val CARD_LINK = ".teaserCard-cta a[href]"
    }
}

/** The event type of a card's or page's tag, or null for a tag out of scope: a fair, a tour, a workshop, an exhibition. */
internal fun thfEventType(tag: String?): String? =
    when (tag?.trim()?.lowercase()) {
        "konzert" -> EventType.CONCERT.name
        "talk" -> EventType.READING.name
        else -> null
    }

/** The `19:00 Uhr` beside a card's or page's date. */
internal fun thfStartTime(text: String?): LocalTime? = text?.let { H_MM_CLOCK.find(it)?.value }?.let(::parseClock)

/** The event's own page, `/aktuelles/veranstaltungen/veranstaltung/<slug>`, keys the row: one page per date. */
internal fun thfSourceId(url: String): String =
    "${EventSource.FLUGHAFEN_TEMPELHOF.sourceIdPrefix}${extractEventSlug(url, prefix = "/aktuelles/veranstaltungen/veranstaltung/")}"

/**
 * A concert's title and subtitle: `HARRY STYLES in Berlin: Together, Together` is the act `Harry Styles` and its tour.
 * The page shouts the act and adds the city, so both go. A talk keeps its title, whose colon opens the topic.
 */
internal fun splitThfTitle(
    title: String,
    eventType: String?
): Pair<String, String?> {
    if (eventType != EventType.CONCERT.name || ": " !in title) return title to null
    val act = title.substringBefore(": ").replace(IN_BERLIN, "").trim()
    val tour = title.substringAfter(": ").trim().ifEmpty { null }
    return (if (act.none { it.isLowerCase() }) deshout(act) else act) to tour
}

/** A concert titled for its occasion, `Neujahrskonzert des Ensembles …`, names no act, so it bills none. */
internal fun thfArtists(
    act: String,
    tour: String?,
    eventType: String?
): List<ScrapedArtist> =
    if (eventType == EventType.CONCERT.name && OCCASION_TITLE.containsMatchIn(act)) {
        emptyList()
    } else {
        buildArtistsForEventType(act, tour, eventType)
    }

private val OCCASION_TITLE = Regex("""^(?:Neujahrskonzert|Konzert|Gala)\s+\S""", RegexOption.IGNORE_CASE)

private val IN_BERLIN = Regex("""\s+in\s+Berlin$""", RegexOption.IGNORE_CASE)
