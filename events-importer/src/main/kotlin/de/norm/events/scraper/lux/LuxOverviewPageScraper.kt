package de.norm.events.scraper.lux

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.endsAsSentence
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay

/**
 * Pure parser for the L.U.X home page. Each night is a `main.dates > section`: a `.when` cell
 * (`Do<br>15.10.`, where the weekday picks the year, or `Do<br>7.1.&thinsp;2027`, which prints it),
 * the party name in `h2`, a tagline in `h3` and free text whose bold runs are the DJs. A line that is only
 * a clock is the start, or the doors when it reads `Tür`. With no such line, a line of labelled clocks (`Einlass 18.30 Uhr Beginn 19.30 Uhr DJ 22.00 Uhr`)
 * gives the doors and the start, and stays in the text with its DJ clock (#6401). A private party ("Geschlossene Gesellschaft")
 * is skipped, and so is a night the house is closed (`Heute mal geschlossen !`, #3964) or on its season break (`Winterpause in der L.U.X`).
 *
 * The text stays plain on purpose (#6023): its bold is layout, the DJ runs this parser reads (`DJ **Lehmann**`), taglines
 * (`**Punchy electro cuts and cosmic dance-rock tunes …**`) and clock lines (`**22.00 Uhr**`).
 */
class LuxOverviewPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val nights = document.select("main.dates > section")
        return nights.parseListing(logger, "an L.U.X night") { parseNight(it, sourceUrl) }
    }

    private fun parseNight(
        night: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val heading =
            night
                .selectFirst(".when")
                ?.brLines()
                ?.joinToString(" ")
                .orEmpty()
        val date = parseDate(heading)
        if (date == null) {
            logger.warn { "L.U.X night with date cell '$heading' has no readable date, skipping" }
            return null
        }
        val title = night.flatTextAt(".details h2")
        if (title == null) {
            logger.warn { "L.U.X night on $date has no title, skipping" }
            return null
        }
        val subtitle = night.flatTextAt(".details h3")
        if (PRIVATE_PARTY.containsMatchIn("$title $subtitle")) {
            logger.debug { "L.U.X night on $date is a private party ('$title'), skipping" }
            return null
        }
        if (CLOSED.containsMatchIn("$title $subtitle") || BREAK.containsMatchIn(title)) {
            logger.debug { "L.U.X night on $date is a closure ('$title'), skipping" }
            return null
        }
        val paragraphs = night.select(".details > p")
        val priceNote =
            paragraphs
                .lastOrNull { PRICE_LINE.containsMatchIn(it.text()) }
                ?.text()
                ?.collapseWhitespace()
                .blankToNull()
        val lines = paragraphs.filterNot { it.text().collapseWhitespace() == priceNote }.flatMap { it.brLines() }
        val (doorsTime, startTime) = nightClocks(lines)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = lines.filterNot { TIME_LINE.matches(it) }.joinToString("\n").blankToNull(),
            eventType = inferUnmarkedTitleType(title).takeUnless { it == EventType.OTHER.name } ?: EventType.PARTY.name,
            eventDate = date,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl = night.selectFirst(".bild a.ltbx[href]")?.absUrl("href").blankToNull(),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.LUX.sourceIdPrefix}$date",
            priceNote = priceNote,
            free = detectFree(priceNote = priceNote),
            artists = djs(night).map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
        )
    }

    /** The doors and the start: from the first clock-only line, else from the first line with labelled clocks. */
    private fun nightClocks(lines: List<String>): Pair<LocalTime?, LocalTime?> {
        val clock = lines.firstNotNullOfOrNull { TIME_LINE.matchEntire(it) }
        if (clock != null) {
            val time = clockTime(clock)
            val isDoors = clock.groupValues[DOORS_GROUP].isNotEmpty()
            return time.takeIf { isDoors } to time.takeUnless { isDoors }
        }
        val labelled = lines.firstOrNull { LABELLED_CLOCK.containsMatchIn(it) } ?: return null to null
        val (starts, doors) = LABELLED_CLOCK.findAll(labelled).partition { it.groupValues[LABEL_GROUP].lowercase() == START_LABEL }
        return doors.firstOrNull()?.let(::clockTime) to starts.firstOrNull()?.let(::clockTime)
    }

    private fun clockTime(match: MatchResult) = parseTime("${match.groupValues[HOUR_GROUP].padStart(2, '0')}:${match.groupValues[MINUTE_GROUP]}")

    /** The cell's date. A printed year always stands, even where another year fits the weekday. */
    private fun parseDate(heading: String): LocalDate? {
        val (weekdayName, day, month, year) = DATE_CELL.matchEntire(heading)?.destructured ?: return null
        val weekday = parseGermanWeekdayAbbreviation(weekdayName)
        return try {
            if (year.isEmpty()) {
                inferYearForWeekday(MonthDay.of(month.toInt(), day.toInt()), weekday, clock)
            } else {
                val printed = LocalDate.of(year.toInt(), month.toInt(), day.toInt())
                dateCheckedAgainstWeekday(printed, weekday, heading) { it.year == printed.year }
            }
        } catch (_: DateTimeException) {
            null
        }
    }

    /** Every bold line in the night's text that is not a clock or prose, once each, without a leading `with`. */
    private fun djs(night: Element): List<String> =
        night
            .select(".details > p strong")
            .flatMap { it.brLines() }
            .map { it.replace(WITH_LEAD, "") }
            .filterNot { TIME_LINE.matches(it) || GENRE_NOTE.matches(it) || isProse(it) || isNonArtistName(it) }
            .distinct()

    /** A bolded blurb sentence (event 14812, #5295): a long line, or a shorter one that ends like a sentence. */
    private fun isProse(line: String): Boolean = line.split(WHITESPACE).size > MAX_ACT_WORDS || endsAsSentence(line, MIN_SENTENCE_WORDS)

    private fun Element.flatTextAt(selector: String): String? = selectFirst(selector)?.text()?.collapseWhitespace().blankToNull()

    /** The element's text split at every `<br>`, nested ones included, each line flattened, blank ones dropped. */
    private fun Element.brLines(): List<String> {
        val copy = clone()
        copy.select("br").forEach { it.replaceWith(TextNode(LINE_BREAK)) }
        return copy.text().split(LINE_BREAK).mapNotNull { it.collapseWhitespace().blankToNull() }
    }

    private companion object {
        /** `Do 15.10.` or `Do 7.1. 2027`, the `.when` cell with its line break flattened. `\p{Z}` matches the thin space before the year. */
        val DATE_CELL = Regex("""^(\p{L}{2})\.?\s+(\d{1,2})\.(\d{1,2})(?:\.[\s\p{Z}]*(\d{4})|\.?)$""")

        /** `21.00 Uhr`, `Tür 21.00 Uhr`, `21.00 - Late`: a line that holds only the night's clock. */
        val TIME_LINE = Regex("""^(?:(tür|einlass)\s*:?\s*)?(?:ab\s+)?(\d{1,2})[.:](\d{2})(?:\s*uhr)?(?:\s*[-–].*)?$""", RegexOption.IGNORE_CASE)

        /**
         * `Einlass 18.30 Uhr`, `Beginn 19.30 Uhr`: one labelled clock inside a longer line. Its groups line up with
         * [TIME_LINE]'s, and the lookbehind keeps `Konzertbeginn` out.
         */
        val LABELLED_CLOCK = Regex("""(?<!\p{L})(tür|einlass|beginn)\s*:?\s*(?:ab\s+)?(\d{1,2})[.:](\d{2})(?:\s*uhr)?""", RegexOption.IGNORE_CASE)

        /** A line of lower-case genre words joined by dashes under a DJ: `electropop - weird tunes`. */
        val GENRE_NOTE = Regex("""\p{Ll}[\p{Ll}\s]*(?:\s-\s\p{Ll}[\p{Ll}\s]*)+""")

        /** `with DJ RIGO`: the house bills a night's one DJ as a phrase. */
        val WITH_LEAD = Regex("""^(?:with|w/|mit)\s+""", RegexOption.IGNORE_CASE)

        /** `DJ Foo b2b DJ Bar` is five words; a billing line longer than six is a sentence. */
        const val MAX_ACT_WORDS = 6

        /** Shorter, so `Bleach!` or `Pop Will Eat Itself!` stays an act. */
        const val MIN_SENTENCE_WORDS = 5

        const val DOORS_GROUP = 1
        const val LABEL_GROUP = 1
        const val START_LABEL = "beginn"
        const val HOUR_GROUP = 2
        const val MINUTE_GROUP = 3

        /** A private-use character, so the whitespace collapsing in `text()` keeps it. */
        const val LINE_BREAK = "\uE000"

        val PRICE_LINE = Regex("""eintritt|spende|€|euro""", RegexOption.IGNORE_CASE)
        val PRIVATE_PARTY = Regex("""geschlossene\s+gesellschaft|privat[-\s]*party""", RegexOption.IGNORE_CASE)

        /** The whole word only, so `Geschlossene Gesellschaft` stays with [PRIVATE_PARTY]. */
        val CLOSED = Regex("""\b(?:geschlossen|closed)\b""", RegexOption.IGNORE_CASE)

        /** The house's season break, `Winterpause in der L.U.X` (event 17219): a notice, not a night. */
        val BREAK = Regex("""\b(?:winter|sommer|weihnachts)pause\b""", RegexOption.IGNORE_CASE)
    }
}
