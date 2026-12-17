package de.norm.events.scraper.backsteinboot

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_BREAK_TAG
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotJoins
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.endOn
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseActSlot
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate

/**
 * Pure parser for Backsteinboot's Cargo programme page. Each event is a `column-unit` with the title in `span.subtitle`,
 * `05.12.2026` or `19 - 20.12.2026` over a time range in `span.date-and-time`, and `span.text` lines: the format in
 * capitals (`CLUB`, `TALK & DISCUSSIONS`), the collaborator, `artists: …` and `entry: …`. A weekly card prints
 * `Every Wednesday` and no date, so it is skipped. The page has no event pages, so a card is keyed by date and title.
 *
 * The format line names the type. A card whose format names only a workshop, a market or open studios is out of scope
 * (EVENT_SCOPE.md §3.2), and so is a market in the title. A collaborator that is not one of the artists is the promoter:
 * `in collaboration with Climate of Fear`. The year can be mistyped (`15 - 16.08.2025` among the 2026 nights), so a
 * date over a month before today moves to the next year.
 */
class BacksteinbootProgrammePageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> =
        document
            .select("div.page column-unit:has(span.date-and-time)")
            .parseListing(logger, "a Backsteinboot card", url = sourceUrl) { parseCard(it, sourceUrl) }

    private fun parseCard(
        card: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val titleLines = card.select("span.subtitle").flatMap { it.lines() }.let(::joinColonLines)
        val title = titleLines.firstOrNull() ?: return null
        val schedule = card.select("span.date-and-time").joinToString(" ") { it.text() }.collapseWhitespace()
        val dates = readDates(schedule, title)
        if (dates == null) {
            logger.debug { "Backsteinboot '$title' prints no date ('$schedule'), skipping" }
            return null
        }
        val text = card.select("span.text").flatMap { it.lines() }.filterNot { it.all { c -> c == '~' } }
        val format = text.firstOrNull()?.takeIf { it == it.uppercase() && it.any(Char::isLetter) }
        val type = format?.let(::eventTypeOf)
        if (isOutOfScope(title, format, type)) {
            logger.debug { "Backsteinboot '$title' is a workshop, a market or open studios, skipping" }
            return null
        }
        val (start, end) = dates
        val times = TIME_RANGE.find(schedule)
        val startTime = times?.groupValues?.get(1)?.let(::parseClock)
        val endClock =
            times
                ?.groupValues
                ?.get(2)
                ?.blankToNull()
                ?.let(::parseClock)
                ?.takeUnless { type == EventType.EXHIBITION.name }
        val endDate =
            when {
                end != null -> end
                endClock != null -> endOn(start, startTime, endClock)
                else -> null
            }
        val artists = artistsOf(text, type)
        val entry = text.labelled(ENTRY)
        val priceNote =
            entry
                ?.replace(URL, "")
                ?.collapseWhitespace()
                ?.trim(' ', ':')
                ?.blankToNull()
        val price = parsePriceValue(priceNote)
        return ScrapedEvent(
            title = title,
            subtitle = titleLines.drop(1).joinToString(" ").blankToNull(),
            eventType = type ?: EventType.OTHER.name,
            typeIsFallback = type == null,
            eventDate = start,
            startTime = startTime,
            endDate = endDate,
            endTime = endClock?.takeIf { endDate != null },
            sourceUrl = sourceUrl,
            sourceId = EventSource.BACKSTEINBOOT.sourceIdPrefix + "$start-${SlugGenerator.slugify(title)}",
            ticketUrl = entry?.let { URL.find(it)?.value },
            priceBoxOffice = price,
            priceNote = priceNote,
            free = detectFree(priceBoxOffice = price, priceNote = priceNote),
            artists = artists,
            promoters = promotersOf(text, artists)
        )
    }

    /** The first and last day the card prints, the last null for one day; a date over a month past moves to the next year. */
    private fun readDates(
        schedule: String,
        title: String
    ): Pair<LocalDate, LocalDate?>? {
        val g = DATE.find(schedule)?.groupValues ?: return null
        val (start, end) =
            try {
                val last = LocalDate.of(g[YEAR].toInt(), g[END_MONTH].toInt(), g[END_DAY].toInt())
                val firstDay = g[START_DAY].blankToNull()?.toInt()
                val firstMonth = g[START_MONTH].blankToNull()?.toInt() ?: last.monthValue
                val first = firstDay?.let { LocalDate.of(if (firstMonth > last.monthValue) last.year - 1 else last.year, firstMonth, it) }
                (first ?: last) to (if (first == null) null else last)
            } catch (_: DateTimeException) {
                return null
            }
        if (!(end ?: start).isBefore(LocalDate.now(clock).minusDays(PAST_TOLERANCE_DAYS))) return start to end
        logger.warn { "Backsteinboot '$title' prints '${g[0]}', over a month past; reading it as the next year" }
        return start.plusYears(1) to end?.plusYears(1)
    }

    companion object {
        private const val START_DAY = 1
        private const val START_MONTH = 2
        private const val END_DAY = 3
        private const val END_MONTH = 4
        private const val YEAR = 5
        private const val PAST_TOLERANCE_DAYS = 31L
        private const val VENUE_NAME = "backsteinboot"

        private val DATE = Regex("""(?:(\d{1,2})(?:\.(\d{1,2}))?\.?\s*[-–]\s*)?(\d{1,2})\.(\d{1,2})\.(\d{4})""")
        private val TIME_RANGE = Regex("""(\d{1,2}:\d{2})\s*(?:[-–]\s*(\d{1,2}:\d{2}))?""")
        private val URL = Regex("""https?://\S+""")
        private val ENTRY = Regex("""^entry\s*:?""", RegexOption.IGNORE_CASE)
        private val ARTISTS = Regex("""^artists?\s*:""", RegexOption.IGNORE_CASE)
        private val COLLABORATION = Regex("""^in collaboration with\s+""", RegexOption.IGNORE_CASE)
        private val LINK_LINE = Regex("""://|^www\.|^\S+\.[a-z]{2,}(?:/\S*)?$""", RegexOption.IGNORE_CASE)
        private val LABEL = Regex("""^[\p{L} ]+:""")
        private val PARENTHESES = Regex("""\s*\([^)]*\)""")
        private val TRAILING_LIVE = Regex("""\s+live$""", RegexOption.IGNORE_CASE)
        private val LEADING_B2B = Regex(""",\s*(?=b2b\s)""", RegexOption.IGNORE_CASE)
        private val LIST_SEPARATOR = Regex(""",(?![^(]*\))""")
        private val PARTICIPATION = Regex("""\bworkshops?\b|\bmarke?t\b|\bopen studios?\b""", RegexOption.IGNORE_CASE)
        private val MARKET_TITLE = Regex("""markt\b|\bmarket\b""", RegexOption.IGNORE_CASE)

        /** The format words in the order they decide: a night billed `WORKSHOP, SONIC NEST & CLUB` is a club night. */
        private val FORMATS =
            listOf(
                Regex("""\bCLUB\b""") to EventType.PARTY.name,
                Regex("""\bCONCERT\b|\bSONIC NEST\b""") to EventType.CONCERT.name,
                Regex("""\bSHOW\b|\bPERFORMANCE\b""") to EventType.SHOW.name,
                Regex("""\bSCREENINGS?\b""") to EventType.SCREENING.name,
                Regex("""\bTALKS?\b|\bDISCUSSIONS?\b|\bREADING\b""") to EventType.READING.name,
                Regex("""\bEXHIBITION\b""") to EventType.EXHIBITION.name
            )

        /** The event type the format line names, or null for one that names none. */
        fun eventTypeOf(format: String): String? = FORMATS.firstOrNull { (pattern, _) -> pattern.containsMatchIn(format.uppercase()) }?.second

        /** A market by title, or a card whose format names only a participation format (EVENT_SCOPE.md §3.2). */
        fun isOutOfScope(
            title: String,
            format: String?,
            type: String?
        ): Boolean = MARKET_TITLE.containsMatchIn(title) || (type == null && format != null && PARTICIPATION.containsMatchIn(format))

        /** The acts after `artists:`, on its line or the next; DJs or live sets at a club night, headliners elsewhere. */
        private fun artistsOf(
            text: List<String>,
            type: String?
        ): List<ScrapedArtist> {
            if (type == EventType.EXHIBITION.name || type == EventType.SCREENING.name) return emptyList()
            val list = text.artistList() ?: return emptyList()
            val slots =
                list
                    .replace(LEADING_B2B, " ")
                    .split(LIST_SEPARATOR)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            val acts = slots.flatMap { slot -> parseActSlot(slot, SlotJoins.B2B) { cleanName(it) } }.filterNot { VENUE_NAME in it.name.lowercase() }
            return if (type == EventType.PARTY.name) acts else acts.map { it.copy(role = ArtistRole.HEADLINER, b2bWithPrevious = false) }
        }

        /** The collaborators no artist line names: `in collaboration with Climate of Fear, Sustain-Release`. */
        private fun promotersOf(
            text: List<String>,
            artists: List<ScrapedArtist>
        ): List<String> {
            val line = text.firstOrNull { COLLABORATION.containsMatchIn(it) } ?: return emptyList()
            val billed = artists.map { it.name.lowercase() }.toSet()
            return line
                .replace(COLLABORATION, "")
                .split(LIST_SEPARATOR)
                .map { cleanName(it) }
                .filter { it.isNotBlank() && it.lowercase() !in billed && !isNonArtistName(it) }
        }

        private fun cleanName(name: String): String =
            name
                .replace(PARENTHESES, "")
                .replace(TRAILING_LIVE, "")
                .collapseWhitespace()
                .trim(' ', '/', ',')

        /** The text after [label] on the first line it opens, or the next line when it stands alone. */
        private fun List<String>.labelled(label: Regex): String? {
            val index = indexOfFirst { label.containsMatchIn(it) }
            if (index < 0) return null
            return this[index].replace(label, "").trim().blankToNull() ?: getOrNull(index + 1)?.takeUnless { ':' in it.substringBefore(' ') }
        }

        /**
         * The names after `artists:`, which can run over several lines (`Maude Vôs, sleepdial,` + `DJ Strawberry, clima`),
         * up to a link or the next label.
         */
        private fun List<String>.artistList(): String? {
            val index = indexOfFirst { ARTISTS.containsMatchIn(it) }
            if (index < 0) return null
            val rest = drop(index + 1).takeWhile { !LINK_LINE.containsMatchIn(it) && !LABEL.containsMatchIn(it) }
            return (listOf(this[index].replace(ARTISTS, "")) + rest).joinToString(", ").blankToNull()
        }

        /** The element's lines, one per `<br>`, without the blank ones. */
        private fun Element.lines(): List<String> =
            html()
                .split(LINE_BREAK_TAG)
                .map {
                    Jsoup
                        .parse(it)
                        .text()
                        .collapseWhitespace()
                        .trim()
                }.filter { it.isNotEmpty() }

        /** Title lines, a line that ends in a colon joined to the next: `monthly noodle:` + `untangling artistic thinking`. */
        private fun joinColonLines(lines: List<String>): List<String> =
            lines.fold(mutableListOf()) { joined, line ->
                if (joined.lastOrNull()?.endsWith(':') == true) joined[joined.lastIndex] = "${joined.last()} $line" else joined += line
                joined
            }
    }
}
