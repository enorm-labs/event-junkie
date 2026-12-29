package de.norm.events.scraper.junctionbar

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.NUMERIC_DAY_MONTH
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.selectWithSelf
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * Pure HTML parser for a single Junction Bar monthly live-music program page
 * (e.g. `program/07_2026/07_26.html`).
 *
 * Retro hand-coded HTML with a **flat** layout: inside `div.gridContainer`, an event starts at
 * a *date bar* — a `<div>` holding a `<table>` whose `<td>` carries a `strong.datum` with a
 * German `DD.MM.` date (plus the weekday and, in a `.musikstil` `strong` or `span`, either the genre or a
 * "two/three acts tonight" marker). Everything between one date bar and the next belongs to
 * that night: one or more band blocks, each a `.Stil1222` name, a `p.text` bio, artist links, a
 * band photo, and a shared `junction-bar-shop.de` ticket link. A night with no real band (only
 * a "PRIVAT PARTY" placeholder) is skipped.
 *
 * Dates mostly render year-less, and the year comes from the URL's month folder (`.../07_2026/...`), so no weekday
 * inference. A page can end with a night of the next month: a date bar with a year of its own (`2.1.27`) takes that
 * year, and a year-less one in a month earlier than the page's own is in the next year (#7612). Default show times follow the venue's SHOWTIMES
 * rule (Fri & Sat 22:00, otherwise 21:00) unless the date bar carries an explicit `HH:mm`. The
 * page's `SHOWTIMES` block can print `doors open 20:30 showtime 21:00`: those doors go to a
 * weekday night that takes the default showtime, and to no other night, because the page prints
 * no doors for a weekend night or a night with a clock of its own (#6370).
 * Recently-passed nights stay on the page and are dropped centrally at persistence
 * (`EventUpsertService`), so this parser returns every dated night as-is.
 *
 * @see JunctionBarWebsiteImporter for the fetch orchestration (listing → monthly pages).
 */
@Suppress("TooManyFunctions") // Cohesive single-responsibility parser; the inline markup needs several small field extractors.
class JunctionBarMusicOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all live-music events from one monthly program page.
     *
     * @param baseUrl the URL the document was fetched from: the year, relative image paths, and
     * each event's `sourceUrl`.
     * @return one [ScrapedEvent] per dated night listing at least one real band.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val pageMonth =
            MONTH_FOLDER_IN_URL.find(baseUrl)?.let { pageMonthOf(it) }
                ?: run {
                    logger.warn { "No MM_YYYY month folder in Junction Bar URL '$baseUrl', skipping" }
                    return emptyList()
                }
        val container = document.selectFirst("div.gridContainer") ?: document.body()
        val weekdayDoors = parseWeekdayDoors(document)

        val groups = segmentIntoNights(container, ::isDateBar)
        return groups.parseListing(logger, "Junction Bar night", url = baseUrl) { group ->
            parseNight(group, pageMonth, baseUrl, weekdayDoors)
        }
    }

    /**
     * The doors time of a weekday default night, from the `SHOWTIMES` block: `doors open 20:30`, when its `showtime` is the
     * weekday default. Null when the block is missing or prints no doors, or its showtime is another clock.
     */
    private fun parseWeekdayDoors(document: Document): LocalTime? {
        val showtimes = document.selectFirst("div:containsOwn(SHOWTIMES)")?.text() ?: return null
        val showtime = HEADER_SHOWTIME.find(showtimes)?.let { clockOf(it) }
        if (showtime != WEEKDAY_SHOWTIME) return null
        return HEADER_DOORS.find(showtimes)?.let { clockOf(it) }?.takeIf { it < WEEKDAY_SHOWTIME }
    }

    /** A date-bar child carries a `strong.datum` whose text holds a `DD.MM.` date. */
    internal fun isDateBar(child: Element): Boolean = child.selectFirst("strong.datum") != null && NUMERIC_DAY_MONTH.containsMatchIn(child.text())

    private fun parseNight(
        night: Night,
        pageMonth: YearMonth,
        baseUrl: String,
        weekdayDoors: LocalTime?
    ): ScrapedEvent? {
        val eventDate = parseDate(night.dateBar, pageMonth) ?: return null
        val ownClock = explicitShowtime(night.dateBar)

        val bands = parseBands(night.content)
        if (bands.isEmpty()) return null // "PRIVAT PARTY" or an empty night — nothing to import.

        val title = titleHeadings(bands).joinToString(TITLE_SEPARATOR)
        val ticketUrl =
            night.content
                .select("a[href*=junction-bar-shop.de]")
                .firstOrNull()
                ?.attr("href")
                ?.blankToNull()

        return ScrapedEvent(
            title = title,
            description = parseDescription(night.content),
            eventType = EventType.CONCERT.name,
            eventDate = eventDate,
            startTime = ownClock ?: defaultShowtime(eventDate),
            doorsTime = weekdayDoors.takeIf { ownClock == null && !isWeekendNight(eventDate) },
            imageUrl = parseImageUrl(night.content, baseUrl),
            sourceUrl = baseUrl,
            sourceId = buildSourceId(ticketUrl, eventDate, title),
            ticketUrl = ticketUrl,
            genre = parseGenre(night.dateBar, night.content),
            artists =
                photographedBands(bands, night.content)
                    .map { stripGuestsTail(stripArtistSuffix(it)) }
                    .filterNot { isNonArtistName(it) }
                    .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
        )
    }

    /**
     * The act without an unnamed-guests tail: `KARL RICH & special guests` bills Karl Rich (#4885). Local to this venue,
     * because a band elsewhere can carry such a tail in its name.
     */
    private fun stripGuestsTail(name: String): String = name.replace(GUESTS_TAIL, "").trim().ifBlank { name }

    /**
     * The `DD.MM.` date from the date bar. A year written after it wins (`2.1.27` is 2027). Without one, the year is
     * the [pageMonth]'s, or the next one for a month earlier than the page's own: a December page's `2.1.` is January.
     */
    private fun parseDate(
        dateBar: Element,
        pageMonth: YearMonth
    ): LocalDate? {
        val match = DATE_WITH_OPTIONAL_YEAR.find(dateBar.text()) ?: return null
        val (dayText, monthText, yearText) = match.destructured
        val day = dayText.toInt()
        val month = monthText.toInt()
        val year =
            when (yearText.length) {
                TWO_DIGIT_YEAR -> CENTURY + yearText.toInt()
                FOUR_DIGIT_YEAR -> yearText.toInt()
                else -> if (month < pageMonth.monthValue) pageMonth.year + 1 else pageMonth.year
            }
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    /** The page's month from a `MM_YYYY` folder match, or null for an impossible month such as `13`. */
    private fun pageMonthOf(match: MatchResult): YearMonth? {
        val (month, year) = match.destructured
        return runCatching { YearMonth.of(year.toInt(), month.toInt()) }.getOrNull()
    }

    /**
     * Band name(s) for the night. Each `.Stil1222` holds one act name, and a second or third act's
     * block carries `.Stil12221` instead (#2267); the nested `.two_bands_musikstil` genre span is
     * removed first, and empty shells (a genre-only wrapper span) and "PRIVAT PARTY" placeholders are dropped.
     */
    private fun parseBands(content: Elements): List<String> =
        content
            .select(".Stil1222, .Stil12221")
            .map { el ->
                el
                    .clone()
                    .also { it.select(".two_bands_musikstil").remove() }
                    .text()
                    .trim()
            }.filter { it.isNotBlank() && !it.equals(PRIVAT_PARTY, ignoreCase = true) }
            .distinct()

    /**
     * The headings that make the title. A night can repeat its billing in another script, with headings of its own
     * (`（叫我克里斯）携格律之习`, `驻场助演`), so a heading with no Latin letter is left out (#3301). A night billed
     * only in another script keeps every heading, so it still has a title.
     */
    private fun titleHeadings(bands: List<String>): List<String> = bands.filter { LATIN_LETTER.containsMatchIn(it) }.ifEmpty { bands }

    /**
     * The acts to bill. A heading can name the night rather than the band (`Tag der Gelben Einheit`,
     * whose band, Yellow Snow, only the bio and the photo name). A band photo's `alt` opens
     * `Bandfoto <name>`, ended by a `:` or a line break, so a heading that names no photographed
     * band is billed as the one photographed band no heading names, in the bio's spelling (#2267).
     * The bio is the proof: a photo name it does not contain keeps the heading (#3279), and so
     * does anything less clear-cut.
     */
    private fun photographedBands(
        bands: List<String>,
        content: Elements
    ): List<String> {
        val pictured =
            // Case-insensitive with a literal space, as legacy `[alt^=Bandfoto ]` was; web mode trims the space and would bill "Bandfoto: Why Me" (#4871).
            content.selectWithSelf("img:matchesAttr(alt, (?i)^Bandfoto\\x20)").map {
                it
                    .attr("alt")
                    .removePrefix("Bandfoto ")
                    .substringBefore(':')
                    .lineSequence()
                    .first()
                    .trim()
            }
        val unpictured = bands.filter { band -> pictured.none { it.equals(band, ignoreCase = true) } }
        val unnamed = pictured.filter { photo -> bands.none { it.equals(photo, ignoreCase = true) } }
        if (unpictured.size != 1 || unnamed.size != 1) return bands
        val bio = content.select("p.text").text()
        val name = Regex(Regex.escape(unnamed.single()), RegexOption.IGNORE_CASE).find(bio)?.value
        return bands.map { if (it == unpictured.single() && name != null) name else it }
    }

    /** The band bios (`p.text`), joined into one description. */
    private fun parseDescription(content: Elements): String? =
        content
            .select("p.text")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
            .takeIf { it.isNotBlank() }

    /** The explicit `HH:mm` a date bar can carry (`---- 21:00 ----`), which wins over the default showtime. */
    private fun explicitShowtime(dateBar: Element): LocalTime? = H_MM_CLOCK.find(dateBar.text())?.let { clockOf(it) }

    /** The venue's default showtime: Fri & Sat 22:00, every other day 21:00. */
    private fun defaultShowtime(eventDate: LocalDate): LocalTime = if (isWeekendNight(eventDate)) WEEKEND_SHOWTIME else WEEKDAY_SHOWTIME

    private fun isWeekendNight(eventDate: LocalDate): Boolean = eventDate.dayOfWeek == DayOfWeek.FRIDAY || eventDate.dayOfWeek == DayOfWeek.SATURDAY

    /** The clock of an `H:mm` match, or null for an impossible one such as `25:00`. */
    private fun clockOf(match: MatchResult): LocalTime? {
        val (h, min) = match.destructured
        return runCatching { LocalTime.of(h.toInt(), min.toInt()) }.getOrNull()
    }

    /** The first real band photo (excluding logos, decorative bars, and the ticket button), absolute. */
    private fun parseImageUrl(
        content: Elements,
        baseUrl: String
    ): String? =
        content
            .select("img")
            .map { it.attr("src").trim() }
            .firstOrNull { src -> src.isNotBlank() && DECORATIVE_IMAGE_MARKERS.none { it in src } }
            ?.let { resolveUrl(baseUrl, it) }

    /**
     * The event genre: the date bar's `.musikstil`, a `strong` or a `span` (#7587), when it names a style (not a
     * "two/three acts tonight" marker), otherwise the first band's `.two_bands_musikstil` tag.
     */
    private fun parseGenre(
        dateBar: Element,
        content: Elements
    ): String? {
        val fromDateBar =
            dateBar
                .select(".musikstil")
                .map { it.text().trim() }
                .firstOrNull { it.isNotBlank() && !ACTS_TONIGHT.containsMatchIn(it) }
        if (fromDateBar != null) return fromDateBar
        return content.select(".two_bands_musikstil").map { it.text().trim() }.firstOrNull { it.isNotBlank() }
    }

    /**
     * A stable `sourceId`: the ticket-shop page slug (the canonical identity, e.g. `funkverband`),
     * falling back to date + slugified title when a night has no ticket link.
     */
    private fun buildSourceId(
        ticketUrl: String?,
        eventDate: LocalDate,
        title: String
    ): String {
        val ticketSlug =
            ticketUrl
                ?.substringAfterLast('/')
                ?.substringBeforeLast('.')
                ?.takeIf { it.isNotBlank() }
        val identity = ticketSlug ?: "$eventDate-${SlugGenerator.slugify(title)}"
        return "${EventSource.JUNCTION_BAR.sourceIdPrefix}$identity"
    }

    companion object {
        /** The `MM_YYYY` month folder in a program URL, capturing the month and the four-digit year. */
        private val MONTH_FOLDER_IN_URL = Regex("""/(\d{2})_(\d{4})/""")

        /** A date bar's `D.M.`, with the `yy` or `yyyy` the venue can write after it for a night of the next year. */
        private val DATE_WITH_OPTIONAL_YEAR = Regex("""(\d{1,2})\.(\d{1,2})\.((?:\d{2}){0,2})(?!\d)""")
        private const val TWO_DIGIT_YEAR = 2
        private const val FOUR_DIGIT_YEAR = 4
        private const val CENTURY = 2000

        /** The "two/three acts tonight" multi-act marker that shares the `musikstil` slot with real genres. */
        private val ACTS_TONIGHT = Regex("""acts?\s+tonight""", RegexOption.IGNORE_CASE)

        /** Filename fragments identifying non-content images (logo, decorative bars, ticket button, scroll arrow). */
        private val DECORATIVE_IMAGE_MARKERS =
            listOf("tickets-button", "balken_lang", "scrollup", "junction-bar-logo")

        /** A trailing `& special guests`, `& guests` or `und Gäste`, after a name that does not end in a bracket. */
        private val GUESTS_TAIL = Regex("""(?<=[^\s)])\s+(?:&|and|und)\s+(?:special\s+)?(?:guests?|gäste)\s*$""", RegexOption.IGNORE_CASE)

        /** Any letter of the Latin script, accented ones included. */
        private val LATIN_LETTER = Regex("""\p{IsLatin}""")

        /** `doors open 20:30` and `showtime 21:00` in the page's `SHOWTIMES` block. */
        private val HEADER_DOORS = Regex("""doors\s+open\s+(\d{1,2}):(\d{2})""", RegexOption.IGNORE_CASE)
        private val HEADER_SHOWTIME = Regex("""showtime\s+(\d{1,2}):(\d{2})""", RegexOption.IGNORE_CASE)

        private const val PRIVAT_PARTY = "PRIVAT PARTY"
        private const val TITLE_SEPARATOR = " + "
        private val WEEKDAY_SHOWTIME = LocalTime.of(21, 0)
        private val WEEKEND_SHOWTIME = LocalTime.of(22, 0)
    }
}

/**
 * Splits the flat program into nights: each date bar starts a new group, and the children
 * following it (until the next date bar) are that night's content. Both programme pages are
 * flat — nights are siblings, not containers — so [isDateBar] tells them apart, and differs per page.
 */
internal fun segmentIntoNights(
    container: Element,
    isDateBar: (Element) -> Boolean
): List<Night> {
    val nights = mutableListOf<Night>()
    var current: Night? = null
    for (child in container.children()) {
        if (isDateBar(child)) {
            current = Night(dateBar = child, content = Elements())
            nights.add(current)
        } else {
            current?.content?.add(child)
        }
    }
    return nights
}

/** One night's date bar plus the content blocks that follow it until the next date bar. */
internal data class Night(
    val dateBar: Element,
    val content: Elements
)
