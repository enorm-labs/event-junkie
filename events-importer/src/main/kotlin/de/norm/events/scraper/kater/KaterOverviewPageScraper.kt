package de.norm.events.scraper.kater

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.B2B_SEPARATOR
import de.norm.events.scraper.CONCESSION_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.RunningOrderClock
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotJoins
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.endsAsSentence
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.hasLiveMark
import de.norm.events.scraper.hostedActsFromTitle
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isScreeningTitle
import de.norm.events.scraper.knownBillingActs
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseActSlot
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.stripLineupBracket
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay

/**
 * Pure HTML parser for Kater Berlin's homepage programme.
 *
 * The homepage is the whole source: the `event` REST route exposes no ACF fields (`acf` comes
 * back empty) and the `/event/<slug>` pages carry nothing but a heading. Each night is an
 * `article.event[id=event-<postId>]` with a `.date-title` name and an `.entry-summary` that
 * opens with a `Wd. DD.MM HH:mm — Wd. DD.MM HH:mm` span, then an optional Resident Advisor
 * ticket link, then free prose.
 *
 * **The prose is only sometimes a lineup, and the venue marks which.** A `____________` rule
 * introduces a floor (`HOPPER`, `ACID BOGEN`, `EXTRA`, sometimes suffixed `by <presenter>`)
 * and the lines beneath are that floor's DJs — what [ScrapedArtist.stage] is for. A `SPECIALS`
 * block under the same rule is the night's side programme and bills nobody. A summary
 * with no rule is a description — a garden evening, a film night, a residency's schedule notes
 * — and yields **no** artists, rather than minting "free entry till 20:00" or a film synopsis.
 * A sentence under a floor ends that floor: Hot Mess bills one DJ, then its blurb (event 11857).
 * Shortly before a night the lines carry their set times (`02:30 Per Hammar`), which are the sets' starts. On a night of
 * several days the `Friday` and `Saturday night by …` headings date them ([FloorClock], #7960).
 *
 * A cinema night prints `Einlass 19:00, Beginn 20:00, Eintritt 10 € / ermäßigt 7 €` in its prose ([Admission]). The span's
 * opening time is the doors then, so the `Beginn` clock is the start. The concession figure is no price (#5551).
 *
 * Dates carry a weekday but no year, so the year comes from the weekday ([inferYearForWeekday]).
 *
 * @see KaterWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.katerclub.de/">Kater Berlin</a>
 */
class KaterOverviewPageScraper(
    /** Clock for the year inference, in the venue's time zone; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all event articles from the homepage, in listing order.
     *
     * @param baseUrl the URL the document was fetched from, for each event's anchor URL.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        // `.resident` and `.awareness` articles share the page and the `hentry` markup; only the
        // `event` post type is a dated night.
        val articles = document.select("article.event")
        return articles.parseListing(logger, "event article") { article ->
            parseArticle(article, baseUrl)
        }
    }

    /** Parses one `article.event` into a [ScrapedEvent], or `null` without id, title or date. */
    private fun parseArticle(
        article: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val eventId = EVENT_ID_PATTERN.find(article.id())?.groupValues?.get(1) ?: return null
        val cleanedTitle = article.textAt(".date-title")?.let(::cleanEventTitle) ?: return null
        val title = cleanedTitle.text

        val lines = summaryLines(article)
        val schedule = lines.firstOrNull()?.let(::parseSchedule)
        if (schedule == null) {
            logger.warn { "No parseable date line for Kater event '$title' ($eventId), skipping" }
            return null
        }

        val body = lines.drop(1)
        val lineup = parseLineup(body, schedule)
        val description = describe(body).takeIf { it.isNotBlank() }
        val admission = body.firstNotNullOfOrNull(::parseAdmission)

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            description = description,
            // A techno club with no category field; only an unambiguous title keyword overrides the party default.
            eventType = if (isScreeningTitle(title)) EventType.SCREENING.name else EventType.PARTY.name,
            // The venue names no style but programmes techno and house; a screening is not a club night.
            eventDate = schedule.date,
            startTime = admission?.startTime ?: schedule.startTime,
            doorsTime = admission?.doorsTime,
            endDate = schedule.endDate,
            endTime = schedule.endTime,
            // No per-event page worth fetching, so the homepage anchor is the URL.
            // Almost every night is text only; the rare flyer sits inline in the summary.
            imageUrl = article.selectFirst(".entry-summary img[src]")?.absUrl("src")?.takeIf { it.startsWith("http") },
            sourceUrl = "$baseUrl#$EVENT_ID_PREFIX$eventId",
            sourceId = "${EventSource.KATER.sourceIdPrefix}$eventId",
            priceBoxOffice = admission?.price,
            priceNote = admission?.note,
            ticketUrl = article.hrefAt("a.rsvp"),
            free = hasFreeEntryPhrase(description),
            // A night named for its curator and billed without a line-up (#339).
            artists = lineup.ifEmpty { hostedActsFromTitle(title, role = ArtistRole.DJ) }
        )
    }

    /**
     * The summary's text lines, with the ticket paragraph dropped. The summary mixes `<p>` blocks
     * and `<br>` breaks inconsistently — a floor rule and its name may sit in one paragraph while
     * the acts continue in the next — so every paragraph is flattened into one ordered stream first.
     */
    private fun summaryLines(article: Element): List<String> =
        article
            .select(".entry-summary p")
            .filter { it.selectFirst("a.rsvp") == null }
            .flatMap { paragraph -> paragraph.wholeText().split('\n') }
            .map { it.trim() }
            .filter { it.isNotBlank() }

    /**
     * Splits the summary body into floors and their acts. Empty for a summary with no `____` rule:
     * the venue's own signal that the prose is a description, and reading it as acts would mint
     * schedule notes and film synopses as artists.
     */
    private fun parseLineup(
        body: List<String>,
        schedule: Schedule
    ): List<ScrapedArtist> {
        if (body.none { FLOOR_RULE.matches(it) }) return emptyList()

        val artists = mutableListOf<ScrapedArtist>()
        var stage: String? = null
        var expectFloorName = false
        var clock = FloorClock(schedule)
        for (printed in body) {
            val slot = SLOT_TIME.find(printed)
            val line = printed.replace(SLOT_TIME, "").replace(GUEST_LEAD, "")
            when {
                FLOOR_RULE.matches(line) -> {
                    expectFloorName = true
                }

                expectFloorName -> {
                    // A `SPECIALS` block lists the night's side programme, so no stage means its lines bill nobody (#2967).
                    stage = line.replace(FLOOR_PRESENTER_SUFFIX, "").trim().takeIf { it.isNotBlank() && !SPECIALS_FLOOR.matches(it) }
                    expectFloorName = false
                    clock = FloorClock(schedule)
                }

                stage != null && readsAsProse(line) -> {
                    stage = null
                }

                // `Saturday by Muting The Noise`: a day's heading inside the floor, which bills nobody. The acts under
                // it continue under the stage in hand (#1679).
                stage != null && WEEKDAY_HEADING.containsMatchIn(line) -> {
                    WEEKDAY_HEADING.find(line)?.let(clock::openDay)
                }

                // `+ Darkroom` and `+ Daytime Market` are what else the floor offers and bill nobody (#1564). A
                // [FLOOR_NOTE] bills nobody either (#6209).
                stage != null &&
                    !NOTE_LINE.containsMatchIn(line) &&
                    !FLOOR_NOTE.containsMatchIn(line) -> {
                    val start = clock.startOf(slot)
                    artists += billedActs(line.replace(LIST_CONTINUATION, ""), stage).map { it.copy(setStart = start) }
                }
            }
        }
        return artists.distinctBy { it.name.lowercase() to it.stage }
    }

    /**
     * A sentence, or an act piece too long to be a name: the floor's acts are over and its blurb begins.
     * A short line keeps a full stop as a name does (`arkadiusz.` at FOREVER 25), and so does either side
     * of a `b2b` (`Aladdin b2b Phillip S.`, #5501).
     */
    private fun readsAsProse(line: String): Boolean =
        line.split(B2B_SEPARATOR).any { endsAsSentence(it, MIN_SENTENCE_WORDS) } ||
            actsOf(line).any { it.name.split(WHITESPACE).size > MAX_ACT_WORDS }

    /** The lines that are not part of a floor block or a bare date: the event's own blurb, if it has one. */
    private fun describe(body: List<String>): String {
        val floorStart = body.indexOfFirst { FLOOR_RULE.matches(it) }
        return (if (floorStart < 0) body else body.take(floorStart)).filterNot(DATE_LINE::matches).joinToString("\n")
    }

    /**
     * The acts of one floor line, which bills two DJs in one slot with a comma: `00:00 feelx, Wewerka` (event 7711). A live
     * mark that ends the line covers every act on it. A [knownBillingActs] name keeps its comma, `Kitty, Daisy & Lewis`.
     */
    private fun billedActs(
        line: String,
        stage: String
    ): List<ScrapedArtist> {
        val slots = if (knownBillingActs(line) != null) listOf(line) else line.split(SLOT_COMMA)
        val live = hasLiveMark(line)
        return slots.flatMap { actsOf(it, stage) }.map { if (live) it.copy(role = ArtistRole.LIVE) else it }
    }

    /**
     * The acts of one line. A trailing `[LIVE]` marker sets the role and comes off the name, as does any tail
     * [stripArtistSuffix] recognises. A duo billed with its members, `Double Penetration (FLOWWW b2b Joe Cleen)`, is one act.
     * A guest credit names a performer or nobody: `ft. Live Vocals & Performance by Boy Sim` bills Boy Sim (event 17572).
     */
    private fun actsOf(
        line: String,
        stage: String? = null
    ): List<ScrapedArtist> =
        parseActSlot(line, SlotJoins.B2B_AND_CONJUNCTIONS, stage) { part ->
            stripArtistSuffix(stripLineupBracket(part.replace(FORMAT_MARKER, "").trim()))
                .replace(PERFORMANCE_LEAD, "")
                .takeUnless { PERFORMANCE_CREDIT.matches(it) }
                .orEmpty()
        }

    /**
     * A prose line that opens the doors (`Einlass 19:00`), with its `Beginn` clock and its `Eintritt` figure, or `null` for any
     * other line. The club sells at the door, so the `Eintritt` figure is the box-office price. A concession after it is cut.
     */
    private fun parseAdmission(line: String): Admission? {
        val doorsTime = labelledClock(line, DOORS_LABEL) ?: return null
        val entry = ENTRY_CLAUSE.find(line)?.value?.trim()
        val price = entry?.let { CONCESSION.split(it).first() }?.let(::parsePriceValue)
        return Admission(doorsTime, labelledClock(line, START_LABEL), price, entry?.takeIf { price != null })
    }

    /** What a night's `Einlass` line states: [doorsTime], [startTime], the box-office [price] and the [note] that prints it. */
    private data class Admission(
        val doorsTime: LocalTime,
        val startTime: LocalTime?,
        val price: BigDecimal?,
        val note: String?
    )

    /** A night's span, once each half's year has been inferred. */
    private data class Schedule(
        val date: LocalDate,
        val startTime: LocalTime?,
        val endDate: LocalDate?,
        val endTime: LocalTime?
    ) {
        /** Whether the night runs past the morning after it opens, so a clock alone names no day. */
        val spansDays: Boolean get() = endDate != null && endDate > date.plusDays(1)

        /** The one date of the span on [weekday], or `null` when the span holds none or several. */
        fun dateOn(weekday: DayOfWeek): LocalDate? =
            generateSequence(date) { it.plusDays(1) }
                .takeWhile { it <= (endDate ?: date) }
                .singleOrNull { it.dayOfWeek == weekday }
    }

    /**
     * Dates one floor's set times. A floor of a whole weekend may open on any of its days, so on a night that
     * [spans days][Schedule.spansDays] a set has no date until a [WEEKDAY_HEADING] names one.
     */
    private class FloorClock(
        private val schedule: Schedule
    ) {
        private val doors = schedule.startTime ?: LocalTime.NOON
        private var clock = RunningOrderClock(schedule.date, dayBreak = doors).takeUnless { schedule.spansDays }
        private var heading: MatchResult? = null

        fun openDay(weekdayHeading: MatchResult) {
            if (schedule.spansDays) heading = weekdayHeading
        }

        /** The instant of a printed set time, or `null` without one or without a day to put it on. */
        fun startOf(slot: MatchResult?): Instant? {
            val time = parseTime(slot?.groupValues?.get(1)) ?: return null
            heading?.let { clock = clockUnder(it, firstSet = time) }
            heading = null
            return clock?.slot(time)?.first
        }

        /**
         * The clock of the day [heading] names. `Thursday night` at 00:30 is past midnight, and so is a set before the
         * doors on the opening day. A bare `Saturday` at 01:00 can mean either night, so it gets no clock.
         */
        private fun clockUnder(
            heading: MatchResult,
            firstSet: LocalTime
        ): RunningOrderClock? {
            val weekday = DayOfWeek.entries.first { it.name.equals("${heading.groupValues[1]}day", ignoreCase = true) }
            val day = schedule.dateOn(weekday) ?: return null
            val isNight = heading.groupValues[2].isNotEmpty()
            return when {
                day == schedule.date -> RunningOrderClock(day, dayBreak = doors)
                isNight -> RunningOrderClock(day, dayBreak = LocalTime.NOON)
                firstSet < EARLIEST_DAY_SET -> null
                else -> RunningOrderClock(day)
            }
        }
    }

    /**
     * Parses the summary's opening `Wd. DD.MM HH:mm — Wd. DD.MM HH:mm` line. Both halves are
     * read, the closing one usually the following morning (ADR-029). Neither carries a year, so
     * the weekday disambiguates each via [inferYearForWeekday]. A line without the closing half
     * still yields a start.
     */
    private fun parseSchedule(line: String): Schedule? {
        val groups = SCHEDULE_PATTERN.find(line)?.groupValues ?: return null
        val endDate = groups[END_DAY_GROUP].takeIf { it.isNotEmpty() }?.let { dateOf(it, groups[END_MONTH_GROUP], groups[END_WEEKDAY_GROUP]) }
        return dateOf(groups[DAY_GROUP], groups[MONTH_GROUP], groups[WEEKDAY_GROUP])?.let { date ->
            Schedule(
                date = date,
                startTime = parseTime(groups[TIME_GROUP]),
                endDate = endDate,
                // The column refuses a time without a date, so an unparseable closing date drops its time too.
                endTime = endDate?.let { parseTime(groups[END_TIME_GROUP]) }
            )
        }
    }

    /** A `DD.MM` with its weekday, or `null` when the pair is not a real date. */
    private fun dateOf(
        day: String,
        month: String,
        weekday: String
    ): LocalDate? =
        runCatching { MonthDay.of(month.toInt(), day.toInt()) }
            .getOrNull()
            ?.let { inferYearForWeekday(it, parseGermanWeekdayAbbreviation(weekday), clock) }

    private companion object {
        const val DOORS_LABEL = "einlass"
        const val START_LABEL = "beginn"
        val ENTRY_CLAUSE = Regex("""(?<!\p{L})eintritt(?!\p{L}).*""", RegexOption.IGNORE_CASE)
        val CONCESSION = Regex("""(?<!\p{L})(?:$CONCESSION_LABELS)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** The WordPress post id on the article, the night's only stable identity. */
        val EVENT_ID_PATTERN = Regex("""^event-(\d+)$""")

        /** The `id` prefix, reused to build the homepage anchor URL. */
        const val EVENT_ID_PREFIX = "event-"

        /** The rule the venue draws above each floor name. */
        val FLOOR_RULE = Regex("""_{3,}""")

        /** The night's date repeated above its floors, `27|11 – 28|11` (#5506). */
        val DATE_LINE = Regex("""\d{1,2}\|\d{1,2}(?:\s*[—–-]\s*\d{1,2}\|\d{1,2})?""")

        /** A `by <presenter>` tail on a floor name, dropped so the same floor groups across nights. */
        val FLOOR_PRESENTER_SUFFIX = Regex("""\s+by\s+.*$""", RegexOption.IGNORE_CASE)

        /** The block heading for the night's side programme (`Katerobics`, `Chapeau Club`), never a DJ floor. */
        val SPECIALS_FLOOR = Regex("""specials?\s*:?""", RegexOption.IGNORE_CASE)

        /**
         * A floor-block line that opens with a plus is a programme note, never an act, and one that
         * opens with `by` is a floor credit that wrapped onto its own line (`by Kater`, #1843). A line
         * that names the venue is its own programme (`GYMie Kater + Rave Olympiad`, #1843).
         */
        val NOTE_LINE = Regex("""^\+\s|^by\s+\S|\bkater\b""", RegexOption.IGNORE_CASE)

        /**
         * Two lower-case lines under a floor name that bill nobody, and after which the floor continues (event 11760): the floor's
         * tagline, `a winter evening dance series`, which opens with `a` or `an` and has three words or more; and the previous act's
         * programme, `presents „Alles Vinyl oder was?“`. Case-sensitive, unlike [NOTE_LINE], so an act named `A Guy Called Gerald`
         * or `Presents Of Mind` stays billed.
         */
        val FLOOR_NOTE = Regex("""^(?:pres(?:ents|\.)\s|an?(?:\s+\p{Ll}[\p{Ll}'’-]*){2,}$)""")

        /**
         * `Saturday by Muting The Noise`, `Sunday by 257`: a weekday and the collective hosting that
         * night's floor. The host is a booking, never a billed act, and the weekday anchors the rule
         * so a line like `Nina by Night` is untouched. A bare `Saturday night` heads a floor the
         * same way (#1843), and so does `Saturday night by Sachsentrance` (#event-1989).
         */
        val WEEKDAY_HEADING =
            Regex("""^(mon|tues|wednes|thurs|fri|satur|sun)day(\s+night)?(?:\s+by\s+\S|\s*$)""", RegexOption.IGNORE_CASE)

        /**
         * The `with` or `and` that carries a floor's list onto the next line: `Funky Chicken Club`, then `with Andreas Gessner`,
         * `Eric D. Clark`, `and Gérôme Castell` (event 14775). The line's act is the name after it. Lower case only, so an act
         * named `And Also The Trees` keeps its first word.
         */
        val LIST_CONTINUATION = Regex("""^(?:with|and|&)\s+(?=\S)""")

        /**
         * What the venue prints before a late addition: `… with special guest Heimlich Knüller` (event 12687). The act is the
         * name after it, so a bare `Special Guest` stays the placeholder it is.
         */
        val GUEST_LEAD = Regex("""^(?:(?:…|\.{3})\s*)?(?:(?:with\s+)?special\s+guests?\s*:?\s+(?=\S))?""", RegexOption.IGNORE_CASE)

        /** The comma between two acts of one slot, outside a bracket: `Clark Kent (deep house, nyc disco)` is one act. */
        val SLOT_COMMA = Regex(""",\s+(?![^()\[\]]*[)\]])""")

        /** The first set under a bare weekday heading at this hour or later is on that day, not in the night after it. */
        val EARLIEST_DAY_SET: LocalTime = LocalTime.of(6, 0)

        /** The set time a line opens with, with or without its end: `02:30 Per Hammar`. */
        val SLOT_TIME = Regex("""^(\d{1,2}:\d{2})(?:\s*[-–—]\s*\d{1,2}:\d{2})?\s+(?=\S)""")

        /** Longest an act may be before it reads as prose rather than a name, as at Renate. */
        const val MAX_ACT_WORDS = 6

        /** Fewest words in a line ending in a full stop before it reads as a sentence. */
        const val MIN_SENTENCE_WORDS = 4

        /** The lead of a guest's credit, `Performance by Boy Sim`: the performer is the name after it. */
        val PERFORMANCE_LEAD = Regex("""^performance\s+by\s+(?=\S)""", RegexOption.IGNORE_CASE)

        /** A guest credit that names a format and nobody: `Live Vocals`, `Live Rap`. */
        val PERFORMANCE_CREDIT = Regex("""(?:live\s+)?(?:vocals?|rap|percussion|sax(?:ophone)?)""", RegexOption.IGNORE_CASE)

        /** A bracketed performance-format marker appended to an act (`Vovolectr0 [LIVE]`). */
        val FORMAT_MARKER = Regex("""\s*\[[^\]]*]\s*$""")

        /** Capture-group indices of [SCHEDULE_PATTERN]; the closing half's groups are empty when the line has none. */
        const val WEEKDAY_GROUP = 1
        const val DAY_GROUP = 2
        const val MONTH_GROUP = 3
        const val TIME_GROUP = 4
        const val END_WEEKDAY_GROUP = 5
        const val END_DAY_GROUP = 6
        const val END_MONTH_GROUP = 7
        const val END_TIME_GROUP = 8

        /** One `Wd. DD.MM HH:mm` half of the schedule line. */
        private const val HALF = """([A-Za-zÄÖÜäöü]{2})\.\s*(\d{1,2})\.(\d{1,2})\.?\s+(\d{1,2}:\d{2})"""

        /** The opening schedule line: a start half, and usually a closing half after a dash of any width. */
        val SCHEDULE_PATTERN = Regex("""^$HALF(?:\s*[—–-]\s*$HALF)?""")
    }
}
