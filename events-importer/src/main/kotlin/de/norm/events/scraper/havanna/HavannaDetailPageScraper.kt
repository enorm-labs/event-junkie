package de.norm.events.scraper.havanna

import de.norm.events.common.withoutInvisibleFormatChars
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parsePriceValue
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for one of Havanna Berlin's three undated weekly night pages (`/wednesday`,
 * `/friday`, `/saturday`): a single Squarespace rich-text block with a heading repeating the
 * weekday ("Friday"), a bold tagline, a heading naming the night ("Saturdays @ HAVANNA"), one
 * paragraph per dancefloor ("1st floor 22:00" + its genres), and closing paragraphs with the
 * start time, door price and dance-lesson note. No date and no per-event markup, so parsing
 * works paragraph by paragraph, and the weekday comes from the URL path. A separate block above
 * may carry a closure notice ("WIR SIND AB DEM 01.07.2026 IN DER SOMMERPAUSE!"), whose date is
 * captured so occurrences during the break are suppressed; the programme block is identified by
 * containing paragraphs, so notice text never affects which block is read.
 *
 * The description keeps the page's paragraphs, line breaks, bold and italic (event 17063, #6023): the floor labels
 * (`**1st floor 22:00**`), the dance-lesson lines and the free-entry note in italic. Genre, start and price read the plain text.
 *
 * @see HavannaWeeklyNight for the undated model this produces and its expansion into dated events.
 * @see <a href="https://www.havanna-berlin.de/friday">Havanna Friday</a>
 */
class HavannaDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a night page into its undated [HavannaWeeklyNight].
     *
     * @param url the URL the document was fetched from, the source of the weekday and slug.
     * @return the parsed night, or `null` when the URL names no weekday or the page has no
     * programme block.
     */
    fun scrape(
        document: Document,
        url: String
    ): HavannaWeeklyNight? {
        val dayOfWeek =
            havannaWeekdayFromUrl(url) ?: run {
                logger.warn { "Havanna page $url does not name a weekday, skipping" }
                return null
            }
        val main =
            document.selectFirst(MAIN_CONTENT) ?: run {
                logger.warn { "Havanna page $url has no main content block, skipping" }
                return null
            }

        val blocks = main.select(RICH_TEXT_BLOCK)
        // The programme block is the one holding paragraphs; a closure notice is a lone heading.
        val programme =
            blocks.firstOrNull { it.selectFirst("p") != null } ?: run {
                logger.warn { "Havanna page $url has no programme paragraphs, skipping" }
                return null
            }

        val children = programme.children()
        // Two headings: the first repeats the weekday, the second names the night; fall back to the
        // first.
        val headings = children.indices.filter { children[it].tagName() in HEADING_TAGS }
        val titleIndex =
            (headings.getOrNull(1) ?: headings.firstOrNull()) ?: run {
                logger.warn { "Havanna page $url has no headings, skipping" }
                return null
            }
        val title =
            children[titleIndex].text().blankToNull() ?: run {
                logger.warn { "Havanna page $url has a blank night title, skipping" }
                return null
            }

        val body = children.drop(titleIndex + 1).map { it.text().trim() }.filter { it.isNotBlank() }
        val prose = programme.clone().also { copy -> copy.children().take(titleIndex + 1).forEach { it.remove() } }

        return HavannaWeeklyNight(
            dayOfWeek = dayOfWeek,
            slug = havannaNightSlug(url),
            title = title,
            subtitle = parseSubtitle(children.take(titleIndex)),
            // The venue's own prose, paragraph by paragraph: the floor breakdown, the dance-lesson note,
            // the ladies' free-entry window.
            description = prose.descriptionText(keepMarkup = true),
            genre = parseGenre(body),
            rotatingGenres = parseRotation(body),
            startTime = parseStartTime(body, dayOfWeek, document),
            priceBoxOffice = parseDoorPrice(body),
            imageUrl = main.imgSrcAt("img"),
            sourceUrl = url,
            pauseFrom = parseClosureDate(blocks.filter { it !== programme }, url)
        )
    }

    /** The bold tagline between the weekday heading and the night's name. A paragraph of zero-width joiners is none (event 21307). */
    private fun parseSubtitle(beforeTitle: List<Element>): String? =
        beforeTitle
            .filter { it.tagName() == "p" }
            .firstNotNullOfOrNull { it.text().withoutInvisibleFormatChars().blankToNull() }

    /**
     * The night's genres from its dancefloor paragraphs, joined into one raw string for
     * `GenreNormalizer`. A floor paragraph leads with "1st floor", optionally with its own start
     * ("3rd floor 23:00"), then the genres; when the venue put them in the next paragraph ("4th
     * floor 00:30" then "Charts, Top40, Discotunes") that one is used, unless it is another floor
     * or a price/time line, which is how a floor with no genres ("2nd floor") yields nothing.
     * Parentheses are dropped because the normalizer would leave a stray ")" welded to the last tag
     * of "(Reggaeton & Latin-Pop)". A floor whose genre changes by the Saturday of the month is left
     * to [parseRotation], so a night carries only its own Saturday's genre (#6129).
     */
    private fun parseGenre(body: List<String>): String? =
        floorGenres(body)
            .filterNot { ROTATION_PATTERN.containsMatchIn(it) }
            .filter { it.isNotBlank() }
            .joinToString(", ") { it.replace(BRACKET_PATTERN, "").trim() }
            .takeIf { it.isNotBlank() }

    /**
     * The genre a floor plays on each Saturday of the month, by its number: `1. Samstag 90er - 2010; 2. Samstag Disco
     * House; 3. Samstag Charts; 4. Samstag Afro House` (#6129). A 5th Saturday is named by none.
     */
    private fun parseRotation(body: List<String>): Map<Int, String> =
        floorGenres(body)
            .filter { ROTATION_PATTERN.containsMatchIn(it) }
            .flatMap { line -> ROTATION_ENTRY.findAll(line).map { it.groupValues[1].toInt() to it.groupValues[2].trim() }.toList() }
            .toMap()

    /** Each floor's genre text, from its own line or the paragraph after it. */
    private fun floorGenres(body: List<String>): List<String> =
        body.mapIndexedNotNull { index, line ->
            val label = FLOOR_LABEL_PATTERN.find(line) ?: return@mapIndexedNotNull null
            val inline = line.substring(label.range.last + 1).trim()
            inline.ifBlank { body.getOrNull(index + 1)?.takeUnless { isFloorOrLabelLine(it) }.orEmpty() }
        }

    /** Whether a paragraph is another floor heading or a price/time line, rather than a floor's genres. */
    private fun isFloorOrLabelLine(line: String): Boolean =
        FLOOR_LABEL_PATTERN.containsMatchIn(line) ||
            PRICING_LABEL_PATTERN.containsMatchIn(line) ||
            CLOCK_TIME_PATTERN.containsMatchIn(line)

    /**
     * When the party starts: an explicit "Start:" / "Party:" line, otherwise the weekday's opening
     * time from the site-wide footer hours ("Saturday 22:00 – open end").
     */
    private fun parseStartTime(
        body: List<String>,
        dayOfWeek: DayOfWeek,
        document: Document
    ): LocalTime? =
        body.firstNotNullOfOrNull { line ->
            START_LABEL_PATTERN.find(line)?.let { match ->
                val (_, hour, minute) = match.destructured
                toLocalTime(hour, minute)
            }
        } ?: parseOpeningHours(document)[dayOfWeek]

    /**
     * The opening hours from the footer as a weekday-to-time map: "Wednesday 20:00 – open end /
     * Friday 22:00 – open end / Saturday 22:00 – open end", the only start time some nights state.
     */
    private fun parseOpeningHours(document: Document): Map<DayOfWeek, LocalTime> {
        val footer = document.selectFirst("#footer")?.text() ?: return emptyMap()
        return WEEKDAY_TIME_PATTERN
            .findAll(footer)
            .mapNotNull { match ->
                val (name, hour, minute) = match.destructured
                val day = havannaWeekdayFromName(name) ?: return@mapNotNull null
                toLocalTime(hour, minute)?.let { day to it }
            }.toMap()
    }

    /** The door price from the "Entrance Fee: 14,00 €" line, ignoring the separate dance-lesson fee. */
    private fun parseDoorPrice(body: List<String>): BigDecimal? =
        body
            .firstOrNull { ENTRANCE_FEE_PATTERN.containsMatchIn(it) && !DANCE_LESSON_PATTERN.containsMatchIn(it) }
            ?.let { parsePriceValue(it) }

    /**
     * The first day of an announced closure, from a notice block outside the programme. A notice
     * without a parseable date is logged, not acted on: a bare "Pause" as an open-ended shutdown
     * would erase the venue from the calendar.
     */
    private fun parseClosureDate(
        noticeBlocks: List<Element>,
        url: String
    ): LocalDate? {
        val notice = noticeBlocks.map { it.text() }.firstOrNull { CLOSURE_NOTICE_PATTERN.containsMatchIn(it) } ?: return null
        val date = GERMAN_DATE_PATTERN.find(notice)?.value?.let { parseGermanDate(it) }
        if (date == null) {
            logger.warn { "Havanna closure notice on $url has no parseable date, generating occurrences anyway: '$notice'" }
        } else {
            logger.info { "Havanna closure from $date announced on $url — suppressing occurrences from that date" }
        }
        return date
    }

    /** Builds a [LocalTime] from captured hour/minute groups, or `null` when they are out of range. */
    private fun toLocalTime(
        hour: String,
        minute: String
    ): LocalTime? = runCatching { LocalTime.of(hour.toInt(), minute.toInt()) }.getOrNull()

    private companion object {
        /** Squarespace marks the page's editable body with this content field, keeping header/footer blocks out. */
        const val MAIN_CONTENT = "[data-content-field=\"main-content\"]"

        /** Squarespace's rich-text block — the page's prose lives in one or two of these. */
        const val RICH_TEXT_BLOCK = ".sqs-html-content"

        /** Heading tags the rich-text editor emits for the weekday line and the night's name. */
        val HEADING_TAGS = setOf("h1", "h2", "h3")

        /** A dancefloor label leading a paragraph, with an optional per-floor start time ("3rd floor 23:00"). */
        val FLOOR_LABEL_PATTERN =
            Regex("""^\d+\s*(?:st|nd|rd|th)\s+floor\s*(?:\d{1,2}[.:]\d{2})?\s*""", RegexOption.IGNORE_CASE)

        /** An explicit start-time line ("Start: 22:00", "Party: 20.00h"); the hour and minute are captured. */
        val START_LABEL_PATTERN =
            Regex("""\b(start|beginn|party|einlass)\b\s*:\s*(\d{1,2})[.:](\d{2})""", RegexOption.IGNORE_CASE)

        /** The footer's "Saturday 22:00 – open end" opening-hours lines; weekday, hour, and minute are captured. */
        val WEEKDAY_TIME_PATTERN =
            Regex(
                """\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\s+(\d{1,2}):(\d{2})""",
                RegexOption.IGNORE_CASE
            )

        /** Any clock time, used to keep a time/price paragraph from being read as a floor's genres. */
        val CLOCK_TIME_PATTERN = Regex("""\d{1,2}[.:]\d{2}""")

        /** Pricing and lesson labels, used for the same guard as [CLOCK_TIME_PATTERN]. */
        val PRICING_LABEL_PATTERN =
            Regex("""€|\b(entrance|eintritt|lesson|tanzstunde|tanzkurs)\b""", RegexOption.IGNORE_CASE)

        /** The door-price line's label. */
        val ENTRANCE_FEE_PATTERN = Regex("""\b(entrance\s+fee|eintritt)\b""", RegexOption.IGNORE_CASE)

        /** The separately-priced dance lesson, excluded from the door price. */
        val DANCE_LESSON_PATTERN = Regex("""\b(dance\s+lessons?|tanzstunde|tanzkurs)\b""", RegexOption.IGNORE_CASE)

        /** Words announcing that the club is shut for a while. */
        val CLOSURE_NOTICE_PATTERN =
            Regex("""\b(sommerpause|winterpause|betriebspause|pause|geschlossen|closed)\b""", RegexOption.IGNORE_CASE)

        /** A German `DD.MM.YYYY` date, as written in the closure notice. */
        val GERMAN_DATE_PATTERN = Regex("""\d{1,2}\.\d{1,2}\.\d{4}""")

        /** Brackets around a floor's genres, dropped so they don't leak into a genre tag. */
        val BRACKET_PATTERN = Regex("""[()\[\]]""")

        /** A floor's genre paragraph that names a genre per Saturday of the month: `1. Samstag 90er - 2010; …`. */
        val ROTATION_PATTERN = Regex("""^\s*\d\.\s*Samstag\b""", RegexOption.IGNORE_CASE)

        /** One entry of that list: the Saturday's number and its genre, up to the next `;`. */
        val ROTATION_ENTRY = Regex("""(\d)\.\s*Samstag\s+([^;]+)""", RegexOption.IGNORE_CASE)
    }
}
