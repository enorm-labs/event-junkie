package de.norm.events.scraper.studioiiii

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.endOn
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseEnglishWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.MonthDay

/**
 * Pure parser for the Studio IIII homepage, a Tilda page whose programme is a stack of cover
 * blocks (`t001`). Each block holds a year-less `FRI 23 OCTOBER 9PM` line, a title of one or two
 * lines and a line-up text. The year comes from the English weekday, or the nearest date without one.
 *
 * Line-up lines are split into DJs, without a leading `LINE UP:` or `LINEUP -` label or the prose before `… AND DJS`. A line
 * with "by" credits an installation or a curator, a ticket line is a notice, a `PRESENTS „…“` line names the programme, and a sentence introduces
 * the night: all become the description.
 * A credit line still bills the names after `DJ SETS BY`, `LIVE SETS BY`, `LIVE PERFORMANCES BY`, `DJ PERFORMANCES WITH`
 * or `MUSIC BY`, up to the end of that sentence, and the names between `JOINED BY` and `ON THE DECKS`. A line that opens
 * with `AND` or `&` goes on with the line before it. A title line `INVITES <act>` bills that act first, and once, however the credits space it. A night with
 * only credits is an exhibition. A note the page's editor forgot in the line-up bills nobody, and neither does a sentence pasted
 * onto a capitals name. An `INVITE ONLY` night is private and is skipped (docs/EVENT_SCOPE.md).
 *
 * Accepted limitation: `and` always splits a set list, so an act named with one (`Sun and Moon`)
 * bills as two unless it is a known single act. The venue joins its acts with `AND` in prose.
 *
 * Accepted limitation: `UNS KOLLEKTIV PRESENTS ATZIG & F*TZIG SELIMA ANYCADDY CHANELLA` (event 22310) names a party series and bills nobody up to
 * the next comma or line. Nothing separates the series from the acts after it, so those acts are not billed.
 */
class StudioIiiiOverviewPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val covers = document.select("div.t001__wrapper:has(.t001__uptitle)")
        return covers.parseListing(logger, "a Studio IIII cover block") { parseCover(it, sourceUrl) }
    }

    private fun parseCover(
        cover: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val heading =
            cover
                .selectFirst(".t001__uptitle")
                ?.text()
                .orEmpty()
                .trim()
        val match = HEADING.matchEntire(heading)
        val date = match?.let { parseDate(it) }
        val titleLines =
            cover
                .selectFirst(".t001__title")
                ?.lines()
                .orEmpty()
                .map { it.replace(TRAILING_SEPARATOR, "") }
        val title = titleLines.joinToString(TITLE_SEPARATOR).blankToNull()
        if (date == null || title == null) {
            logger.warn { "Studio IIII cover '$heading' has no readable date or title, skipping" }
            return null
        }
        if (INVITE_ONLY.containsMatchIn(title)) {
            logger.info { "Studio IIII cover '$title' is invite-only, skipping" }
            return null
        }
        val (start, end) = parseTimes(match.groupValues[TIME_GROUP])
        val text =
            cover
                .selectFirst(".t001__descr")
                ?.lines()
                .orEmpty()
                .filterNot { SAVE_THE_DATE.matches(it) }
                .map(::withoutPastedSentence)
                .let(::joinContinuations)
        val introduction = introductionLines(text.filterNot(::isEditorNote))
        val (notes, lineup) =
            text.partition { CREDIT.containsMatchIn(it) || NOTICE.containsMatchIn(it) || PROGRAMME.containsMatchIn(it) || it in introduction }
        val invited = lineupActs(titleLines.mapNotNull { INVITES.matchEntire(it.trim())?.groupValues?.get(1) })
        val djs = withInvited(invited, lineupActs(lineup.map(::afterProse)) + notes.flatMap(::setActs))
        val cuedType = cuedType(title, notes, djs)
        return ScrapedEvent(
            title = title,
            description = notes.joinToString("\n").blankToNull(),
            eventType = cuedType ?: EventType.PARTY.name,
            typeIsFallback = cuedType == null,
            eventDate = date,
            startTime = start,
            endDate = end?.let { endOn(date, start, it) },
            endTime = end,
            imageUrl = cover.closest(".t-cover")?.attrAt(".t-cover__carrier", "data-content-cover-bg"),
            sourceUrl = sourceUrl,
            sourceId = EventSource.STUDIO_IIII.dateTitleId(date, titleLines.first()),
            artists = djs
        )
    }

    private fun parseDate(match: MatchResult): LocalDate? {
        val (weekday, day, monthName) = match.destructured
        val month = Month.entries.firstOrNull { it.name.startsWith(monthName.uppercase()) } ?: return null
        return try {
            inferYearForWeekday(MonthDay.of(month, day.toInt()), parseEnglishWeekdayAbbreviation(weekday.take(WEEKDAY_LENGTH)), clock)
        } catch (_: DateTimeException) {
            null
        }
    }

    /** `9PM`, `12AM`, `8-10PM`: a start without a meridiem takes the end's, or the other one where it would start after the end. */
    private fun parseTimes(text: String): Pair<LocalTime?, LocalTime?> {
        val groups = TIME.find(text)?.groupValues ?: return null to null
        val (startHour, startMinute, startMeridiem) = groups.subList(START_GROUP, START_GROUP + CLOCK_GROUPS)
        val (endHour, endMinute, endMeridiem) = groups.subList(END_GROUP, END_GROUP + CLOCK_GROUPS)
        val end = endHour.blankToNull()?.let { parseClock("$it:${endMinute.ifEmpty { "00" }}", endMeridiem) }
        val inherited =
            when {
                startMeridiem.isNotEmpty() || endMeridiem.isEmpty() -> startMeridiem
                startHour.toInt() <= endHour.toInt() -> endMeridiem
                endMeridiem.equals("AM", ignoreCase = true) -> "PM"
                else -> "AM"
            }
        return parseClock("$startHour:${startMinute.ifEmpty { "00" }}", inherited.ifEmpty { null }) to end
    }

    /**
     * The acts of the line-up lines, which may break a comma list across lines. A `(CLUBROOM)` tail is the act's room,
     * a `CLUBROOM:` label is the room of the acts after it, `(LIVE)` is a live set and `(PERFORMANCE)` is the act's format.
     * Another label of up to three words names a segment of the night and bills nobody: `JINGLE DANCE: SEBI` bills Sebi (event 15730),
     * and `POP UP: 7-10PM` gives the segment's hours.
     */
    private fun lineupActs(
        lines: List<String>,
        role: ArtistRole = ArtistRole.DJ
    ): List<ScrapedArtist> =
        roomSections(
            lines
                .map {
                    unwrapLine(
                        it
                            .trim()
                            .replace(LINE_UP_LABEL, "")
                            .replace(SEGMENT_LABEL, "")
                            .trimEnd(',', '/')
                    )
                }.filterNot { it.isBlank() || HOURS.matches(it) || isEditorNote(it) }
                .joinToString(" / ")
        ).flatMap { (labelRoom, text) ->
            text
                .split(ACT_SEPARATOR)
                .filterNot { PRESENTED_SERIES.containsMatchIn(it) }
                .map {
                    it
                        .replace(MORE_TBA, "")
                        .replace(SPECIAL_ACT, "")
                        .replace(SERIAL_CONJUNCTION, "")
                        .trim()
                }.flatMap(::splitSegmentOnConjunctions)
                .mapNotNull { part -> lineupAct(part, role, labelRoom) }
        }.distinctBy { it.name }

    /**
     * The acts a credit line names after `DJ SETS BY`, `LIVE PERFORMANCES BY`, `DJ PERFORMANCES WITH` or `MUSIC BY`:
     * `… AND DJ SETS BY DOUNIA AND MATHIS AND DJ SALIVA.` (event 11928). The list ends at the sentence's stop, and a
     * later credit in it, `…, AN INSTALLATION BY X`, is cut off with its separator. `JOINED BY` bills
     * only up to `ON THE DECKS` (event 11930), and nobody without it.
     */
    private fun setActs(line: String): List<ScrapedArtist> =
        SET_CREDIT.findAll(line).toList().flatMap { credit ->
            val tail = line.substring(credit.range.last + 1)
            val sentence = tail.substring(0, SENTENCE_END.find(tail)?.range?.first ?: tail.length)
            val role = if (credit.groupValues[1].equals("LIVE", ignoreCase = true)) ArtistRole.LIVE else ArtistRole.DJ
            listedNames(sentence, joined = credit.groups[JOINED_GROUP] != null)?.let { lineupActs(listOf(it), role) }.orEmpty()
        }

    private fun listedNames(
        sentence: String,
        joined: Boolean
    ): String? =
        if (joined) {
            ON_THE_DECKS.find(sentence)?.let { sentence.substring(0, it.range.first) }
        } else {
            CREDIT.find(sentence)?.let { nested ->
                val cut = SET_SEPARATOR.findAll(sentence.substring(0, nested.range.first)).lastOrNull()
                sentence.substring(0, cut?.range?.first ?: 0)
            } ?: sentence
        }

    /** A line in a bracket of its own, with a closing stop, bills what the bracket holds: `(A FEAT. B & C).` (event 11929). */
    private fun unwrapLine(line: String): String {
        val unstopped = line.removeSuffix(".").takeUnless { ABBREVIATION_END.containsMatchIn(line) } ?: line
        val wrapped = unstopped.startsWith('(') && unstopped.endsWith(')') && unstopped.indexOf(')') == unstopped.lastIndex
        return if (wrapped) unwrapLine(unstopped.substring(1, unstopped.lastIndex).trim()) else unstopped
    }

    /** A note the page's editor left in the line-up, two sentences run together: `Clarify the DJ set lineupUse consistent …` (event 11928). */
    private fun isEditorNote(line: String): Boolean =
        JOINED_WORDS.containsMatchIn(line) && line.split(' ').count { LOWERCASE_WORD.matches(it) } >= MIN_NOTE_LOWERCASE_WORDS

    /** The type a cue names: credits alone for an installation, a title keyword, or a DJ line-up; `null` leaves the club's default. */
    private fun cuedType(
        title: String,
        notes: List<String>,
        djs: List<ScrapedArtist>
    ): String? =
        when {
            djs.isEmpty() && notes.any { EXHIBITION.containsMatchIn(it) } -> EventType.EXHIBITION.name
            else -> inferUnmarkedTitleType(title).takeUnless { it == EventType.OTHER.name } ?: EventType.PARTY.name.takeIf { djs.isNotEmpty() }
        }

    /** The `<br>` lines of a Tilda field, whose text sits in one wrapping `<div>` or directly in the field. */
    private fun Element.lines(): List<String> = (children().singleOrNull()?.takeIf { it.tagName() == "div" } ?: this).textLines()

    private companion object {
        /** `FRI 16 OCTOBER 12AM`, `sat 17 OCTOBER 8-10PM`, `31 OCT 10PM`. */
        val HEADING = Regex("""^(?:(\p{L}{3,})\.?\s+)?(\d{1,2})\.?\s+(\p{L}{3,})\.?(?:\s+(.*))?$""", RegexOption.IGNORE_CASE)
        const val TIME_GROUP = 4
        const val WEEKDAY_LENGTH = 3
        const val START_GROUP = 1
        const val END_GROUP = 4
        const val CLOCK_GROUPS = 3
        val TIME = Regex("""(\d{1,2})(?:[:.](\d{2}))?\s*([AP]M)?(?:\s*[-–]\s*(\d{1,2})(?:[:.](\d{2}))?\s*([AP]M))?""", RegexOption.IGNORE_CASE)
        val TRAILING_SEPARATOR = Regex("""\s*[-–—:]+\s*$""")
        const val TITLE_SEPARATOR = " – "
        val CREDIT = Regex("""\bby\b""", RegexOption.IGNORE_CASE)

        /** The credits that name acts; group 1 tells a live set from a DJ set, and group 2 is a `JOINED BY` that needs [ON_THE_DECKS]. */
        val SET_CREDIT = Regex("""\b(?:(DJ|LIVE)[\s-]+(?:SETS?\s+BY|PERFORMANCES?\s+(?:BY|WITH))|MUSIC\s+BY|(JOINED)\s+BY)\s+""", RegexOption.IGNORE_CASE)
        const val JOINED_GROUP = 2
        val ON_THE_DECKS = Regex("""\s+ON\s+THE\s+DECKS\b""", RegexOption.IGNORE_CASE)
        val INVITES = Regex("""INVITES\s+(.+)""", RegexOption.IGNORE_CASE)

        /**
         * The stop that ends a sentence: after a word of two letters, or a letter and a `$`, that is not `FEAT.`, `JR.` and the like, before a space or the
         * next credit, `G LA SOSITA.DJ SETS BY` (Wasted Summer); or a colon or `//`.
         */
        val SENTENCE_END =
            Regex(
                """(?<=\p{L}[\p{L}$])(?<!\b(?:feat|ft|vs|jr|sr|dr|st|mr|mrs|ms|bros|inc|co))\.(?=\s|$|(?:DJ|LIVE|MUSIC)\s)|[:;]|\s//\s""",
                RegexOption.IGNORE_CASE
            )
        val SET_SEPARATOR = Regex("""\s*,\s*|\s+(?:&|and)\s+""", RegexOption.IGNORE_CASE)
        val NOTICE = Regex("""^(?:tickets?|free|entry|doors?|sold\s+out|cancell?ed)\b""", RegexOption.IGNORE_CASE)
        val SAVE_THE_DATE = Regex("""save\s+the\s+date\.?""", RegexOption.IGNORE_CASE)
        val EXHIBITION = Regex("""\b(?:installations?|exhibition)\b""", RegexOption.IGNORE_CASE)
        val ACT_SEPARATOR = Regex("""\s+/\s+|\s*,\s*|\s+(?:feat\.|ft\.|featuring)\s+""", RegexOption.IGNORE_CASE)

        /** A stop that ends an initial, a dotted name or an abbreviation, `J.`, `A.A.`, `Jr.`, and stays. */
        val ABBREVIATION_END = Regex("""(?:^|[\s.(])(?:\p{L}|jr|sr|dr|st|mr|mrs|ms|bros|feat|ft|vs|inc|co)\.$|\.\S+\.$""", RegexOption.IGNORE_CASE)

        /** Two words with no space between them, `lineupUse`; one lowercase letter before the capital keeps `McCarthy` and `DeWalt` out. */
        val JOINED_WORDS = Regex("""\p{Ll}{2}\p{Lu}\p{Ll}""")
        val LOWERCASE_WORD = Regex("""\p{Ll}{2,}""")
        const val MIN_NOTE_LOWERCASE_WORDS = 2

        /** `KEV KOKO + SPECIAL LIVE ACT` (event 18604): an unnamed guest, who is no act. */
        val SPECIAL_ACT = Regex("""\s*(?:\+|&|and)\s*special\s+(?:live\s+)?(?:act|guests?)\s*$""", RegexOption.IGNORE_CASE)

        /** A private night the title announces: `SPECIAL INVITE ONLY` (event 18602). */
        val INVITE_ONLY = Regex("""\b(?:invite|invitation)[\s-]+only\b|\bprivate\s+party\b""", RegexOption.IGNORE_CASE)

        val MORE_TBA = Regex("""\s*(?:&|\+|and)\s*more(?:\s+tba)?\.*$""", RegexOption.IGNORE_CASE)
        val SERIAL_CONJUNCTION = Regex("""^\s*(?:and|&)\s+""", RegexOption.IGNORE_CASE)
        val LINE_UP_LABEL = Regex("""^$LINE_UP_WORD\s*(?::|[-–](?=\s|$))\s*""", RegexOption.IGNORE_CASE)

        /** A leading `JINGLE DANCE:` of up to three words; a `CLUBROOM:` label is left to [roomSections]. */
        val SEGMENT_LABEL = Regex("""^(?!\p{L}*room\s*:)\p{L}+(?:\s+\p{L}+){0,2}\s*:\s*""", RegexOption.IGNORE_CASE)

        /** A segment's hours after its label, `7-10PM`, `10PM - LATE`. */
        val HOURS = Regex("""\d{1,2}(?:[:.]\d{2})?\s*(?:[AP]M)?\s*[-–]\s*(?:\d{1,2}(?:[:.]\d{2})?\s*(?:[AP]M)?|LATE)""", RegexOption.IGNORE_CASE)

        /** A presenter's line with a quoted title, `GMBH PRESENTS „HARD COPY“ FILM SCREENING` (event 16286): the programme, not an act. */
        val PROGRAMME = Regex("""\bPRESENTS\b.*(?:„[^“”]+[“”]|"[^"]+")""", RegexOption.IGNORE_CASE)

        /** `<crew> PRESENTS <night>` inside a line-up: a party series, not an act. */
        val PRESENTED_SERIES = Regex("""\S\s+PRESENTS\s+\S""", RegexOption.IGNORE_CASE)
    }
}

/**
 * The invited acts, then [others], each act once, however its spaces fall: the venue spells an invited act again in its
 * credits, `INVITES LE TIZI`, then `LETIZI B2B OLIVER BARDUHN` (event 17069). A credit that plays the invited act `b2b`
 * takes the title's spelling and bills the act in its slot.
 */
private fun withInvited(
    invited: List<ScrapedArtist>,
    others: List<ScrapedArtist>
): List<ScrapedArtist> {
    val spelling = invited.associate { foldedName(it.name) to it.name }
    val credited =
        others.map { act ->
            act.name
                .split(BACK_TO_BACK)
                .filter { foldedName(it) in spelling }
                .fold(act) { renamed, part -> renamed.copy(name = renamed.name.replace(part, spelling.getValue(foldedName(part)))) }
        }
    val playingBackToBack =
        credited
            .map { it.name.split(BACK_TO_BACK) }
            .filter { it.size > 1 }
            .flatten()
            .map(::foldedName)
            .toSet()
    return (invited.filterNot { foldedName(it.name) in playingBackToBack } + credited).distinctBy { foldedName(it.name) }
}

private fun foldedName(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

private val BACK_TO_BACK = Regex("""\s+b2b\s+""", RegexOption.IGNORE_CASE)
