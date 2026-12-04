package de.norm.events.scraper.aeg

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.billsTradeFairOrConference
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.stripTitleStatusMarker
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Pure HTML parser for the `/events/all` listing both Berlin AEG venues render — Uber Arena and
 * the Uber Eats Music Hall, one Carbonhouse tenant.
 *
 * Each venue publishes its programme server-side as `div[data-category]` rows: the music hall all
 * of it on one page, the arena one month per page ([AbstractAegVenueImporter.nextOverviewPage]).
 * This parser reads one page either way. A row carries the platform's category, a
 * `.m-date__*` span group (day, month, year and an `HH:mm Uhr` start), a title heading, an
 * optional `ab NN,NN €` from-price, a thumbnail, and a detail link.
 *
 * The music hall renders `h3.event-title`, a numeric `data-category` ([AEG_CATEGORY_IDS]), German
 * month abbreviations, and links `/events/detail/<slug>/<YYYY-MM-DD-HHMM>`, whose trailing segment
 * makes the `sourceId` unique per performance. The arena renders `h3.title`, a `.category` label,
 * numeric months, and links `/events/detail/<slug>?showing=<n>`. Its `showing` repeats across rows,
 * so [performanceSlug] appends the rendered date and start in the old segment's shape.
 *
 * A cancelled date keeps its row, prefixed `ABGESAGT:` in the title — the only place either
 * venue states a status — so that prefix becomes the status and is stripped from the name.
 *
 * **Sport rows are dropped** rather than `OTHER`: the arena is home to ALBA Berlin and the
 * Eisbären, and as `OTHER` those fixtures would bury the concerts, shows and comedy nights among
 * them — the Velomax halls' call. They are also the only rows with a `00:00 Uhr` placeholder
 * start, so the filter removes that noise too.
 *
 * @see AegDetailPageScraper for the detail-page data (doors, description, ticket link).
 * @see AbstractAegVenueImporter for the HTTP fetch orchestrator.
 */
class AegOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every non-sport row from a venue's listing page.
     *
     * @param baseUrl the URL the document was fetched from, for resolving detail links.
     * @param eventSource the venue whose page this is, for the `sourceId` prefix and logging.
     */
    fun scrape(
        document: Document,
        baseUrl: String,
        eventSource: EventSource
    ): List<ScrapedEvent> {
        val rows = document.select("div[data-category]")
        val (sport, ours) = rows.partition { isSport(it) }
        logger.info { "Found ${ours.size} event row(s) on $eventSource overview, skipping ${sport.size} sport fixture(s)" }

        return ours
            .mapSkippingFailures(logger, "$eventSource event row") { row -> parseRow(row, baseUrl, eventSource) }
            .filterNot { event ->
                // A job fair or a conference, EVENT_SCOPE.md §3.3 (#2833).
                billsTradeFairOrConference(event.title, event.subtitle).also { fair ->
                    if (fair) logger.info { "Skipping $eventSource trade fair or conference '${event.title}': out of scope" }
                }
            }
    }

    /** Parses one listing row into a [ScrapedEvent], or `null` without a link or title. */
    private fun parseRow(
        row: Element,
        baseUrl: String,
        eventSource: EventSource
    ): ScrapedEvent? {
        val href = row.attrAt(TITLE_LINK, "href") ?: return null
        val sourceUrl = resolveUrl(baseUrl, href)
        val eventDate = parseRenderedDate(row)
        val startTime = parseTime(row.textAt(".m-date__hour")?.substringBefore(CLOCK_SUFFIX)?.trim(',', ' '))
        val slug = performanceSlug(extractEventSlug(sourceUrl, "/events/detail/"), eventDate, startTime)

        val rawTitle = row.textAt(TITLE)
        val title = rawTitle?.let { stripTitleStatusMarker(it) }?.let { cleanEventTitle(it).text }
        if (title.isNullOrBlank()) {
            logger.warn { "$eventSource row '$slug' has no title, skipping" }
            return null
        }
        val eventType = mapEventType(categoryOf(row))
        val price = row.textAt(".buttons .price, .date_wrapper .price")

        return ScrapedEvent(
            title = title,
            eventType = eventType,
            eventDate = eventDate ?: UNRESOLVED_EVENT_DATE,
            startTime = startTime,
            imageUrl = row.imgSrcAt(".thumb img"),
            sourceUrl = sourceUrl,
            sourceId = "${eventSource.sourceIdPrefix}$slug",
            status = parseEventStatus(rawTitle),
            soldOut = cleanEventTitle(rawTitle).soldOut,
            // The venues quote a cheapest-ticket price ("ab 83,50 €"); the note keeps the "from".
            pricePresale = parsePriceValue(price),
            priceNote = price,
            artists = buildArtistsForEventType(title, subtitle = null, eventType = eventType)
        )
    }

    /**
     * The row's category label: the arena's `data-categoryname` or `.category` text, else the
     * music hall's numeric id decoded through [AEG_CATEGORY_IDS]. `null` when filed under no
     * category (id `0` — the music hall's one job fair).
     */
    private fun categoryOf(row: Element): String? =
        row.attr("data-categoryname").takeIf { it.isNotBlank() }
            ?: row.textAt(".category")
            ?: AEG_CATEGORY_IDS[row.attr("data-category")]

    /** Whether the row is a sport fixture under either the label or the numeric taxonomy. */
    private fun isSport(row: Element): Boolean = categoryOf(row)?.lowercase() in SPORT_CATEGORIES

    /**
     * The link's slug with a `/YYYY-MM-DD-HHMM` performance segment, the shape the music hall's links carry.
     * A run reuses one slug across many dates, so a link without the segment gets it from the rendered date and start.
     */
    private fun performanceSlug(
        slug: String,
        eventDate: LocalDate?,
        startTime: LocalTime?
    ): String =
        if (eventDate == null || PERFORMANCE_SEGMENT.containsMatchIn(slug)) {
            slug
        } else {
            "$slug/$eventDate-${(startTime ?: LocalTime.MIDNIGHT).format(SEGMENT_TIME)}"
        }

    /**
     * The date from the `.m-date__day` / `.m-date__month` / `.m-date__year` spans, each with its
     * own punctuation (`21.`, `08.` or `Sep. `, `2026,`). `null` when a part is missing or the
     * combination is not a real date. The `.m-date__weekday` span ("Dienstag,") checks the result
     * ([dateCheckedAgainstWeekday]).
     */
    private fun parseRenderedDate(row: Element): LocalDate? {
        val day = row.textAt(".m-date__day")?.trim('.', ' ')?.toIntOrNull()
        val month = parseMonth(row.textAt(".m-date__month"))
        val year = row.textAt(".m-date__year")?.trim(',', ' ')?.toIntOrNull()
        val date = if (day == null || month == null || year == null) null else runCatching { LocalDate.of(year, month, day) }.getOrNull()
        return date?.let {
            val weekday = parseGermanWeekday(row.textAt(".m-date__weekday")?.trim(',', ' '))
            dateCheckedAgainstWeekday(it, weekday, row.textAt(".m-date__singleDate") ?: it.toString())
        }
    }

    /** The month numerically (the arena) or as a German abbreviation (the music hall). */
    private fun parseMonth(text: String?): Int? {
        val trimmed = text?.trim('.', ' ') ?: return null
        return trimmed.toIntOrNull() ?: parseGermanMonthAbbreviation(trimmed)?.value
    }
}

/**
 * The platform's numeric category taxonomy, decoded from Uber Arena — the tenant publishing
 * both `data-category` and `data-categoryname`. The music hall emits only the id, and its
 * programme corroborates the mapping (comedians under `4`, ballet under `5`, bands under `3`).
 */
private val AEG_CATEGORY_IDS =
    mapOf(
        "1" to "eishockey",
        "2" to "basketball",
        "3" to "konzert",
        "4" to "comedy",
        "5" to "show",
        "6" to "sport"
    )

/**
 * The categories dropped rather than imported. The arena is home to ALBA Berlin and the
 * Eisbären, so roughly a third of its listing is sport; as `OTHER` those would bury the
 * concerts and shows among them — the Velomax halls' decision. The music hall has no resident
 * team and no such rows, but shares the filter.
 */
private val SPORT_CATEGORIES = setOf("eishockey", "basketball", "sport")

/** The title heading: the music hall's `h3.event-title`, the arena's `h3.title`. */
private const val TITLE = "h3.event-title, h3.title"

private const val TITLE_LINK = "h3.event-title a[href], h3.title a[href]"

/** A link's trailing `/YYYY-MM-DD-HHMM` performance segment. */
private val PERFORMANCE_SEGMENT = Regex("""/\d{4}-\d{2}-\d{2}-\d{4}$""")

private val SEGMENT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmm")

/** The trailing `Uhr` the venues append to their start time. */
private const val CLOCK_SUFFIX = "Uhr"
