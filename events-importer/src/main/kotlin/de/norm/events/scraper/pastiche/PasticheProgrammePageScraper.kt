package de.norm.events.scraper.pastiche

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_BREAK_TAG
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotPart
import de.norm.events.scraper.backToBackParts
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.endOn
import de.norm.events.scraper.firstUnpaired
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseEnglishMonthAbbreviation
import de.norm.events.scraper.parseEnglishWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitFurther
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay

/**
 * Pure parser for Pastiche's Cargo programme page, one month at a time. Each event is a `column-set` under
 * `div.pages`: the first `column-unit` holds `Thurs, 22nd Oct` over `21:00 - 23:00`, the second the title in
 * `<b>` over a format line (`Live Set*`), the third a short text and a button to the event's own page. A bold part that
 * starts lower case after other heading text continues it: `Music Production<br><b>for Beginners</b>` is one title.
 *
 * The page prints no year, so the year is the one nearest today on the printed weekday ([inferYearForWeekday]).
 * A weekday the page mistypes would put the night in the past year: the December 2026 page printed `Sat, 20th Dec`
 * for a Sunday. A date more than a month before today is therefore the next one on that month and day.
 * A workshop, the record fair and any other fair are out of scope (EVENT_SCOPE.md §3.2, §3.3), named in the title, the
 * format line or the name of the event's own page. A night whose
 * format line names no format is a concert: the venue asks guests to treat every listening event as one. It is a party
 * only when its text says so, as the NYE night of 2026 did (event 16830).
 *
 * A shared night puts each act on its own line of the `<b>`: `Rikuto Fujimoto<br>Jongho & Fe` is three acts.
 * A first line that is the venue's own name is not part of the title: `PASTICHE<br>NYE` is `NYE`. A jam night
 * bills nobody, because the house band plays it. One title line is one act, `&` included, unless the text names each
 * part on its own: `Mehmet Aslan & Hogir` is two when the text says "Developed alongside Hogir" (event 16827).
 *
 * A row is keyed by its page's slug. A row whose link another row shares, or whose page names another night ([ownsPage]), is keyed
 * by date and title instead. Only the night the page names takes its text, poster and ticket link.
 */
class PasticheProgrammePageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val rows = document.select("div.pages column-set:has(> column-unit[slot=2])").filter { it.titleText() != null }
        val shared =
            rows
                .mapNotNull { row -> row.pageHref()?.let { resolveUrl(sourceUrl, it) } }
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        val programme = Programme(sourceUrl, shared)
        return rows.parseListing(logger, "a Pastiche programme row") { parseRow(it, programme) }
    }

    private fun parseRow(
        row: Element,
        programme: Programme
    ): ScrapedEvent? {
        val title = row.titleText() ?: return null
        val format =
            row
                .unit(TITLE_SLOT)
                ?.text()
                ?.collapseWhitespace()
                ?.let { formatLine(it, title) }
        // The event page's own name counts too: the venue renamed its fair's row and kept the page `christmas-fair-i-13-12` (event 17516).
        if (isOutOfScope(title, format, row.blurb()) || row.pageHref()?.let(OUT_OF_SCOPE::containsMatchIn) == true) {
            logger.debug { "Pastiche '$title' is a workshop or a fair, skipping" }
            return null
        }
        val date = readDate(row.schedule(), title)
        if (date == null) {
            logger.warn { "Pastiche '$title' has no readable date ('${row.schedule()}'), skipping" }
            return null
        }
        return toEvent(row, title, format, date, programme)
    }

    private fun toEvent(
        row: Element,
        title: String,
        format: String?,
        date: LocalDate,
        programme: Programme
    ): ScrapedEvent {
        val (sourceUrl, sharedPages) = programme
        val times = TIME_RANGE.find(row.schedule())
        val start = times?.groupValues?.get(1)?.let(::readClock)
        val end =
            times
                ?.groupValues
                ?.get(2)
                ?.blankToNull()
                ?.let(::readClock)
        val linked = row.pageHref()?.let { resolveUrl(sourceUrl, it) }
        val pageUrl = linked?.takeIf { ownsPage(it, date, it in sharedPages) }
        if (linked != null && pageUrl == null) {
            logger.warn { "Pastiche '$title' on $date links the page $linked, which is not its own; keying it by date and title" }
        }
        val pageKey = pageUrl?.takeUnless { it in sharedPages }?.let(::pageSlug)
        val buttonText =
            row
                .pageButton()
                ?.text()
                ?.collapseWhitespace()
                ?.uppercase()
        val lines = row.titleLines()
        val blurb = row.blurb()
        val type = eventTypeOf(title, format) ?: partyOf(format, blurb)
        return ScrapedEvent(
            title = lines.joinToString(", "),
            subtitle = format,
            description = blurb,
            eventType = type ?: EventType.CONCERT.name,
            typeIsFallback = type == null,
            eventDate = date,
            startTime = start,
            endDate = end?.let { endOn(date, start, it) },
            endTime = end,
            sourceUrl = pageUrl ?: sourceUrl,
            sourceId = EventSource.PASTICHE.sourceIdPrefix + (pageKey ?: "$date-${SlugGenerator.slugify(title)}"),
            ticketUrl = pageUrl?.takeIf { buttonText in TICKET_BUTTONS },
            soldOut = buttonText == SOLD_OUT,
            free = buttonText in FREE_BUTTONS,
            artists = artistsOf(lines, format, blurb)
        )
    }

    /**
     * `Thurs, 22nd Oct` at the year nearest today that falls on the printed weekday, or null for an unreadable date.
     * A programme lists coming nights, so a weekday-inferred date over a month past is a mistyped weekday.
     */
    private fun readDate(
        schedule: String,
        title: String
    ): LocalDate? {
        val groups = DAY.find(schedule)?.groupValues ?: return null
        val month = parseEnglishMonthAbbreviation(groups[MONTH].take(MONTH_PREFIX)) ?: return null
        val monthDay =
            try {
                MonthDay.of(month, groups[DAY_OF_MONTH].toInt())
            } catch (_: DateTimeException) {
                return null
            }
        val inferred = inferYearForWeekday(monthDay, parseEnglishWeekdayAbbreviation(groups[WEEKDAY].take(MONTH_PREFIX)), clock)
        val today = LocalDate.now(clock)
        if (!inferred.isBefore(today.minusDays(PAST_TOLERANCE_DAYS))) return inferred
        val kept = monthDay.atYear(today.year).let { if (it.isBefore(today)) monthDay.atYear(today.year + 1) else it }
        logger.warn { "Pastiche '$title' prints '${groups[0]}', whose weekday falls on $inferred; keeping $kept" }
        return kept
    }

    companion object {
        /**
         * Whether a row is a participation format or a market (EVENT_SCOPE.md §3.2, §3.3), on its title or format line.
         * Its blurb counts for a workshop only: a concert's blurb can name the record fair it shares a weekend with. A course is a
         * workshop: `for Beginners` in the title, `learn the basics` in the blurb, as the Ableton course of January 2027.
         */
        fun isOutOfScope(
            title: String,
            format: String?,
            blurb: String? = null
        ): Boolean = listOfNotNull(title, format).any { OUT_OF_SCOPE.containsMatchIn(it) } || blurb?.let(WORKSHOP::containsMatchIn) == true

        /** The event type the format line names, else the title, or null for a night that names none. */
        fun eventTypeOf(
            title: String,
            format: String?
        ): String? =
            listOfNotNull(format, title).firstNotNullOfOrNull { text ->
                FORMATS.firstOrNull { (pattern, _) -> pattern.containsMatchIn(text) }?.second
            }

        private const val DATE_SLOT = 0
        private const val TITLE_SLOT = 1
        private const val DETAILS_SLOT = 2
        private const val WEEKDAY = 1
        private const val DAY_OF_MONTH = 2
        private const val MONTH = 3
        private const val MONTH_PREFIX = 3
        private const val SOLD_OUT = "SOLD OUT"

        /** A sold-out night's button still links its shop page (#6312). `RSVP!` links nothing to buy. */
        private val TICKET_BUTTONS = setOf("TICKETS", SOLD_OUT)
        private val FREE_BUTTONS = setOf("FREE", "FREE ENTRY")
        private const val PAST_TOLERANCE_DAYS = 31L
        private const val VENUE_NAME = "Pastiche"
        private val DAY = Regex("""^(\p{L}+)\.?,?\s+(\d{1,2})(?:st|nd|rd|th)?\.?\s+(\p{L}+)""", RegexOption.IGNORE_CASE)
        private val OUT_OF_SCOPE = Regex("""\bworkshops?\b|\bfor beginners\b|\bfairs?\b|\bplattenb(?:ö|oe)rse\b""", RegexOption.IGNORE_CASE)
        private val WORKSHOP = Regex("""\bworkshops?\b|\blearn the basics\b""", RegexOption.IGNORE_CASE)
        private val LIVE = Regex("""\blive\b""", RegexOption.IGNORE_CASE)
        private val JAM = Regex("""\bjam (?:night|session)$""", RegexOption.IGNORE_CASE)
        private val DJ = Regex("""\bdj\b""", RegexOption.IGNORE_CASE)
        private val LISTENING = Regex("""\blistening\b""", RegexOption.IGNORE_CASE)
        private val VINYL_OR_HYBRID = Regex("""\bvinyl\b|\bhybrid\b""", RegexOption.IGNORE_CASE)
        private val PARTY = Regex("""\bdance event\b|\bparty\b""", RegexOption.IGNORE_CASE)
        private val FORMATS =
            listOf(
                Regex("""\bquiz""", RegexOption.IGNORE_CASE) to EventType.QUIZ.name,
                Regex("""\bscreening\b|\bfilm\b|\bcinema\b""", RegexOption.IGNORE_CASE) to EventType.SCREENING.name,
                Regex("""\btalks?\b|\breading\b|\bbook\b|\bpanel\b|\bin conversation\b""", RegexOption.IGNORE_CASE) to EventType.READING.name,
                Regex("""\blive\b|\bdj\b|\blistening\b|\bconcert\b|\balbum\b""", RegexOption.IGNORE_CASE) to EventType.CONCERT.name
            )

        /**
         * PARTY for a night whose format line names no format when its text calls it a `dance event` or a `party`, else null.
         */
        fun partyOf(
            format: String?,
            text: String?
        ): String? =
            EventType.PARTY.name.takeIf {
                text != null && PARTY.containsMatchIn(text) && (format == null || billedRole(format, text) == null)
            }

        /**
         * The acts a `Live`, `DJ`, `Vinyl` or `Hybrid` format line bills under the title. A second title line means a shared night,
         * so `&` splits there always, and on one line only when [blurb] names the parts apart ([actsNamedApart]).
         */
        private fun artistsOf(
            titleLines: List<String>,
            format: String?,
            blurb: String?
        ): List<ScrapedArtist> {
            if (titleLines.lastOrNull()?.let(JAM::containsMatchIn) == true) return emptyList()
            val role = format?.let { billedRole(it, blurb) } ?: return emptyList()
            val acts =
                if (titleLines.size > 1) {
                    titleLines.flatMap { line -> headlinersFromTitle(line).map { SlotPart(it.name) } }
                } else {
                    titleLines.flatMap(::backToBackParts).flatMap { part -> part.splitFurther { actsNamedApart(it, blurb) } }
                }
            return acts
                .filterNot { isNonArtistName(it.text) }
                .firstUnpaired()
                .map { ScrapedArtist(name = it.text, role = role, b2bWithPrevious = it.b2bWithPrevious) }
        }

        /**
         * The role of the act under the title, or null for a night that names nobody. A vinyl or hybrid set is a DJ's. A listening session names an act only
         * when its blurb calls the host a DJ: the title can also be an archive or a label, such as `Palestinian Sound Archive`.
         */
        private fun billedRole(
            format: String,
            blurb: String?
        ): ArtistRole? =
            when {
                DJ.containsMatchIn(format) -> ArtistRole.DJ
                LIVE.containsMatchIn(format) -> ArtistRole.HEADLINER
                VINYL_OR_HYBRID.containsMatchIn(format) -> ArtistRole.DJ
                LISTENING.containsMatchIn(format) && blurb != null && DJ.containsMatchIn(blurb) -> ArtistRole.DJ
                else -> null
            }

        /** The row's text after its title, without the asterisk the venue puts after a format. */
        private fun formatLine(
            text: String,
            title: String
        ): String? =
            (if (text.startsWith(title)) text.removePrefix(title) else text.replaceFirst(title, ""))
                .trim()
                .trimEnd('*')
                .trim()
                .blankToNull()

        private fun Element.unit(slot: Int): Element? = selectFirst("> column-unit[slot=$slot]")

        /** The first column's text: the date, then the time range. */
        private fun Element.schedule(): String = unit(DATE_SLOT)?.text()?.collapseWhitespace().orEmpty()

        /** The third column's text without its button. */
        private fun Element.blurb(): String? =
            unit(DETAILS_SLOT)
                ?.clone()
                ?.apply { select("a").remove() }
                ?.paragraphText()

        private fun Element.titleText(): String? {
            val bold = unit(TITLE_SLOT)?.firstTitleBold() ?: return null
            return partlyBoldHeading(bold) ?: cleanTitle(bold.text())
        }

        /** The title's lines, one per `<br>` in its `<b>`. A heading bold only in part is one line. */
        private fun Element.titleLines(): List<String> {
            val bold = unit(TITLE_SLOT)?.firstTitleBold() ?: return emptyList()
            partlyBoldHeading(bold)?.let { return listOf(it) }
            return bold
                .html()
                .split(LINE_BREAK_TAG)
                .mapNotNull { cleanTitle(Jsoup.parse(it).text()) }
                .let { lines -> if (lines.size > 1 && lines.first().equals(VENUE_NAME, ignoreCase = true)) lines.drop(1) else lines }
        }
    }
}

/**
 * The parts of a one-line act joined by `&`, when [text] names each of them on its own as a whole word. A mention that joins
 * the parts, such as `A and B`, `A, B` or the full name, does not count. Otherwise the act whole: a duo's name keeps its `&`.
 */
internal fun actsNamedApart(
    act: String,
    text: String?
): List<String> {
    val parts = act.split(AMPERSAND).map { it.trim() }.filter { it.isNotBlank() }
    if (parts.size < 2 || text == null) return listOf(act)
    val rest = text.replace(joinedSpan(parts), " ")
    return if (parts.all { wholeWord(Regex.escape(it)).containsMatchIn(rest) }) parts else listOf(act)
}

/** Two or more of [parts], in any order, joined by `and`, `und`, `&`, `+` or a comma. */
private fun joinedSpan(parts: List<String>): Regex {
    val part = parts.joinToString("|", "(?:", ")") { Regex.escape(it) }
    return wholeWord("$part(?:$JOINER$part)+")
}

private fun wholeWord(pattern: String) = Regex("""(?<![\p{L}\p{N}])$pattern(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

private const val JOINER = """(?:\s*(?:[,&+]|\b(?:and|und)\b)\s*)+"""

private val AMPERSAND = Regex("""\s*&\s*""")

/** `21:00 - 23:00`, or a start alone. */
internal val TIME_RANGE = Regex("""(\d{1,2}[:.]\d{2})\s*(?:[-–]\s*(\d{1,2}[:.]\d{2}))?""")

internal fun readClock(text: String): LocalTime? = parseClock(text.replace('.', ':'))

private fun pageSlug(url: String): String = URI(url).path.trim('/')

/**
 * Whether the page at [url] is the night on [date]. The venue can give two rows one link: in December 2026 the jam night's button
 * opened Elena Colombi's page (#6526). A page whose slug ends in `-<d>-<m>` is the night on that day, before any counter Cargo
 * adds (`megiapa-i-live-i-27-10-1`). A page without that tail is the row's own unless another row links it too.
 */
private fun ownsPage(
    url: String,
    date: LocalDate,
    shared: Boolean
): Boolean {
    val day = SLUG_DAY.find(pageSlug(url))?.groupValues ?: return !shared
    return day[1].toInt() == date.dayOfMonth && day[2].toInt() == date.monthValue
}

private val SLUG_DAY = Regex("""-(\d{1,2})-(\d{1,2})(?:-\d+)?$""")

/** A programme page's URL, and the page links more than one of its rows share. */
private data class Programme(
    val url: String,
    val sharedPages: Set<String>
)

/** The button to the event's own page, in a programme row's third column. */
private fun Element.pageButton(): Element? = selectFirst("> column-unit[slot=2] a[href]:not([href^=#])")

private fun Element.pageHref(): String? = pageButton()?.attr("href")?.blankToNull()

private fun Element.firstTitleBold(): Element? = select("b").firstOrNull { cleanTitle(it.text()) != null }

/**
 * The heading when its [bold] part starts lower case after text of its own, as one line up to the end of the bold part:
 * `Music Production<br><b>for Beginners</b>` is `Music Production for Beginners`. Null for any other heading.
 */
private fun partlyBoldHeading(bold: Element): String? {
    val boldText = bold.text()
    if (boldText.firstOrNull()?.isLowerCase() != true) return null
    val lead =
        bold
            .parent()
            ?.takeIf { it.tagName() == "span" }
            ?.text()
            ?.substringBefore(boldText)
            ?.trim()
    return lead?.takeIf { it.isNotEmpty() }?.let { cleanTitle("$it $boldText") }
}

private fun cleanTitle(text: String): String? =
    text
        .collapseWhitespace()
        .trimEnd('*')
        .trim()
        .blankToNull()
