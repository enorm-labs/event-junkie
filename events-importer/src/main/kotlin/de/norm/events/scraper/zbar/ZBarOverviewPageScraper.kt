package de.norm.events.scraper.zbar

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.selectFirstOrSelf
import de.norm.events.scraper.writeMarkup
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for Z Bar's hand-typed WordPress page. Each night opens with a date line in the
 * secondary colour (`p.has-secondary-background-color` with Latin text), and the blocks up to the next
 * highlighted paragraph belong to it: an `h6` title, a `Veranstalter: …` credit, the description, a
 * flyer and a ticket link. A month header or a "nach oben" link is highlighted in another colour.
 *
 * The date line is typed in the host's language (`Viernes, 13.11.2026, 19:30 hrs`), so only its
 * digits are read. The bar opens in the evening, so a clock before noon with no `am` or `pm` is an
 * evening one ([eveningClock]). One line can carry two nights (`Do. 29.10. + Do.26.11.2026`), and a date
 * without a year takes the line's year. A line with no `dd.MM` date (`Every Sunday`, `30 Ekim
 * Cuma`) is skipped. A night with no heading takes its title from its Eventbrite event link, and
 * one with neither is skipped, since its name is only on the flyer. An Arabic line beside the
 * Latin one repeats the date and has no Latin letter, so it opens no night. A night whose heading opens
 * with `Private Veranstaltung` or `Geschlossene Gesellschaft` is a private booking, and is skipped.
 * A title that ends `w/ <name>` bills that comedian ([performerIn]), and a `LIVE: <name>` title is that act's concert
 * ([liveActIn]); every other night names its acts only in prose.
 * A struck (`<s>`) date beside `CANCELLED!`, `ABGESAGT` or `FÄLLT AUS` is a cancelled night; a date on the same line that is
 * not struck stays scheduled ([cancelledDays], #5084).
 *
 * The description keeps its bold and italic (#6023): a host bolds an act's name in the prose (`🎤 **MITTE BITTE** ist ein neues
 * … Comedy Open Mic`) and sets a slam's blurb in italic. The free-entry check reads the plain copy.
 */
class ZBarOverviewPageScraper(
    private val keepMarkup: Boolean = true
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val dateLines = document.select(".entry-content p.has-secondary-background-color").filter { LATIN.containsMatchIn(it.text()) }
        return dateLines.parseListing(logger, "a Z Bar night") { parseNight(it, sourceUrl) }.flatten()
    }

    private fun parseNight(
        dateLine: Element,
        sourceUrl: String
    ): List<ScrapedEvent>? {
        val line = dateLine.text()
        val dates = datesIn(line)
        if (dates.isEmpty()) {
            logger.warn { "Z Bar date line '$line' names no date, skipping" }
            return null
        }
        val blocks = dateLine.nextElementSiblings().takeWhile { !it.opensSection() }
        val ticketUrl = blocks.firstNotNullOfOrNull(::ticketLink)
        val title =
            blocks.firstNotNullOfOrNull { it.selectFirstOrSelf("h1, h2, h3, h4, h5, h6")?.text()?.blankToNull() } ?: ticketUrl?.let(::titleFromEventbrite)
        if (title == null) {
            logger.warn { "Z Bar night '$line' has no title, skipping" }
            return null
        }
        if (PRIVATE_BOOKING.containsMatchIn(title)) {
            logger.info { "Z Bar night '$line' is a private booking ('$title'), skipping" }
            return null
        }
        val description =
            blocks
                .filter { it.isProse() }
                .map { if (keepMarkup) it.markedText() else it.text() }
                .joinToString("\n\n")
                .blankToNull()
        val plainDescription = stripMarkupOrNull(description)
        val start = CLOCK.find(line)?.destructured?.let { (clock, meridiem) -> eveningClock(clock, meridiem) }
        val cancelled = cancelledDays(dateLine)
        return dates.map { date ->
            ScrapedEvent(
                title = title,
                description = description,
                eventType = eventType(title),
                eventDate = date,
                startTime = start,
                imageUrl = blocks.firstNotNullOfOrNull(::imageOf),
                sourceUrl = sourceUrl,
                sourceId = EventSource.Z_BAR.dateTitleId(date, title),
                ticketUrl = ticketUrl,
                free = detectFree(priceNote = plainDescription),
                status = if ((date.dayOfMonth to date.monthValue) in cancelled) EventStatus.CANCELLED.name else EventStatus.SCHEDULED.name,
                promoters = blocks.firstNotNullOfOrNull(::promotersIn).orEmpty(),
                artists = liveActIn(title) ?: performerIn(title).ifEmpty { comedianIn(eventType(title), plainDescription) }
            )
        }
    }

    private fun datesIn(line: String): List<LocalDate> {
        val matches = DATE.findAll(line).toList()
        val lineYear = matches.lastOrNull { it.groupValues[YEAR].isNotEmpty() }?.groupValues?.get(YEAR) ?: return emptyList()
        return matches.mapNotNull { match ->
            val (day, month, year) = match.destructured
            try {
                LocalDate.of(year.ifEmpty { lineYear }.toInt(), month.toInt(), day.toInt())
            } catch (_: DateTimeException) {
                null
            }
        }
    }

    private fun Element.opensSection(): Boolean = tagName() == "p" && hasClass("has-background") && LATIN.containsMatchIn(text())

    /** A paragraph of text: not a highlighted line, a flyer credit or a bare link. */
    private fun Element.isProse(): Boolean = tagName() == "p" && !hasClass("has-background") && "©" !in text() && !LINK_TEXT.containsMatchIn(text())

    private fun ticketLink(block: Element): String? =
        block
            .select("a[href]")
            .map { it.absUrl("href") }
            .firstOrNull { TICKET_LINK.containsMatchIn(it) }
            ?.substringBefore('?')

    private fun titleFromEventbrite(url: String): String? =
        EVENTBRITE_SLUG
            .find(url)
            ?.groupValues
            ?.get(1)
            ?.split('-')
            ?.joinToString(" ") { word -> word.replaceFirstChar { it.uppercaseChar() } }

    private fun imageOf(block: Element): String? =
        block.selectFirst("img[src]")?.let { img ->
            img.attr("data-orig-file").blankToNull() ?: img.absUrl("src").substringBefore('?').blankToNull()
        }

    private fun promotersIn(block: Element): List<String>? =
        CREDIT
            .find(block.text())
            ?.groupValues
            ?.get(1)
            ?.replace(URL, " ")
            ?.split(" / ")
            ?.mapNotNull { it.replace(TRAILING_CITY, "").trim().blankToNull() }
            ?.filterNot { it.equals("Berlin", ignoreCase = true) }
            ?.takeIf { it.isNotEmpty() }

    /** `English Stand Up Comedy – w/ Žana Fejzić` bills Žana Fejzić. */
    private fun performerIn(title: String): List<ScrapedArtist> =
        listOfNotNull(
            WITH_PERFORMER
                .find(title)
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.takeUnless { it.isBlank() || isNonArtistName(it) }
        ).map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }

    private fun eventType(title: String): String =
        when {
            LIVE_TITLE.matches(title.trim()) -> EventType.CONCERT
            READING_TITLE.containsMatchIn(title) -> EventType.READING
            SCREENING_TITLE.containsMatchIn(title) -> EventType.SCREENING
            else -> EventType.COMEDY
        }.name

    private companion object {
        val LATIN = Regex("""\p{IsLatin}""")

        const val YEAR = 3

        /**
         * The first clock on the line, `20:00`, `08:30pm` or `08:00 pm`; a second show's time is ignored. Only a colon
         * separates a clock, so the date typo `14.11,2026` is not one.
         */
        val CLOCK = Regex("""(?<!\d)(\d{1,2}:\d{2})(?!\d)\s*(?:([ap])\.?\s?m\b)?""", RegexOption.IGNORE_CASE)

        val TICKET_LINK = Regex("""eventbrite\.[a-z.]+/e/|ticket-souq\.com/""")
        val EVENTBRITE_SLUG = Regex("""eventbrite\.[a-z.]+/e/([a-z0-9-]+?)(?:-tickets-\d+)?(?:[/?]|$)""")

        /** `Flyer © promo – Veranstalter: Chris Doering, Berlin`, also `Veranstalterin:` and `Veranstaltende:`. */
        val CREDIT = Regex("""Veranstalt\p{L}*:\s*(.+)$""")
        val TRAILING_CITY = Regex("""[,\s]+Berlin$""")
        val URL = Regex("""https?://\S+""")
        val LINK_TEXT = Regex("""https?://|www\.""")

        val PRIVATE_BOOKING = Regex("""^(?:Private Veranstaltung|Privatveranstaltung|Geschlossene Gesellschaft)\b""", RegexOption.IGNORE_CASE)

        val WITH_PERFORMER = Regex("""\sw/\s*(.+)$""", RegexOption.IGNORE_CASE)

        val READING_TITLE = Regex("""lesebühne|lesung|\bslam\b""", RegexOption.IGNORE_CASE)
        val SCREENING_TITLE = Regex("""kurzfilm|\bfilm""", RegexOption.IGNORE_CASE)
    }
}

/** `LIVE: June Kater & friends` bills June Kater (event 17772); null for any other title. */
private fun liveActIn(title: String): List<ScrapedArtist>? =
    LIVE_TITLE
        .matchEntire(title.trim())
        ?.groupValues
        ?.get(1)
        ?.replace(AND_FRIENDS, "")
        ?.trim()
        ?.takeUnless { it.isBlank() || isNonArtistName(it) }
        ?.let { listOf(ScrapedArtist(name = it, role = ArtistRole.HEADLINER)) }

private val LIVE_TITLE = Regex("""LIVE:\s*(\S.*)""")

private val AND_FRIENDS = Regex("""\s+(?:&|und|and)\s+(?:friends|freunde|gäste)$""", RegexOption.IGNORE_CASE)

/** The host types `07:30 hrs` for an evening show, so an hour from 1 to 11 with no meridiem is p.m. (#5985). */
private fun eveningClock(
    clock: String,
    meridiem: String
): LocalTime? {
    val time = parseClock(clock, meridiem.ifEmpty { null })
    return if (meridiem.isEmpty() && time != null && time.hour in 1 until NOON) time.plusHours(NOON.toLong()) else time
}

private const val NOON = 12

/** The element's text with its bold and italic. */
private fun Element.markedText(): String = clone().also { it.writeMarkup() }.text()

/** The day and month of each struck date on [dateLine], when the rest of the line says the night is off. */
private fun cancelledDays(dateLine: Element): Set<Pair<Int, Int>> {
    val struck = dateLine.select(STRUCK).joinToString(" ") { it.text() }
    val rest = dateLine.clone().apply { select(STRUCK).remove() }.text()
    if (struck.isBlank() || parseEventStatus(rest) != EventStatus.CANCELLED.name) return emptySet()
    return DATE.findAll(struck).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toSet()
}

/** `21.10.2026`, `14.11,2026` (a typo), or `29.10.` sharing the year of a later date on the line. */
private val DATE = Regex("""(?<!\d)(\d{1,2})\.(\d{1,2})(?:[.,](\d{4}))?(?![\d:])""")

private const val STRUCK = "s, strike, del"

/**
 * The comedian a comedy night's text introduces, when its title names only the show: `Ah! My Kid's A German`
 * says `American comedian Adam Shor` (event 21504). One name only, two or three capitalised words.
 */
private fun comedianIn(
    eventType: String,
    description: String?
): List<ScrapedArtist> {
    if (eventType != EventType.COMEDY.name || description == null) return emptyList()
    val names =
        COMEDIAN_NAMED
            .findAll(description)
            .map { it.groupValues[1] }
            .distinct()
            .toList()
    return names
        .singleOrNull()
        ?.takeUnless(::isNonArtistName)
        ?.let { listOf(ScrapedArtist(name = it, role = ArtistRole.HEADLINER)) }
        .orEmpty()
}

private val COMEDIAN_NAMED = Regex("""\b(?:comedian|Komiker(?:in)?)\s+(\p{Lu}\p{Ll}+(?:\s+\p{Lu}\p{Ll}+){1,2})\b""")
