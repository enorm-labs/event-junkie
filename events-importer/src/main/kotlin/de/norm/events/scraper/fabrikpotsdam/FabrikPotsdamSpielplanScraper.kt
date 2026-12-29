package de.norm.events.scraper.fabrikpotsdam

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.endOn
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Pure HTML parser for one page of the fabrik Potsdam Spielplan (`/spielplan?page=N`), ten rows a
 * page. A `li[rel]` is one date: `time.eventdate[datetime]`, the title, and `.company` with the
 * clock range and the company, or the clock and a subtitle split by `|`. The `.subline` with the
 * room, the series and the genre is there on some rows only; the event page fills the rest.
 *
 * The event id (`/event/1900`) is per production, so the id, the day and the clock key the row.
 */
class FabrikPotsdamSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("ul.schedule > li[rel]")
            .parseListing(logger, "fabrik Potsdam date", url = baseUrl, ::parseRow)
            .filterNot { event ->
                isOutOfScope(event).also { out -> if (out) logger.info { "Skipping fabrik Potsdam date ${event.sourceId}: out of scope" } }
            }

    private fun parseRow(row: Element): ScrapedEvent? {
        val link = row.selectFirst(".title a[href]") ?: return null
        val url = link.absUrl("href").blankToNull() ?: return null
        val title = link.text().blankToNull() ?: return null
        val start = row.selectFirst("time.eventdate[datetime]")?.attr("datetime")?.let(::parseDateTime) ?: return null
        val company = COMPANY.matchEntire(row.textAt(".company").orEmpty())
        val endTime =
            company
                ?.groups
                ?.get("end")
                ?.value
                ?.let(::parseFabrikPotsdamClock)
        val genre = row.textAt(".subline .genre")
        val highlights = row.select(".subline .highlight").map { it.text() }
        return ScrapedEvent(
            title = title,
            subtitle =
                company
                    ?.groups
                    ?.get("rest")
                    ?.value
                    ?.let(::subtitleOf),
            eventType = genre?.let(::fabrikEventType),
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = endTime?.let { endOn(start.toLocalDate(), start.toLocalTime(), it) },
            endTime = endTime,
            room = row.textAt(".subline .location"),
            sourceUrl = url,
            sourceId = "${EventSource.FABRIK_POTSDAM.sourceIdPrefix}${lastPathSegment(url)}-${start.format(KEY)}",
            ticketUrl = row.selectFirst(".action a[target=_blank][href]")?.absUrl("href")?.blankToNull(),
            free = highlights.any { FREE.containsMatchIn(it) }
        ).forChildrenIf(childrensPhrase(title, genre))
    }

    private fun subtitleOf(rest: String): String? =
        rest
            .split('|')
            .mapNotNull { it.trim().blankToNull() }
            .joinToString(" · ")
            .blankToNull()

    private companion object {
        val COMPANY = Regex("""^(?<start>\d{1,2}:\d{2})(?:\s*[–-]\s*(?<end>\d{1,2}:\d{2}))?\s*\|?\s*(?<rest>.*)$""")
        val FREE = Regex("""free admission""", RegexOption.IGNORE_CASE)
        val KEY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        fun parseDateTime(text: String): LocalDateTime? = runCatching { LocalDateTime.parse(text.trim(), DATE_TIME) }.getOrNull()

        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")

        fun parseFabrikPotsdamClock(text: String): LocalTime? = runCatching { LocalTime.parse(text, CLOCK) }.getOrNull()
    }
}

/** The type the house's genre label names; a dance piece, a performance and an open stage are shows. */
internal fun fabrikEventType(genre: String): String =
    when {
        genre.contains("exhibition", ignoreCase = true) -> EventType.EXHIBITION.name
        genre.contains("concert", ignoreCase = true) -> EventType.CONCERT.name
        genre.contains("party", ignoreCase = true) -> EventType.PARTY.name
        genre.contains("reading", ignoreCase = true) -> EventType.READING.name
        else -> EventType.SHOW.name
    }

/** An age under ten in the title (`The Language of Stone (3+)`), or the `Dance for young audience` genre. */
internal fun childrensPhrase(
    title: String,
    genre: String?
): String? = CHILD_AGE.find(title)?.value ?: genre?.takeIf { YOUNG_AUDIENCE.containsMatchIn(it) }

/**
 * A row the house lists but does not stage as a show (EVENT_SCOPE.md §3.2): the `Swingtee` and the
 * `Tango Café`, practice sessions that teachers lead, and a cooking evening the guests cook at. Or a
 * date at another house (EVENT_SCOPE.md §1).
 */
internal fun isOutOfScope(event: ScrapedEvent): Boolean = PARTICIPATION.containsMatchIn(event.title) || event.room?.let(::isElsewhere) == true

/**
 * A room that is not one of the house's, which all start with `fabrik`: the Waschhaus Arena and the
 * Kunstraum next door, whose own source imports what plays there, or a church in town.
 */
internal fun isElsewhere(room: String): Boolean = !room.trim().startsWith("fabrik", ignoreCase = true)

private val CHILD_AGE = Regex("""\([1-9]\+\)""")
private val YOUNG_AUDIENCE = Regex("""young audience""", RegexOption.IGNORE_CASE)
private val PARTICIPATION = Regex("""^(?:swingtee|tango café)|\bcooking\b""", RegexOption.IGNORE_CASE)
