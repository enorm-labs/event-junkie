package de.norm.events.scraper.silentgreen

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.EventType
import de.norm.events.scraper.GERMAN_DECIMAL
import de.norm.events.scraper.HH_MM_LENGTH
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.PADDED_GERMAN_DATE
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.endOn
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.isBoxOfficeLabel
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.ogImageUrl
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for a silent green detail page (`/programm/detail/<slug>`), which describes a
 * run, not one night: the calendar links every open day of an exhibition to the same page,
 * whose date block states the span (`"Fr. 17.07.2026 – So. 23.08.2026"`). Read for the three
 * fields the calendar row omits (doors time, poster, full blurb), never for the date, which
 * [SilentGreenMonthPageScraper] takes per day. The poster comes from `og:image`: the header
 * carousel serves a responsive `<picture>` with ten relative sources per slide, the meta tag
 * one absolute URL.
 *
 * A multi-day festival leaves the time cell empty and prints its daily hours as bold lines at the
 * end of the blurb, in three shapes: `8. Oktober: 19–22 Uhr` and `10.+11. Oktober: 11–24 Uhr`;
 * `Sa, 5.12.: 12:00–20:00`; and a `27. November` heading over `Einlass: 14:30 Uhr / Beginn: 15 Uhr`,
 * which gives a start and a doors time but no end (#4819). [dailyHours] reads them as a per-day
 * fallback. A programme highlight in the same blurb (`10. Oktober / 11 bis 18 Uhr`) has no colon
 * after the month, so it does not match: it is one screening, not the opening.
 * The same bold block may name the price (`Tickets: 10€ vor Ort`), which [ticketPrice] reads. A festival's bold
 * `Line-up:` label opens a paragraph of one act per line, which [lineupBlock] reads. A house festival prints a timetable,
 * one slot per paragraph under a day heading, and [silentGreenTimetable] reads its concerts and DJ sets (#6059).
 *
 * The blurb keeps its bold and italic (#6023): the venue bolds each act over its bio and sets a work in italic (`_LOST IN FINITY_`).
 * A blank line parts the paragraphs, as the page sets them (#6052). The blurb's readers take [stripMarkupOrNull] of it and read it
 * line by line, so a blank line changes nothing they find.
 *
 * @see SilentGreenWebsiteImporter for the HTTP fetch orchestrator.
 */
class SilentGreenDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses the run-level fields, or `null` when the page carries none (a redirect or error page
     * served with a 200).
     */
    fun scrape(document: Document): SilentGreenEventDetails? {
        val runStart = parseBlockDate(document, ".event-detail-date-begin")
        val details =
            ticketPrice(document).copy(
                doorsTime = parseLeadingTime(document, ".event-detail-time-entry"),
                startTime = parseLeadingTime(document, ".event-detail-time-begin"),
                endTime = parseLeadingTime(document, ".event-detail-time-end"),
                runStart = runStart,
                runEnd = parseBlockDate(document, ".event-detail-date-end"),
                dailyHours = runStart?.let { dailyHours(document, it) }.orEmpty(),
                description = description(document),
                performerText = proseParagraphs(document).mapNotNull { it.descriptionText() }.joinToString("\n\n").takeIf { it.isNotBlank() },
                imageUrl = document.ogImageUrl(),
                lineup = lineupBlock(document),
                bioNames = bioNames(document),
                timetable = silentGreenTimetable(document.select(BODY_TEXT_SELECTOR).map { it.text() }, runStart)
            )

        if (details == SilentGreenEventDetails()) {
            logger.warn { "silent green detail page carries no times, description or image" }
            return null
        }
        return details
    }

    /**
     * The price on the blurb's bold `Tickets:` line (#3581). One amount is the door price when the
     * line says `vor Ort` or names the box office, else the presale price. Several figures stay
     * verbatim as the note, since nothing tells a concession from a second tier; `10/8,50€` signs
     * only the last one, so figures are counted, not amounts.
     */
    private fun ticketPrice(document: Document): SilentGreenEventDetails {
        val line =
            document
                .select("$BODY_SELECTOR strong")
                .firstNotNullOfOrNull { TICKETS_LINE.find(it.text().trim())?.groupValues?.get(1) }
                ?: return SilentGreenEventDetails()
        val amounts = euroAmounts(line)
        return when {
            amounts.isEmpty() -> SilentGreenEventDetails()
            GERMAN_DECIMAL.findAll(line).count() > 1 -> SilentGreenEventDetails(priceNote = line)
            AT_THE_DOOR.containsMatchIn(line) || isBoxOfficeLabel(line) -> SilentGreenEventDetails(priceBoxOffice = amounts.single())
            else -> SilentGreenEventDetails(pricePresale = amounts.single())
        }
    }

    /** The acts of the paragraph a bold `Line-up:` opens, one per `<br>` line; the description folds them into one line. */
    private fun lineupBlock(document: Document): List<String> {
        val paragraph =
            document.select(BODY_TEXT_SELECTOR).firstOrNull {
                LINEUP_LABEL.matches(
                    it
                        .selectFirst("strong")
                        ?.text()
                        ?.trim()
                        .orEmpty()
                )
            }
                ?: return emptyList()
        val lines = paragraph.clone()
        lines.selectFirst("strong")?.remove()
        lines.select("br").forEach { it.after("\n") }
        return lines
            .wholeText()
            .lines()
            .map { it.replace(WHITESPACE_RUN, " ").trim() }
            .filter { it.isNotEmpty() && !isNonArtistName(it) }
            .distinct()
    }

    /**
     * The performers a blurb introduces after its `<hr>`, each a bold name on its own line over a bio that opens with the
     * same first word: `<strong>Andriy K.</strong><br>Andriy Kostyukov …`. A bold venue or `Einlass:` line is followed
     * by another bold line, not by a bio, so it stays out.
     */
    private fun bioNames(document: Document): List<String> {
        val body = document.selectFirst(BODY_SELECTOR) ?: return emptyList()
        val elements = body.allElements
        val rule = elements.indexOfFirst { it.tagName() == "hr" }.takeIf { it >= 0 } ?: return emptyList()
        return elements
            .drop(rule + 1)
            .filter { it.tagName() == "strong" && it.parents().none { parent -> parent.tagName() == "a" } }
            .mapNotNull { strong -> strong.text().trim().takeIf { opensBio(strong, it) } }
            .filterNot(::isNonArtistName)
            .distinct()
    }

    /** Whether [strong] is a line of its own whose next line opens with [name]'s first word. */
    private fun opensBio(
        strong: Element,
        name: String
    ): Boolean {
        if (name.length !in BIO_NAME_LENGTH || ':' in name) return false
        val lineBreak = nextNonBlank(strong) as? Element ?: return false
        if (lineBreak.tagName() != "br") return false
        val bioStart =
            when (val next = nextNonBlank(lineBreak)) {
                is TextNode -> next.text()
                is Element -> next.takeIf { it.tagName() == "a" }?.text()
                else -> null
            } ?: return false
        val firstWord = name.substringBefore(' ')
        return bioStart.trim().startsWith(firstWord, ignoreCase = true)
    }

    private fun nextNonBlank(node: Node): Node? =
        generateSequence(node.nextSibling()) { it.nextSibling() }.firstOrNull { it !is TextNode || it.text().isNotBlank() }

    /**
     * The `HH:mm` that opens a time cell, ignoring the appended label (`"19:00 Einlass"`, `"19:45
     * Beginn"`, the `"14:00 -"` of a span).
     */
    private fun parseLeadingTime(
        document: Document,
        cssQuery: String
    ): LocalTime? = parseTime(document.textAt(cssQuery)?.take(HH_MM_LENGTH))

    /**
     * The `DD.MM.YYYY` in one half of the date block (`"Fr. 17.07.2026 -"`, `"So. 23.08.2026"`);
     * weekday and trailing dash are typography.
     */
    private fun parseBlockDate(
        document: Document,
        cssQuery: String
    ): LocalDate? =
        BLOCK_DATE.find(document.textAt(cssQuery).orEmpty())?.value?.let {
            dateOrNull { LocalDate.parse(it, PADDED_GERMAN_DATE) }
        }

    /**
     * The opening hours per day from the blurb's `<days> <Monat>: HH[:mm]–HH[:mm] Uhr` lines, with
     * the [numericDailyHours] and [admissionDailyHours] shapes below them. The year is the date
     * block's, plus one for a month before the block's first month. `24` is midnight, so the end
     * falls on the next day.
     */
    private fun dailyHours(
        document: Document,
        runStart: LocalDate
    ): Map<LocalDate, SilentGreenOpeningHours> {
        val text = document.select(BODY_SELECTOR).text()
        val named =
            DAILY_HOURS
                .findAll(text)
                .toList()
                .flatMap { match ->
                    val (days, monthName) = match.destructured
                    val month = parseGermanMonthAbbreviation(monthName.take(MONTH_ABBREVIATION_LENGTH))
                    val clocks = match.groupValues.drop(FIRST_CLOCK_GROUP)
                    val start = clock(clocks[0], clocks[1])
                    val end = clock(clocks[2], clocks[3])
                    if (month == null || start == null || end == null) return@flatMap emptyList()
                    dayNumbers(days).mapNotNull { day -> runDay(runStart, month.value, day)?.let { it to SilentGreenOpeningHours(start, end) } }
                }.toMap()
        return numericDailyHours(text, runStart) + admissionDailyHours(text, runStart) + named
    }

    /** Expands `10.+11.` to both days and `10.–12.` to the range. */
    private fun dayNumbers(days: String): List<Int> {
        var previous: Int? = null
        return DAY_TOKEN.findAll(days).toList().flatMap { token ->
            val (separator, number) = token.destructured
            val day = number.toInt()
            val from = previous?.takeIf { separator.isNotBlank() && separator != "+" }?.plus(1) ?: day
            previous = day
            (from..day).toList()
        }
    }

    /**
     * Joins the prose paragraphs into the description with a blank line between them, dropping the `"… präsentiert"` credit line
     * most bodies open with, since it is already the promoters. The English page words it
     * `"… presents"`.
     */
    fun description(document: Document): String? =
        proseParagraphs(document)
            .mapNotNull { paragraph -> paragraph.descriptionText(keepMarkup = true)?.replace(LINE_BREAKS, " ") }
            .joinToString("\n\n")
            .takeIf { it.isNotBlank() }

    private companion object {
        /** The body's paragraphs, less blank ones and the credit line. */
        fun proseParagraphs(document: Document): List<Element> =
            document
                .select(BODY_TEXT_SELECTOR)
                .filter { paragraph ->
                    paragraph.text().trim().let { it.isNotBlank() && silentGreenPresenters(it).isEmpty() && !ENGLISH_CREDIT_LINE.matches(it) }
                }

        val LINEUP_LABEL = Regex("""$LINE_UP_WORD:?""", RegexOption.IGNORE_CASE)
        val WHITESPACE_RUN = Regex("""\s+""")
        val LINE_BREAKS = Regex("""\s*\n\s*""")
        val BIO_NAME_LENGTH = 2..60

        /** The detail article's prose, scoped so the page's navigation and footer stay out. */
        const val BODY_SELECTOR = ".news-detail .ce-bodytext"
        const val BODY_TEXT_SELECTOR = "$BODY_SELECTOR p"

        /** `8. Oktober: 19–22 Uhr`, `10.+11. Oktober: 11–24 Uhr`; the colon after the month is required. */
        val DAILY_HOURS =
            Regex(
                """(?<![\d.+–-])(\d{1,2}\.(?:\s*[+–-]\s*\d{1,2}\.)*)\s*(\p{L}+)\s*:\s*""" +
                    """(\d{1,2})(?::(\d{2}))?\s*[–-]\s*(\d{1,2})(?::(\d{2}))?\s*Uhr""",
                RegexOption.IGNORE_CASE
            )

        /** One day of a day list, with the `+` or dash in front of it. */
        val DAY_TOKEN = Regex("""([+–-]?)\s*(\d{1,2})\.""")

        /** The English page's credit line, `"silent green presents"`. */
        val ENGLISH_CREDIT_LINE = Regex("""^.{2,80}?\s+presents?$""", RegexOption.IGNORE_CASE)

        /** A `Tickets:` line, capturing what follows the label. */
        val TICKETS_LINE = Regex("""^Tickets?\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

        /** `vor Ort`, the venue's word for a price paid at the door. */
        val AT_THE_DOOR = Regex("""(?<!\p{L})vor\s+ort(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** The date inside a date-block cell. */
        val BLOCK_DATE = Regex("""\d{2}\.\d{2}\.\d{4}""")
    }
}

/**
 * The `Sa, 5.12.: 12:00–20:00` lines: a weekday, the day and month as numbers, a colon, then the
 * range, with or without `Uhr`.
 */
private fun numericDailyHours(
    text: String,
    runStart: LocalDate
): Map<LocalDate, SilentGreenOpeningHours> =
    NUMERIC_DAILY_HOURS
        .findAll(text)
        .mapNotNull { match ->
            val (day, month) = match.destructured
            val clocks = match.groupValues.drop(FIRST_CLOCK_GROUP)
            val date = runDay(runStart, month.toInt(), day.toInt()) ?: return@mapNotNull null
            val start = clock(clocks[0], clocks[1]) ?: return@mapNotNull null
            val end = clock(clocks[2], clocks[3]) ?: return@mapNotNull null
            date to SilentGreenOpeningHours(start, end)
        }.toMap()

/**
 * The `27. November` heading over an `Einlass: 14:30 Uhr / Beginn: 15 Uhr` line: `Beginn` is the
 * day's start and `Einlass` its doors time. These lines name no end, so the day stores none.
 */
private fun admissionDailyHours(
    text: String,
    runStart: LocalDate
): Map<LocalDate, SilentGreenOpeningHours> =
    ADMISSION_DAILY_HOURS
        .findAll(text)
        .mapNotNull { match ->
            val (day, monthName) = match.destructured
            val clocks = match.groupValues.drop(FIRST_CLOCK_GROUP)
            val month = parseGermanMonthAbbreviation(monthName.take(MONTH_ABBREVIATION_LENGTH)) ?: return@mapNotNull null
            val date = runDay(runStart, month.value, day.toInt()) ?: return@mapNotNull null
            val start = clock(clocks[2], clocks[3]) ?: return@mapNotNull null
            date to SilentGreenOpeningHours(start, end = null, doors = clock(clocks[0], clocks[1]))
        }.toMap()

/** The [day] of [month] in the run's year, or the next year's for a month before the run's first. */
internal fun runDay(
    runStart: LocalDate,
    month: Int,
    day: Int
): LocalDate? {
    val year = if (month < runStart.monthValue) runStart.year + 1 else runStart.year
    return runCatching { LocalDate.of(year, month, day) }.getOrNull()
}

/** `HH[:mm]` as a clock, with `24` as midnight. */
private fun clock(
    hour: String,
    minute: String
): LocalTime? = runCatching { LocalTime.of(hour.toInt() % HOURS_PER_DAY, minute.ifEmpty { "0" }.toInt()) }.getOrNull()

private const val HOURS_PER_DAY = 24

/**
 * The group that holds the first hour in every daily-hours pattern, after the day and the month;
 * the minute, the second hour and its minute follow.
 */
private const val FIRST_CLOCK_GROUP = 3

/** `Oktober` → `okt`, the key [parseGermanMonthAbbreviation] reads. */
private const val MONTH_ABBREVIATION_LENGTH = 3

/** `Sa, 5.12.: 12:00–20:00`; the weekday in front and the colon after the date are required. */
private val NUMERIC_DAILY_HOURS =
    Regex(
        """(?<!\p{L})\p{L}{2,10}\.?,?\s*(\d{1,2})\.(\d{1,2})\.\s*:\s*""" +
            """(\d{1,2})(?::(\d{2}))?\s*[–-]\s*(\d{1,2})(?::(\d{2}))?(?!\d)"""
    )

/** `27. November Einlass: 14:30 Uhr / Beginn: 15 Uhr`, the heading and the line run together by [Document.text]. */
private val ADMISSION_DAILY_HOURS =
    Regex(
        """(?<![\d.+–-])(\d{1,2})\.\s*(\p{L}+)\s+Einlass\s*:\s*(\d{1,2})(?::(\d{2}))?\s*(?:Uhr)?\s*/\s*""" +
            """Beginn\s*:\s*(\d{1,2})(?::(\d{2}))?\s*Uhr""",
        RegexOption.IGNORE_CASE
    )

/**
 * The run-level fields shared by every day of one entry, applied by [applyTo]. Every field is a
 * fallback: the calendar row is the per-day truth.
 */
data class SilentGreenEventDetails(
    /** Time the doors open ("Einlass"), which the calendar never shows. */
    val doorsTime: LocalTime? = null,
    /** Time the show starts ("Beginn"), a fallback for a row whose time cell is empty. */
    val startTime: LocalTime? = null,
    /** Time the show ends, from the `"15:00 - 19:00"` time cell; a fallback for a row that prints no end. */
    val endTime: LocalTime? = null,
    /** First day of the page's date block; the run's opening for an exhibition (ADR-029). */
    val runStart: LocalDate? = null,
    /** Last day of the page's date block; absent on a one-day page. */
    val runEnd: LocalDate? = null,
    /** A festival's opening hours per day, from the blurb; a fallback below both time cells. */
    val dailyHours: Map<LocalDate, SilentGreenOpeningHours> = emptyMap(),
    /** The full blurb, minus its leading credit line. */
    val description: String? = null,
    /** The blurb as plain text with each `<br>` kept as a line break, which a `Mit:` list over several lines needs (#6211). */
    val performerText: String? = null,
    /** The event's poster, from the page's `og:image`. */
    val imageUrl: String? = null,
    /** The single amount on a `Tickets:` line without a door label. */
    val pricePresale: BigDecimal? = null,
    /** The single amount on a `Tickets:` line paid `vor Ort` or at the box office. */
    val priceBoxOffice: BigDecimal? = null,
    /** A `Tickets:` line naming several amounts, verbatim. */
    val priceNote: String? = null,
    /** The acts of a `Line-up:` paragraph, one per line. */
    val lineup: List<String> = emptyList(),
    /** The bold names over the bios after the blurb's `<hr>`. */
    val bioNames: List<String> = emptyList(),
    /** The acts of a house festival's timetable lines, each with its day. */
    val timetable: List<SilentGreenTimetableAct> = emptyList()
) {
    /**
     * Returns [event] with the fields the calendar row could not supply filled from this page. An
     * exhibition also takes the page's span: the calendar lists only the days inside the scraped
     * months. The days then fold in [collapseExhibitionRuns][de.norm.events.scraper.collapseExhibitionRuns]; a festival's days keep their dates.
     * A day's [dailyHours] apply only when neither time cell gives a start. A concert's blurb `Mit:`
     * line replaces the title's acts, and a concert's or festival's `Line-up:` paragraph comes before both.
     */
    fun applyTo(event: ScrapedEvent): ScrapedEvent {
        val run = event.eventType == EventType.EXHIBITION.name && runStart != null && runEnd != null && runEnd > runStart
        val hours = if (run) null else openingHours(event)
        val merged =
            event.copy(
                free = isFree(event),
                doorsTime = doorsOf(event, hours),
                startTime = event.startTime ?: startTime ?: hours?.start,
                eventDate = if (run) runStart else event.eventDate,
                endDate = if (run) runEnd else event.endDate ?: hours?.endDate(event.eventDate),
                endTime = event.endTime ?: hours?.end,
                description = event.description ?: description,
                imageUrl = event.imageUrl ?: imageUrl,
                artists = performersOr(event).ifEmpty { timetableActs(event.eventDate) }
            )
        return withPrices(merged)
    }

    /** The row's doors time, else the page's, else the day's from an `Einlass / Beginn` line. */
    private fun doorsOf(
        event: ScrapedEvent,
        hours: SilentGreenOpeningHours?
    ): LocalTime? = event.doorsTime ?: doorsTime ?: hours?.doors

    /** The `Tickets:` line's price, where the row names none. */
    private fun withPrices(event: ScrapedEvent): ScrapedEvent =
        event.copy(
            pricePresale = event.pricePresale ?: pricePresale,
            priceBoxOffice = event.priceBoxOffice ?: priceBoxOffice,
            priceNote = event.priceNote ?: priceNote
        )

    /**
     * A concert's [silentGreenPerformers] from the blurb, its [silentGreenAlbumHost], or the acts the calendar row read off the title.
     * A reading or a festival bills the people of its `Mit:` line too, as a reading's authors are billed elsewhere.
     */
    private fun performersOr(event: ScrapedEvent): List<ScrapedArtist> {
        if (lineup.isNotEmpty() && event.eventType in LINEUP_TYPES) return lineup.map { ScrapedArtist(name = it) }
        val blurb = stripMarkupOrNull(event.description ?: description)
        val performers = silentGreenPerformers(performerText ?: blurb)
        if (event.eventType in NAMED_GUEST_TYPES) return performers.ifEmpty { event.artists }
        if (event.eventType != EventType.CONCERT.name) return event.artists
        return performers
            .ifEmpty { silentGreenAlbumHost(event.title, blurb, event.subtitle) }
            .ifEmpty { if (billsOnlyItsTitle(event)) bioNames.map { ScrapedArtist(name = it) } else emptyList() }
            .ifEmpty { event.artists }
    }

    /** The [timetable]'s acts on [day], once each, for a row no other reader billed: any event type (#6059). */
    private fun timetableActs(day: LocalDate): List<ScrapedArtist> =
        timetable
            .filter { it.day == null || it.day == day }
            .map { it.artist }
            .distinctBy { it.name.lowercase() }

    /** Whether the row's one act is its title, as a format's night bills it: `LAKE [memory]`. */
    private fun billsOnlyItsTitle(event: ScrapedEvent): Boolean =
        event.artists
            .singleOrNull()
            ?.name
            .equals(event.title.trim(), ignoreCase = true)

    /**
     * Whether the row is free, or the blurb's "Eintritt frei" covers the whole event: not when the
     * row links a ticket shop or the blurb names a euro amount. The Festival of Animation does both,
     * for one free screening.
     */
    private fun isFree(event: ScrapedEvent): Boolean {
        val blurb = stripMarkupOrNull(event.description ?: description)
        return event.free || (event.ticketUrl == null && hasFreeEntryPhrase(blurb) && euroAmounts(blurb).isEmpty())
    }

    /**
     * The hours the row lacks: none when the row prints its end; the day's [dailyHours] when neither
     * time cell gives a start; else the page's `begin – end` cell, when its begin is the row's start.
     */
    private fun openingHours(event: ScrapedEvent): SilentGreenOpeningHours? {
        if (event.endTime != null) return null
        if (event.startTime == null && startTime == null) return dailyHours[event.eventDate]
        val start = startTime?.takeIf { event.startTime == null || event.startTime == it } ?: return null
        return endTime?.let { SilentGreenOpeningHours(start, it) }
    }
}

/**
 * One day's opening hours; an [end] at or before [start] falls on the next day. An `Einlass / Beginn`
 * line gives [doors] and no [end].
 */
data class SilentGreenOpeningHours(
    val start: LocalTime,
    val end: LocalTime?,
    val doors: LocalTime? = null
) {
    /** The day the hours that open on [day] end, or `null` without an [end]. */
    fun endDate(day: LocalDate): LocalDate? = end?.let { endOn(day, start, it) }
}

/** The types whose `Mit:` line names the people on stage: authors, panelists, a festival's guests. */
private val NAMED_GUEST_TYPES = setOf(EventType.READING.name, EventType.FESTIVAL.name)

/** The types whose `Line-up:` paragraph names the acts on stage. */
private val LINEUP_TYPES = setOf(EventType.CONCERT.name, EventType.FESTIVAL.name)
