package de.norm.events.scraper.metropol

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ISO_DATE_LENGTH
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stripRelocationPrefix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Pure HTML parser for Metropol Berlin's `/events/` listing (overview) page.
 *
 * The whole programme, unpaginated, as `li.ev` rows. Each has a `time.ev__date` whose `datetime`
 * carries the ISO start, an `h3.ev__title a.ev__link` title linking to the `/event/<iso-date-slug>/`
 * detail page, an optional `p.ev__sub` support line (`+ SPECIAL GUESTS: Punkrock Factory`), an
 * `.ev__cat` category (`Konzert`, `Party`, `Ceremony`, or none), an `.ev__time` start, an optional
 * `.ev__badge` (`Verlegt`, `Verschoben`) and an `a.ev__tix` ticket link. The row carries no doors
 * time. A row whose `data-cats` names a sport is dropped (#5272).
 *
 * A `Verlegt` or `Verschoben` badge is not read here. It sits on both ends of a move: SPITE / EMMURE's
 * `Verlegt` marks a move into the house, and Kolja Goldstein's `Verschoben` the new date. Only the
 * detail page's notice says which end a row is. A cancellation badge is read.
 *
 * The overview is the discovery list, the fallback for every field the detail page also carries
 * (the importer degrades to it when a detail fetch fails), the **only** source for the category,
 * and the source of the support acts.
 *
 * @see MetropolDetailPageScraper for the detail-page data (promoter, subtitle, times, image, text, status note).
 * @see MetropolWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://metropol-berlin.de/events/">Metropol event listing</a>
 */
class MetropolOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all event rows from the overview page, one [ScrapedEvent] per row.
     *
     * @param baseUrl the URL the document was fetched from, for detail links and `sourceId` values.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val (sport, rows) = document.select("li.ev").partition(::isSport)
        logger.info { "Found ${rows.size} event row(s) on Metropol overview, skipping ${sport.size} sport fixture(s)" }

        return rows.mapSkippingFailures(logger, "Metropol event row") { row ->
            parseRow(row, baseUrl)
        }
    }

    /** Parses one `li.ev` row into a [ScrapedEvent], or `null` without a link or title. */
    private fun parseRow(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val link = row.selectFirst("a.ev__link[href]") ?: return null
        val rawTitle = link.text().blankToNull() ?: return null
        val sourceUrl = resolveUrl(baseUrl, link.attr("href"))
        val slug = extractEventSlug(sourceUrl, "/event/")
        val title = cleanEventTitle(stripRelocationPrefix(rawTitle)).text
        val support = row.textAt("p.ev__sub")?.let(::metropolSupportLine)
        val eventType = metropolEventType(row.textAt(".ev__cat"), title, support)
        val startIso = row.attrAt("time.ev__date[datetime]", "datetime")

        return ScrapedEvent(
            title = title,
            subtitle = support,
            eventType = eventType,
            // The slug's ISO prefix is the canonical date; the `datetime` attribute is the fallback.
            eventDate =
                parseIsoDate(slug.take(ISO_DATE_LENGTH))
                    ?: startIso?.take(ISO_DATE_LENGTH)?.let(::parseIsoDate)
                    ?: UNRESOLVED_EVENT_DATE,
            startTime = parseMetropolTime(row.textAt(".ev__time") ?: startIso?.substringAfter('T', "")),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.METROPOL.sourceIdPrefix}$slug",
            ticketUrl = row.hrefAt("a.ev__tix"),
            soldOut = cleanEventTitle(rawTitle).soldOut,
            status = parseOverviewStatus(row.textAt(".ev__badge"), rawTitle),
            statusNote = rawTitle,
            artists = buildMetropolArtists(title, support, eventType)
        )
    }

    /** A row filed under a sport category, such as the `Boxing` fight nights: out of scope, EVENT_SCOPE.md §3.1 (#5272). */
    private fun isSport(row: Element): Boolean = row.attr("data-cats").split(WHITESPACE).any { it.lowercase() in SPORT_CATEGORIES }

    /**
     * The status from a cancellation badge, else from the title (a `Verlegt ins Bi Nuu –` prefix names
     * where to). A move or postponement badge alone is ambiguous here; see the class KDoc.
     */
    private fun parseOverviewStatus(
        badge: String?,
        rawTitle: String
    ): String {
        val badgeStatus = badge?.let(::parseEventStatus)
        return if (badgeStatus == EventStatus.CANCELLED.name) badgeStatus else parseEventStatus(rawTitle)
    }
}

/** The support line without the `+` the theme prints in front of it: `+ DISTANT + MAULED` → `DISTANT + MAULED`. */
internal fun metropolSupportLine(text: String): String? =
    text
        .trim()
        .removePrefix("+")
        .trim()
        .blankToNull()

/**
 * The artist roster: the headliner(s) from the [title], then the acts on the listing's
 * `p.ev__sub` support line, in billing order. The shared [buildArtistsForEventType] cannot be used
 * directly because it reads support acts via `extractSupportFromSubtitle`, which requires an
 * explicit `"Support:"` marker; Metropol writes a bare `+`-joined list (`"Fit For An Autopsy +
 * Sun Eater + Protest The Hero"`), handed straight to [splitSupportActs]. Only a concert's title
 * is an act: a party's, a festival's or an untyped row's is the event's name (event 14867).
 */
internal fun buildMetropolArtists(
    title: String,
    supportLine: String?,
    eventType: String?
): List<ScrapedArtist> {
    if (eventType != EventType.CONCERT.name) return emptyList()
    val supportActs =
        supportLine
            .orEmpty()
            .let(::splitSupportActs)
            .filterNot { isNonArtistName(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.SUPPORT) }
    return headlinersFromTitle(title) + supportActs
}

/**
 * An `HH:mm` time from a Metropol time fragment, which may carry a leading label
 * (`Einlass: 19:00`) or be the bare time the overview's `.ev__time` and the detail page's `dd` render.
 *
 * `null` for a **midnight** value: the venue writes an unset start as `0:00`, and storing `00:00`
 * would not merely be wrong — the shared `orderDoorsBeforeStart` guard would read doors 18:00 as
 * later than the start and swap the two, inventing an 18:00 start. No Metropol night begins at
 * midnight; the latest listed start is a party's 23:00.
 */
internal fun parseMetropolTime(text: String?): LocalTime? =
    TIME_PATTERN.find(text.orEmpty())?.let { match ->
        val hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].toInt()
        if (hour == 0 && minute == 0) null else runCatching { LocalTime.of(hour, minute) }.getOrNull()
    }

/**
 * An `H:mm` / `HH:mm` time anywhere in a fragment, tolerating the single-digit hour of the
 * `0:00` placeholder (which the shared `HH:mm` formatter would reject).
 */
private val TIME_PATTERN = Regex("""(\d{1,2}):(\d{2})""")

/** The categories of a sport fixture; the site lists `Boxing` today. */
private val SPORT_CATEGORIES = setOf("boxing", "boxen", "sport")
