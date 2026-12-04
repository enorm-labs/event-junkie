package de.norm.events.scraper.aeg

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.isTributeShowTitle
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Shared importer for the two Berlin AEG venues, one Carbonhouse tenant and so one listing
 * shape: [EventSource.UBER_ARENA] and [EventSource.UBER_EATS_MUSIC_HALL]. Each reads its own
 * `/events/all` page — server-rendered — keeps everything not filed as sport, then
 * follows each row to its `/events/detail/<slug>/<YYYY-MM-DD-HHMM>` page for doors time,
 * description, ticket link and a package show's `Line Up:` list.
 *
 * The arena's listing is month-paged since its re-skin (#5928): `/events/all` lists only the
 * current month, and [nextOverviewPage] walks the later `/events/month/<YYYY-MM>` pages its month
 * filter links. A failed month page leaves the run incomplete, so the stale cleanup is skipped.
 * The music hall's listing carries no `[data-month-page]` and stays one page.
 *
 * @see AegOverviewPageScraper for the listing (discovery, category, date, price).
 * @see AegDetailPageScraper for the detail pages (doors, description, ticket, line-up).
 */
@Suppress("AbstractClassCanBeConcreteClass") // A base for the venue importers below it; an instance of it alone names no venue.
abstract class AbstractAegVenueImporter(
    htmlFetcher: HtmlFetcher,
    override val eventSource: EventSource
) : AbstractTwoPageWebsiteImporter(
        htmlFetcher,
        { document, url -> OVERVIEW_SCRAPER.scrape(document, url, eventSource) },
        { document, url -> DETAIL_SCRAPER.scrape(document, url, eventSource) }
    ) {
    override val listsWholeProgramme: Boolean = true
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.ARTISTS)

    // The arena's filter links 16 months ahead (2026-12); the cap leaves room before it cuts a run short.
    override val maxOverviewPages: Int = MAX_MONTH_PAGES

    /**
     * The month page after [document]'s on a month-paged listing: the first `data-month` filter
     * link later than the active one. Null on the last month, and on a listing without
     * `[data-month-page]`, which lists its whole programme on one page.
     */
    override fun nextOverviewPage(
        document: Document,
        url: String
    ): String? {
        if (document.selectFirst(MONTH_PAGED_LISTING) == null) return null
        val active = document.selectFirst(ACTIVE_MONTH_LINK)?.attr("data-month")
        return document
            .select(MONTH_LINK)
            .firstOrNull { active == null || it.attr("data-month") > active }
            ?.absUrl("href")
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * Merges detail-page data ([primary]) with listing data ([fallback]). The **listing wins on
     * `sourceId`, title, status, date, start time, category, price and thumbnail** — the detail page states
     * none cleanly: its heading appends "in der <venue>", and it renders neither a date nor a
     * cancellation this parser reads. The detail page contributes doors time, description, ticket
     * link and, when the description has a `Line Up:` list, the roster. Otherwise the roster comes
     * from the listing, where the clean title lives. Its description also settles what a listing's
     * `Wird verlegt:` moved ([statusAfterNotice]).
     *
     * **The roster is re-derived here, and only here, when the description can add to it.** The two
     * halves the rule needs never meet before this point: the title and its acts are the listing's,
     * the description is the detail page's. See [billedActs].
     */
    override fun fillGapsFromOverview(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent =
        primary.withGapsFrom(fallback).copy(
            title = fallback.title,
            // The arena's detail link carries no date, so only the listing's key is unique per performance.
            sourceId = fallback.sourceId,
            status = statusAfterNotice(fallback.status, primary.description?.replace('\n', ' ')),
            artists = billedActs(primary, fallback)
        )

    /**
     * The merged roster: the detail page's `Line Up:` list when it has one (#3215). Otherwise the
     * listing's, unless the detail page's description shows it to be a whole bill (#1832) or names its act.
     * The detail page's `Support Act:` acts follow either.
     *
     * `D-Block Europe, French Montana` is one artist row on the listing, because a single comma
     * decides nothing about a title; the description reads `D-Block Europe und French Montana …`
     * and settles it. The re-derivation is deliberately narrow: **only an empty or one-act roster can
     * grow**, so a listing that already bills a co-bill correctly is never rebuilt, and the description
     * can only ever add acts the title already named. An empty one grows when a bare-name comedy title
     * is introduced as a performer: `der Comedian Till Reiners`.
     *
     * A listing roster bills no one when the description's first quoted billing starts with the title and names a tribute
     * show: `"ROGER WATERS PRESENTS LEGACY - A Pink Floyd Tribute Show"` is a production Waters directs, not a set he plays
     * (event 15199). The support acts stay.
     */
    private fun billedActs(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): List<ScrapedArtist> {
        val (support, lineUp) = primary.artists.partition { it.role == ArtistRole.SUPPORT }
        val headline = headliningActs(lineUp, fallback, primary.description)
        val billed = headline.mapTo(mutableSetOf()) { it.name.lowercase() }
        return headline + support.filter { billed.add(it.name.lowercase()) }
    }

    private fun headliningActs(
        lineUp: List<ScrapedArtist>,
        fallback: ScrapedEvent,
        pageDescription: String?
    ): List<ScrapedArtist> {
        val pageBilled = lineUp.isNotEmpty()
        val roster = lineUp.ifEmpty { fallback.artists }
        // The flat text, as before the stored description kept its lines (#4778).
        val description = pageDescription?.replace('\n', ' ')
        if (!pageBilled && description != null && billsTributeShow(fallback.title, description)) return emptyList()
        if (pageBilled || roster.size > 1 || description.isNullOrBlank()) return roster
        val corroborated =
            buildArtistsForEventType(
                fallback.title,
                subtitle = null,
                eventType = fallback.eventType,
                description = description
            )
        return corroborated.takeIf { it.size > roster.size } ?: roster
    }

    private fun billsTributeShow(
        title: String,
        description: String
    ): Boolean {
        val quoted =
            QUOTED_BILLING
                .find(description)
                ?.groupValues
                ?.get(1)
                ?.trim() ?: return false
        return quoted.startsWith(title.trim(), ignoreCase = true) && isTributeShowTitle(quoted)
    }
}

/**
 * Uber Arena. Home to ALBA Berlin and the Eisbären, so a large share of its listing is sport,
 * deliberately not imported — its concert, show and comedy count is well below the row count.
 */
@Component
class UberArenaWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractAegVenueImporter(htmlFetcher, EventSource.UBER_ARENA)

/**
 * The Uber Eats Music Hall — the arena's smaller neighbour, whose listing omits the category
 * *name* the arena publishes and abbreviates its months in German.
 */
@Component
class UberEatsMusicHallWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractAegVenueImporter(htmlFetcher, EventSource.UBER_EATS_MUSIC_HALL)

/** What neither AEG venue publishes: both render one platform's listing and event page. */
private val AEG_SHARED_LIMITATIONS =
    listOf(
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the parser reads the listing, which shows a from-price only once presale opens; the detail page's ticket offers are not read",
            verified = "2026-10-22"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the platform files events only as Konzert, Comedy, Show or Sport, never a genre",
            verified = "2026-10-13"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the arena page names no promoter", verified = "2026-10-13")
    )

val UBER_ARENA_LIMITATIONS =
    VenueLimitations(
        sources = setOf(EventSource.UBER_ARENA),
        limitations =
            AEG_SHARED_LIMITATIONS +
                AcceptedLimitation(
                    LimitedAspect.DOORS_TIME,
                    "the event page the arena renders since December 2026 states no doors time; the music hall's still does",
                    verified = "2026-12-03"
                )
    )

val UBER_EATS_MUSIC_HALL_LIMITATIONS =
    VenueLimitations(sources = setOf(EventSource.UBER_EATS_MUSIC_HALL), limitations = AEG_SHARED_LIMITATIONS)

private const val MONTH_PAGED_LISTING = ".event_filters[data-month-page]"
private const val MONTH_LINK = "a.event_filter_item[data-month]"
private const val ACTIVE_MONTH_LINK = "a.event_filter_item.is-active[data-month]"
private const val MAX_MONTH_PAGES = 30

// Stateless, so every importer in this file shares one of each.
private val OVERVIEW_SCRAPER = AegOverviewPageScraper()
private val DETAIL_SCRAPER = AegDetailPageScraper()

/**
 * `Wird verlegt:` on the listing reads as a move of house, and the description can say the date moved instead: `Bereits gekaufte
 * Tickets behalten ihre Gültigkeit für den Nachholtermin` (event 2952). The listing's status stands otherwise.
 */
internal fun statusAfterNotice(
    listingStatus: String,
    description: String?
): String =
    if (listingStatus == EventStatus.RELOCATED.name && description != null && MAKE_UP_DATE.containsMatchIn(description)) {
        EventStatus.POSTPONED.name
    } else {
        listingStatus
    }

/** The first quoted span of a description, in straight or German quotes: `kommt "<billing>" in die Uber Eats Music Hall`. */
private val QUOTED_BILLING = Regex("""["„“”]([^"„“”]+)["“”]""")

private val MAKE_UP_DATE = Regex("""\b(?:Nachholtermin|Ersatztermin)\b""", RegexOption.IGNORE_CASE)
