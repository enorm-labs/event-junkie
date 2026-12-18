package de.norm.events.scraper.darkmatter

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseEnglishMonthAbbreviation
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.wixFitImage
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.Month

/**
 * Parser for `/programm`, a static Wix page with one column strip per entry: a date line, an `h2` title, a blurb, a
 * link to the entry's page and a `TICKETS` link. `/past-events` uses the same strips, and its entries are the fixture
 * for every shape below. A range is an `EXHIBITION` run. A single day is a night: a concert when its title says `KONZERT`
 * or `LIVE`, else untyped. A series dated by months alone (`MAI - SEPTEMBER 2025`) names no night and is skipped with a
 * warning. The permanent KOLLEKTION and the archive teaser print no year, so they are not entries.
 *
 * The page slug (`winterlights-26`) names an entry, and a night without a page is keyed by its date and title. The
 * English site on `en.darkmatter.berlin` keeps the slugs, so [descriptions] reads its blurbs under the same `sourceId`.
 */
class DarkMatterOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("section.wixui-column-strip:has(h2)")
            .filter { strip -> strip.dateElement() != null }
            .parseListing(logger, "Dark Matter entry", url = baseUrl) { parseEntry(it, baseUrl) }

    fun descriptions(document: Document): Map<String, String?> = scrape(document, document.location()).associate { it.sourceId to it.description }

    private fun parseEntry(
        strip: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val title = strip.selectFirst("h2")?.text().blankToNull() ?: return null.also { logger.warn { "Dark Matter entry has no title, skipping" } }
        val dateElement = strip.dateElement() ?: return null
        val (start, end) =
            parseRunDates(dateElement.text())
                ?: return null.also { logger.warn { "Dark Matter entry '$title' names no day in '${dateElement.text()}', skipping" } }
        val pageUrl = strip.selectFirst("a[href]:not([aria-label=TICKETS])")?.absUrl("href").blankToNull()
        val night = end == null
        val type = if (night) EventType.CONCERT.takeIf { CONCERT_TITLE.containsMatchIn(title) } else EventType.EXHIBITION
        val blurb =
            strip
                .select("[data-testid=richTextElement]")
                .filter { it != dateElement && it.selectFirst("h2") == null }
                .joinToString("\n\n") { it.text() }
                .blankToNull()
        return ScrapedEvent(
            title = title,
            description = blurb,
            eventType = (type ?: EventType.OTHER).name,
            typeIsFallback = type == null,
            eventDate = start,
            endDate = end,
            imageUrl = strip.imageUrl(),
            sourceUrl = pageUrl ?: baseUrl,
            sourceId =
                pageUrl?.let { "${EventSource.DARK_MATTER.sourceIdPrefix}${lastPathSegment(it)}" }
                    ?: EventSource.DARK_MATTER.dateTitleId(start, title),
            ticketUrl = strip.selectFirst("a[aria-label=TICKETS]")?.absUrl("href").blankToNull()
        )
    }

    /** The text block that dates the entry: a short line ending in a year, a day in it or not. */
    private fun Element.dateElement(): Element? = select("[data-testid=richTextElement]").firstOrNull { DATE_LINE.matches(it.text().trim()) }

    /** The strip's background picture, from the original Wix names in `data-image-info`; the `src` is a blurred stand-in. */
    private fun Element.imageUrl(): String? =
        select("wow-image[data-image-info]")
            .firstNotNullOfOrNull { IMAGE_URI.find(it.attr("data-image-info"))?.groupValues?.get(1) }
            ?.let { wixFitImage("https://static.wixstatic.com/media/$it") }
}

/**
 * The first and last day of `04. NOV 2026 - 14. FEB 2027` (`04 NOV 2026` in English), `28. MÄRZ - 28. SEPTEMBER 2025`
 * or `16. DEZEMBER 2023`.
 * A start without a year takes the end's, a year earlier when its month comes later. A single day has no end.
 */
internal fun parseRunDates(text: String): Pair<LocalDate, LocalDate?>? {
    val groups = RUN_DATES.matchEntire(text.trim())?.groupValues ?: return null
    val (startDay, startMonthText, startYear, endDay, endMonthText) = groups.drop(1)
    val endYear = groups.last()
    val startMonth = month(startMonthText) ?: return null
    if (endDay.isEmpty()) return LocalDate.of(endYear.toInt(), startMonth, startDay.toInt()) to null
    val endMonth = month(endMonthText) ?: return null
    val end = LocalDate.of(endYear.toInt(), endMonth, endDay.toInt())
    val year = startYear.toIntOrNull() ?: if (startMonth > endMonth) end.year - 1 else end.year
    return LocalDate.of(year, startMonth, startDay.toInt()) to end
}

/** `NOV` or a whole name, `DEZEMBER`, `JULI`, in German or English; `MÄRZ` is in the shared map as it stands. */
private fun month(text: String): Month? =
    parseGermanMonthAbbreviation(text)
        ?: parseGermanMonthAbbreviation(text.take(MONTH_PREFIX))
        ?: parseEnglishMonthAbbreviation(text.take(MONTH_PREFIX))

private const val MONTH_PREFIX = 3

/** A day and month with an optional year, then an optional `-` and a second day and month; the year at the end is required. */
private val RUN_DATES =
    Regex("""(\d{1,2})\.?\s*(\p{L}+)\.?(?:\s+(\d{4}))?(?:\s*[-–]\s*(\d{1,2})\.?\s*(\p{L}+)\.?)?\s+(\d{4})""")

/** A line of at most a few words that ends in a year, `MAI - SEPTEMBER 2025` included; a blurb is longer. */
private val DATE_LINE = Regex("""[\p{L}\d.+\-–\s\u00A0]{1,40}\d{4}""")

private val CONCERT_TITLE = Regex("""\b(KONZERT|CONCERT|LIVE)\b""", RegexOption.IGNORE_CASE)

private val IMAGE_URI = Regex(""""uri"\s*:\s*"([^"]+)"""")
