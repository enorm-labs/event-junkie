package de.norm.events.scraper.orwohaus

import de.norm.events.event.EventType
import de.norm.events.scraper.CalendarProperty
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.calendarEvents
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.endOf
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.orderDoorsBeforeStart
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.siteTime
import io.github.oshai.kotlinlogging.KotlinLogging
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Pure parser for the Events Manager iCalendar feed of the ORWOhaus. **The site's clock is a fixed
 * UTC+1** all year: the feed's UTC times plus one hour are the times the listing prints, also in
 * summer. Workshops are classes, not shows, and are skipped. The weekly-or-so jam session is
 * published years ahead, so events past [HORIZON_MONTHS] are left for a later run. A `Line-Up:`
 * list in the description bills its acts, one per line (`Berlin Grindfest 2026`), and so does the
 * band contest's `Bands für diese Vorrunde:` list, whose names a blank line can separate. Otherwise only a title that bills acts with
 * `mit …` or names a tour mints artists: the house and promoter nights (`NECROMANIA 2026`,
 * `BE NOISE - Live Battle`) name the night, not an act.
 */
class OrwohausCalendarScraper(
    private val clock: Clock
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(calendar: String): List<ScrapedEvent> {
        val horizon = LocalDate.now(clock).plusMonths(HORIZON_MONTHS)
        val entries = calendarEvents(calendar)
        return entries
            .parseListing(logger, "ORWOhaus calendar entry") { parseEntry(it) }
            .filter { it.eventDate <= horizon }
    }

    private fun parseEntry(entry: Map<String, CalendarProperty>): ScrapedEvent? {
        val title = entry["SUMMARY"]?.text?.let(::decodeHtmlEntities).blankToNull()
        val url = entry["URL"]?.value.blankToNull()
        val start = entry["DTSTART"]?.siteTime(SITE_OFFSET)
        if (title == null || url == null || start == null) {
            logger.warn { "ORWOhaus calendar entry '$title' lacks a title, URL or start, skipping" }
            return null
        }
        val categories =
            entry["CATEGORIES"]
                ?.text
                .orEmpty()
                .split(',')
                .mapNotNull { it.blankToNull() }
        if (categories.any { normalize(it) == WORKSHOP }) return null
        val end = entry["DTEND"]?.siteTime(SITE_OFFSET)?.let { endOf(start, it) }
        val description = entry["DESCRIPTION"]?.text?.let(::htmlParagraphText)
        val eventType = eventType(title, categories)
        val (doors, startTime) =
            orderDoorsBeforeStart(
                labelledClock(description, DOORS_LABELS),
                labelledClock(description, START_LABELS) ?: start.time
            )
        val prices = parseLabelledPrices(description)
        return ScrapedEvent(
            title = title,
            description = description,
            eventType = eventType,
            eventDate = start.date,
            doorsTime = doors,
            startTime = startTime?.takeUnless { it == doors },
            endDate = end?.date,
            endTime = end?.time,
            room = entry["LOCATION"]?.text?.let(::room),
            imageUrl = entry["ATTACH"]?.takeIf { it.params["FMTTYPE"]?.startsWith("image/") == true }?.value,
            sourceUrl = url,
            sourceId = "${EventSource.ORWOHAUS.sourceIdPrefix}${extractEventSlug(url)}",
            genre = categories.filterNot { normalize(it) in NON_GENRE_CATEGORIES }.joinToString(", ").blankToNull(),
            pricePresale = prices.presale,
            priceBoxOffice = prices.boxOffice,
            artists = lineup(description).ifEmpty { artists(title, eventType) }
        )
    }

    private fun eventType(
        title: String,
        categories: List<String>
    ): String {
        val keys = categories.map(::normalize)
        return when {
            FESTIVAL in keys || isFestivalTitle(title) -> EventType.FESTIVAL.name
            CONCERT in keys || JAM_SESSION in keys -> EventType.CONCERT.name
            else -> EventType.OTHER.name
        }
    }

    private fun artists(
        title: String,
        eventType: String
    ): List<ScrapedArtist> =
        if (eventType == EventType.CONCERT.name && BILLS_ACTS.containsMatchIn(title)) {
            headlinersFromTitle(title, unpackWithFrame = true)
        } else {
            emptyList()
        }

    /**
     * The lines under a line-up heading. A list framed by `-` rules runs to the closing rule, past blank lines between its names;
     * an unframed one ends at the first blank line or rule.
     */
    private fun lineup(description: String?): List<ScrapedArtist> {
        val lines = description?.lines()?.map { it.trim() } ?: return emptyList()
        val heading = lines.indexOfFirst { LINEUP_HEADING.matches(it) }
        if (heading < 0) return emptyList()
        val rest = lines.drop(heading + 1).dropWhile { it.isEmpty() }
        val framed = rest.drop(1)
        val entries =
            if (rest.firstOrNull() == RULE && RULE in framed) {
                framed.takeWhile { it != RULE }.filter { it.isNotEmpty() }
            } else {
                rest.dropWhile { it == RULE }.takeWhile { it.isNotEmpty() && it != RULE }
            }
        return entries.filterNot(::isNonArtistName).map { ScrapedArtist(it) }
    }

    /** The room a `LOCATION` names before its address, without the house's own name: `ORWOhaus e.V. - Showroom 104` is `Showroom 104`. */
    private fun room(location: String): String? = location.substringBefore(',').replace(HOUSE_NAME, "").blankToNull()

    private companion object {
        const val HORIZON_MONTHS = 12L
        val SITE_OFFSET: ZoneOffset = ZoneOffset.ofHours(1)

        // The feed folds a long CATEGORIES line at a space and loses it, so categories compare without whitespace.
        const val WORKSHOP = "workshop"
        const val CONCERT = "konzert"
        const val JAM_SESSION = "orwojam-session"
        const val FESTIVAL = "orwohausfestival"

        /** The categories that file a night by room, series or screen slot rather than by style. */
        val NON_GENRE_CATEGORIES =
            setOf(
                WORKSHOP,
                CONCERT,
                JAM_SESSION,
                FESTIVAL,
                "aufbildschirmuntenanzeigen",
                "eigeneveranstaltungen",
                "externeveranstaltungen",
                "showroom104",
                "backstagebar",
                "oha"
            )

        val HOUSE_NAME = Regex("""^\s*ORWOhaus(?:\s+e\.V\.)?(?:\s*-\s*)?""", RegexOption.IGNORE_CASE)

        val LINEUP_HEADING = Regex("""(?:$LINE_UP_WORD|bands\s+für\s+diese\s+vorrunde):?""", RegexOption.IGNORE_CASE)

        /** The `-` line the house separates the description's blocks with. */
        const val RULE = "-"

        /** A title that bills acts: `<night> mit <acts>`, or `<act> – <name> Tour 2026`. */
        val BILLS_ACTS = Regex("""\smit\s|tour\b""", RegexOption.IGNORE_CASE)

        fun normalize(category: String): String = category.replace(WHITESPACE, "").lowercase()
    }
}
