package de.norm.events.scraper.renate

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotJoins
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.crewNames
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.endAfterTitleLength
import de.norm.events.scraper.hostedActsFromTitle
import de.norm.events.scraper.hostingCrewsFromTitle
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.lastDayOfParty
import de.norm.events.scraper.parseActSlot
import de.norm.events.scraper.parseEnglishWeekdayAbbreviation
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseNumericDayMonth
import de.norm.events.scraper.stripFriendsTail
import de.norm.events.scraper.stripLineupBracket
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLines
import de.norm.events.scraper.withFrameActs
import de.norm.events.scraper.withTitleCrews
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay

/**
 * Pure HTML parser for Renate's homepage programme.
 *
 * Each night is a `.prog-row`: a `.prog-day` weekday, a year-less `.prog-date`, a `.prog-title`, the spaces in use
 * (`.cat-btn`), a Resident Advisor `.ticket-link`, and a `.prog-text` block with the per-floor lineup. The trailing
 * `.prog-row.blog-row` is a news post, excluded by requiring a date. A dated row that announces a series (`OUR HOUSE IS
 * YOUR HOUSE: Free winter events`, event 11884) bills nobody and names no night, so it is skipped too.
 *
 * **The lineup needs two guards, because the venue reuses `<strong>` for prose.** A `<strong>` heading opens a floor
 * only when it starts with one of the actual floor names ([FLOOR_HEADING]) — `Garten für alle!` is a slogan, `hosted by
 * Neer` a continuation of the heading above, `House of Lunacy presents THE VILLAGE` a festival blurb, none a floor. And
 * a line beneath a floor is an act only when short enough to be a name ([MAX_ACT_WORDS]); the venue mixes workshop
 * schedules and multi-sentence policy text into the same block.
 *
 * **A single-space night names no floor at all** — SENSUS lists eleven DJs under a bare `CLUB` badge with no heading
 * (#1582). Then the one `.cat-btn` is the stage, but only when every line reads as a name: a night describing itself in
 * prose under the same badge (House of Lunacy) still yields nothing.
 *
 * **The start time is the earliest floor's.** A floor heading can carry its opening time — `GARDEN (from 14:00, FREE
 * until 20:00)`, `RED hosted by Fluid Vision (from 01:00)` (#2627), `BLACK- OPENS @ 00:00` — and the night starts when
 * its first floor opens. Most headings print none, and then the row's own text decides ([fallbackStartTimeOf], #4818).
 * A night that prints no time anywhere, as a CLUB-only night, has no start time.
 *
 * The text stays plain on purpose (#6023): its bold is layout, the floor headings (`**RED (hosted by Loveshack)**`) and
 * the day and time lines (`**SA** **16:00 - 22:00**`).
 *
 * @see RenateWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.renate.cc/">Renate Berlin</a>
 */
class RenateOverviewPageScraper(
    /** Clock for the year inference, in the venue's time zone; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all event rows from the homepage, in listing order.
     *
     * @param baseUrl the URL the document was fetched from, stored as each event's
     * [ScrapedEvent.sourceUrl] — no per-event page.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        // A `.prog-row.blog-row` carries a news post; requiring a date keeps only real nights.
        val rows = document.select(".prog-row:has(.prog-date)")
        return rows.parseListing(logger, "Renate row") { row ->
            parseRow(row, baseUrl)
        }
    }

    /** Parses one `.prog-row` into a [ScrapedEvent], or `null` without a title or usable date. */
    private fun parseRow(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val cleanedTitle = row.textAt(".prog-title")?.let(::cleanEventTitle) ?: return null
        val title = cleanedTitle.text
        val eventDate = parseRowDate(row)
        if (eventDate == null) {
            logger.warn { "No parseable date for Renate event '$title', skipping" }
            return null
        }
        val text = row.selectFirst(".prog-text")
        val lines = text?.let { lineupLines(it.select("p")) }.orEmpty()
        val artists =
            parseLineup(row, lines)
                .ifEmpty { hostedActsFromTitle(title, role = ArtistRole.DJ) }
                .ifEmpty { titleLineup(title) }
        if (artists.isEmpty() && SERIES_ANNOUNCEMENT.containsMatchIn(title)) {
            logger.info { "Renate row '$title' announces a series, not a night, skipping" }
            return null
        }

        val openingLines = text?.let { lineupLines(openingDayOf(it)) }.orEmpty()
        val startTime = startTimeOf(openingLines) ?: fallbackStartTimeOf(row, eventDate, openingLines)
        val lengthEnd = endAfterTitleLength(title, eventDate, startTime)
        // The heading outranks the length for the day, and the length adds its time only when both name one day.
        val endDate = text?.let { lastDayOf(it, eventDate) } ?: lengthEnd?.toLocalDate()

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            // A techno club stating no category; `.cat-btn` names the spaces in use (CLUB / GARTEN), not a
            // kind of event.
            eventType = EventType.PARTY.name,
            // The venue names no style but programmes techno and house, so the venue is the default, as at Tresor.
            eventDate = eventDate,
            startTime = startTime,
            endDate = endDate,
            endTime = lengthEnd?.takeIf { it.toLocalDate() == endDate }?.toLocalTime(),
            // No per-event page, so every night points at the programme and takes its identity from date
            // plus slugified title.
            sourceUrl = baseUrl,
            sourceId = EventSource.RENATE.dateTitleId(eventDate, title),
            ticketUrl = row.hrefAt(".ticket-link"),
            description = text?.let(::proseOf),
            artists = artists
        ).withTitleCrews(RENATE_NAMES, klubnachtCrews(title).ifEmpty { hostingCrewsFromTitle(title, RENATE_NAMES) })
    }

    /**
     * The row's `Thu.` / `06.08.` date pair, year from the weekday: the programme prints no year
     * and runs across the turn of the year ([inferYearForWeekday]).
     */
    private fun parseRowDate(row: Element): LocalDate? {
        val monthDay = parseNumericDayMonth(row.textAt(".prog-date").orEmpty()) ?: return null
        // The weekday is English on this page and German on some rows.
        val day = row.textAt(".prog-day")?.trim(' ', '.')
        val weekday = parseEnglishWeekdayAbbreviation(day) ?: parseGermanWeekdayAbbreviation(day)
        return inferYearForWeekday(monthDay, weekday, clock)
    }

    /**
     * The night's DJs grouped by floor. The markup is inconsistent: most nights put each floor
     * heading and act in its own paragraph, some pack a whole night — headings included — into one
     * paragraph split by `<br>`. So the block is flattened to an ordered run of lines and the floor
     * switches whenever a line *names* a floor.
     *
     * A paragraph that is nothing but a non-floor `<strong>` is skipped outright: the slogan
     * (`Garten für alle!`), a heading continuation (`hosted by Neer`) and festival blurbs, the
     * first two short enough to pass the act-line guard. The shared policy block (`.info-text`) is
     * excluded for the same reason.
     */
    private fun parseLineup(
        row: Element,
        lines: List<String>
    ): List<ScrapedArtist> {
        val artists = mutableListOf<ScrapedArtist>()
        var stage: String? = if (lines.none { floorNameOf(it) != null }) bareLineupStage(row, lines) else null

        for (line in lines) {
            val floor = floorNameOf(line)
            val current = stage
            when {
                floor != null -> {
                    stage = floor
                }

                current != null && isActLine(line) -> {
                    artists += parseActSlot(line, SlotJoins.B2B_AND_CONJUNCTIONS, current, ::stripLineupBracket)
                }
            }
        }
        // An act billed on two floors of one night would produce two `event_artist` rows for one
        // (event, artist) pair and hit the unique constraint, failing the whole import — first billing
        // wins, keeping its floor.
        return artists.distinctBy { it.name.lowercase() }
    }

    /**
     * The earliest opening time in a floor heading, or `null` when no heading prints one. A time
     * before noon is past midnight, so a RED floor `from 01:00` never beats a GREEN `from 22:00`.
     */
    private fun startTimeOf(lines: List<String>): LocalTime? =
        lines
            .filter { floorNameOf(it) != null }
            .mapNotNull { line -> FLOOR_OPENS.find(line)?.let(::timeOf) }
            .minByOrNull(::nightOrder)

    /**
     * The stage for a block with no floor heading: the night's only space badge, when the block is
     * nothing but names. `null` for a multi-space night (which floor?) or for prose.
     */
    private fun bareLineupStage(
        row: Element,
        lines: List<String>
    ): String? {
        val badges = row.select(".cat-btn").map { it.text().trim().uppercase() }.filter { it.isNotBlank() }
        val names = lines.filter { it.isNotBlank() }
        val readsAsLineup = names.size >= MIN_BARE_LINEUP_LINES && names.all { isActLine(it) && !SENTENCE_END.containsMatchIn(it) }
        return badges.singleOrNull()?.takeIf { readsAsLineup }
    }

    /**
     * The lineup block's paragraphs flattened into one ordered run of lines. A paragraph that is
     * only a `<strong>` heading contributes that heading, and only when it names a floor —
     * otherwise it is the slogan, a host credit or a festival blurb, all short enough to survive
     * the act-line guard. Every other paragraph contributes its `<br>`-split lines, which makes
     * one-paragraph nights parse like paragraph-per-act ones.
     */
    private fun lineupLines(paragraphs: List<Element>): List<String> =
        paragraphs
            .filter { it.closest(".info-text") == null }
            .flatMap { paragraph ->
                val whole = paragraph.text().trim()
                if (paragraph.selectFirst("strong")?.text()?.trim() == whole) {
                    listOfNotNull(whole.takeIf { floorNameOf(it) != null })
                } else {
                    paragraph.textLines()
                }
            }

    /** The floor a heading or line names, or `null`. */
    private fun floorNameOf(line: String): String? =
        FLOOR_HEADING
            .find(line)
            ?.value
            ?.trim()
            ?.uppercase()

    /**
     * Whether [line] is an act name rather than prose, a schedule note or an unfilled slot. The
     * venue mixes all of them into the same run as its DJs and marks none differently:
     * - longer than [MAX_ACT_WORDS] words is prose (a policy sentence, a festival blurb). A `b2b` pairing counts per side,
     * so `Olivier Shiva b2b Angelo Miles b2b Guidon` is three acts (event 18990);
     * - a clock time is a schedule line ("Workshops starting from 16:00"), not a performer;
     * - a `hosted by …` line credits the collective curating a floor — both as a heading
     * continuation and inside a run of `<br>`-split lines;
     * - the venue's "+ more tba" placeholder names nobody yet;
     * - a line ending in `:` is a lead-in label (`Performances by:`, #2418). A floor heading that
     * ends in one (`RED:`) never reaches this check.
     *
     * The cost: an unusually wordy billing is dropped rather than mangled.
     */
    private fun isActLine(line: String): Boolean =
        line.isNotBlank() &&
            line.split(B2B).all { it.trim().split(WHITESPACE).size <= MAX_ACT_WORDS } &&
            !H_MM_CLOCK.containsMatchIn(line) &&
            !HOST_CREDIT.containsMatchIn(line) &&
            !line.trimEnd().endsWith(':') &&
            !isUnannouncedAct(line)

    /** True when [line] is the venue's "more acts to come" placeholder rather than a name. */
    private fun isUnannouncedAct(line: String): Boolean = isNonArtistName(line) || isNonArtistName(line.replaceFirst(MORE_PREFIX, "").trim())

    private companion object {
        /** Fewer lines than this under a bare badge is a note, not a line-up. */
        const val MIN_BARE_LINEUP_LINES = 3

        val SENTENCE_END = Regex("""[.!?:,]$""")

        /** A title naming events in the plural: a programme announcement, never one night. */
        val SERIES_ANNOUNCEMENT = Regex("""\b(?:events|veranstaltungen)\b""", RegexOption.IGNORE_CASE)

        /** The separator of a `b2b` pairing, each side a name of its own. */
        val B2B = Regex("""\s+b2b\s+""", RegexOption.IGNORE_CASE)

        /** A `hosted by …` credit for the collective curating a floor. */
        val HOST_CREDIT = Regex("""\bhosted\s+by\b""", RegexOption.IGNORE_CASE)

        /** A floor heading's opening time: `(from 14:00, FREE until 20:00)` or `OPENS @ 00:00`. */
        val FLOOR_OPENS = Regex("""(?:\(from|\bopens\s*@)\s*(\d{1,2}):(\d{2})\b""", RegexOption.IGNORE_CASE)

        /** The venue's "more acts to come" prefix, stripped before the shared placeholder check. */
        val MORE_PREFIX = Regex("""^\+?\s*more\s+""", RegexOption.IGNORE_CASE)
    }
}

private const val SECONDS_PER_DAY = 86_400

/**
 * The actual floor names, matched at the start of a `<strong>` heading. Curated because
 * `<strong>` is also the slogan (`Garten für alle!` — the garden floor is spelled `GARDEN`, so
 * the German spelling is deliberately absent), a continuation line (`hosted by Neer`) and
 * festival prose. `TOP SECRET` precedes `SECRET` so the longer name wins.
 */
private val FLOOR_HEADING = Regex("""^(top secret|secret|garden|green|black|red)\b""", RegexOption.IGNORE_CASE)

/** Longest an act line may be before it reads as prose rather than a name. */
private const val MAX_ACT_WORDS = 6

/**
 * The night's own text, one paragraph per `<p>`, or `null` for a block of names only (#5104). A line counts when it is
 * longer than [MAX_ACT_WORDS] words, names no floor and opens with no running-order slot. The `.info-text` is read too,
 * because a night without a line-up keeps its words there (events 18996 and 18998). Its house notes repeat on every row
 * and stay out ([HOUSE_NOTE]).
 */
private fun proseOf(text: Element): String? =
    text
        .select("p")
        .filter { it.closest(".info-text") == null || !HOUSE_NOTE.containsMatchIn(it.text()) }
        .map { paragraph -> paragraph.textLines().filter(::isProse).joinToString("\n") }
        .filter { it.isNotBlank() }
        .joinToString("\n\n")
        .ifBlank { null }

/**
 * A paragraph of the `.info-text` that every Klubnacht or `OUR HOUSE IS YOUR HOUSE` row repeats: the opening hours, the
 * tickets, the payment and safe-space policy, the Hot Tip and the winter series' blurb.
 */
private val HOUSE_NOTE =
    Regex(
        """^\s*(?:Renate Klubnacht opens from|Tickets are available|Please note we are fully cashless|Renate should be a safe space""" +
            """|In case you feel|Hot Tip:|Free till \d|Our House is Your House for the winter|Much like summer in the garten""" +
            """|(?:Mon|Tues|Wednes|Thurs|Fri|Satur|Sun)day \d{1,2}:\d{2})""",
        RegexOption.IGNORE_CASE
    )

private fun isProse(line: String): Boolean =
    line.split(WHITESPACE).size > MAX_ACT_WORDS && FLOOR_HEADING.find(line) == null && !RUNNING_ORDER_SLOT.containsMatchIn(line)

/** The info block's `Renate Klubnacht opens from 22:00`; `We open from` is the Hot Tip and stays out. */
private val OPENS_FROM = Regex("""\bopens\s+from\s+(\d{1,2}):(\d{2})\b""", RegexOption.IGNORE_CASE)

/** One half of `Friday 18:00 – 22:00 / Saturday 16:00 – 22:00`: the weekday and its opening time. */
private val WEEKDAY_HOURS =
    Regex("""\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\s+(\d{1,2}):(\d{2})\s*[-–—]""", RegexOption.IGNORE_CASE)

/** A running-order line opens with its slot's time: `16:00 - 19:00: Open Decks`, `19:00 DJ Sets`. */
private val RUNNING_ORDER_SLOT = Regex("""^(\d{1,2}):(\d{2})\b""")

/**
 * The start time of a row whose floor headings print none, from the most specific statement
 * to the least:
 * 1. the `.info-text`'s `Renate Klubnacht opens from 22:00`. Only `opens from` counts: the
 * `Hot Tip: We open from 18:00 Fridays` beside it is the early Green floor, not the Klubnacht;
 * 2. its `Friday 18:00 – 22:00 / Saturday 16:00 – 22:00` hours, the half for the night's weekday;
 * 3. the earliest slot of a running order (`16:00 - 19:00: Open Decks w/ …`).
 */
private fun fallbackStartTimeOf(
    row: Element,
    eventDate: LocalDate,
    lines: List<String>
): LocalTime? {
    val info = row.select(".info-text").text()
    return OPENS_FROM.find(info)?.let(::timeOf)
        ?: WEEKDAY_HOURS
            .findAll(info)
            .firstOrNull { DayOfWeek.valueOf(it.groupValues[1].uppercase()) == eventDate.dayOfWeek }
            ?.let { timeOf(it, firstGroup = 2) }
        ?: lines.mapNotNull { RUNNING_ORDER_SLOT.find(it)?.let(::timeOf) }.minByOrNull(::nightOrder)
}

private const val HEADING_DAY = """(?:mon|tue|wed|thu|fri|sat|sun)\p{L}*\.?\s+(\d{1,2})\.(\d{1,2})\.?"""

/**
 * The one or two days over a part of the running order: `FRI 01.01`, `SAT 02.01 – SUN 03.01 END`. Groups 1 and 2 are the
 * first of two days, 3 and 4 the last day, 5 the `END`.
 */
private val DAY_HEADING = Regex("""^(?:$HEADING_DAY\s*[-–—]\s*)?$HEADING_DAY(\s+END)?$""", RegexOption.IGNORE_CASE)

/** The paragraphs before the second day heading, because a later day's `12:00` slot is not the party's start. */
private fun openingDayOf(text: Element): List<Element> {
    val blocks = text.select("h2, p")
    val secondDay = blocks.filter { DAY_HEADING.matches(it.text().trim()) }.getOrNull(1)
    return blocks.takeWhile { it !== secondDay }.filter { it.normalName() == "p" }
}

/** The day that the last day heading of the running order closes with `END`, or `null` when it does not. */
private fun lastDayOf(
    text: Element,
    eventDate: LocalDate
): LocalDate? {
    val heading = text.select("h2, p").mapNotNull { DAY_HEADING.find(it.text().trim()) }.lastOrNull() ?: return null
    val (_, _, day, month, end) = heading.destructured
    if (end.isEmpty()) return null
    return runCatching { MonthDay.of(month.toInt(), day.toInt()) }.getOrNull()?.let { lastDayOfParty(eventDate, it) }
}

/** The `HH`/`MM` pair starting at [firstGroup] as a time, or `null` for an impossible one such as `25:00`. */
private fun timeOf(
    match: MatchResult,
    firstGroup: Int = 1
): LocalTime? = runCatching { LocalTime.of(match.groupValues[firstGroup].toInt(), match.groupValues[firstGroup + 1].toInt()) }.getOrNull()

/** Sort key for a night's times: one before noon is past midnight, so `01:00` sorts after `22:00`. */
private fun nightOrder(time: LocalTime): Int = if (time < LocalTime.NOON) time.toSecondOfDay() + SECONDS_PER_DAY else time.toSecondOfDay()

private val RENATE_NAMES = setOf("Renate", "Salon zur wilden Renate")

/**
 * The crews a `Renate Klubnacht w/ HOUSE OF HIGHLIFE & ELSE X SOUL EXPRESS` title names, one per floor (#5080). A DJ who
 * `invites…` a floor is named too; `withTitleCrews` drops one the line-up bills.
 */
private fun klubnachtCrews(title: String): List<String> {
    val hosts = KLUBNACHT_HOSTS.find(title)?.groupValues?.get(1) ?: return emptyList()
    return hosts.split(KLUBNACHT_SEPARATOR).flatMap { crewNames(it) { name -> name.equals("Renate", ignoreCase = true) } }
}

/**
 * The acts of a night whose block bills nobody, read from its `<night> w/ <acts>` title by the shared [withFrameActs]:
 * `OUR HOUSE IS YOUR HOUSE w/ JOHN LOVELESS & FRIENDS` bills `JOHN LOVELESS`, and the import de-shouts it. A co-host's ` x `
 * splits two acts (`xcuse:u x CRUSH`), and a dash after the acts opens the night's own words (`Renate Garten w/ Dub & Dal –
 * Build a beat workshop`). Nobody comes from a `Renate Klubnacht w/ …` title, which names the crews hosting its floors
 * (#5080), from a name that ends in `Night`, which is a series (`QUEER VINYL NIGHT`), or from the house's `Residents`.
 */
internal fun titleLineup(title: String): List<ScrapedArtist> {
    if (KLUBNACHT.containsMatchIn(title)) return emptyList()
    return withFrameActs(title.replace(DASHED_TAIL, ""))
        .orEmpty()
        .flatMap { act -> act.name.split(CO_HOST).map { act.copy(name = stripFriendsTail(it.trim()), role = ArtistRole.DJ) } }
        .filterNot { it.name.isBlank() || isNonArtistName(it.name) || SERIES_NIGHT.containsMatchIn(it.name) || RESIDENTS.matches(it.name) }
        .distinctBy { it.name.lowercase() }
}

private val KLUBNACHT = Regex("""^Renate\s+Klubnacht\b""", RegexOption.IGNORE_CASE)

/** A spaced dash after the `w/` and everything behind it. */
private val DASHED_TAIL = Regex("""(?<=\bw/\s.{1,80}?)\s+[-–—]\s+.*$""", RegexOption.IGNORE_CASE)

private val CO_HOST = Regex("""\s+[x×]\s+""", RegexOption.IGNORE_CASE)

private val SERIES_NIGHT = Regex("""\b(?:night|nacht)$""", RegexOption.IGNORE_CASE)

private val RESIDENTS = Regex("""(?:renate\s+)?residents?""", RegexOption.IGNORE_CASE)

private val KLUBNACHT_HOSTS = Regex("""^Renate\s+Klubnacht\s+w/\s+(.+)$""", RegexOption.IGNORE_CASE)

private val KLUBNACHT_SEPARATOR = Regex("""\s+[x×&]\s+|,\s*""", RegexOption.IGNORE_CASE)
