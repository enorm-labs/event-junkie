package de.norm.events.scraper.urania

import de.norm.events.event.SpokenLanguage
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.resolveUrl
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for the Urania Berlin, the Schöneberg science and culture house.
 *
 * Reads `/kalender/` — the house's whole upcoming programme, server-rendered, no pagination — then
 * follows each item to its `/event/<slug>/` page for poster, prose and admission line.
 *
 * `/kalender-externe-events/` is read as a second listing page: the nights other organisers put on in the house (#8006). Those have
 * no page of their own here, and the organisers' sites are never fetched. When that page fails, the run is incomplete and removes nothing.
 *
 * Two halls, the **Humboldtsaal** and the **Kleistsaal**, and no source states which one an
 * event is in: not the calendar, the event pages, the Reservix shop, nor the site's own Reservix
 * API. Events are imported against the house, which is what every source describes; splitting
 * would mean guessing or storing every event twice.
 *
 * @see UraniaCalendarPageScraper for the calendar parsing.
 * @see UraniaOtherOrganisersPageScraper for the other organisers' nights.
 * @see UraniaEventPageScraper for the event-page parsing.
 * @see <a href="https://www.urania.de/kalender/">Urania Berlin calendar</a>
 */
@Component
class UraniaWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Urania", ::scrapeUraniaCalendar) {
    private val eventPageScraper = UraniaEventPageScraper()

    override val eventSource: EventSource get() = EventSource.URANIA
    override val listsWholeProgramme: Boolean = true
    override val maxListingPages: Int = 2
    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE)
    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? =
        { event, document -> eventPageScraper.scrape(document, event.sourceUrl)?.let { fillGapsFromCalendar(it, event) } }

    override fun nextListingPage(
        document: Document,
        url: String
    ): String? = resolveUrl(url, OTHER_ORGANISERS_PATH).takeUnless { isOtherOrganisersPage(url) }

    override fun hasEventPage(event: ScrapedEvent): Boolean = !isOtherOrganisersPage(event.sourceUrl)

    /**
     * Merges event-page data ([primary]) with calendar data ([fallback]). The event page is richer
     * and wins wherever it states something — the only one carrying poster, prose and price. The
     * **calendar owns the date and clock**: a machine-readable `data-day` token where the page
     * renders German prose, used whenever the page's own line fails to parse.
     */
    private fun fillGapsFromCalendar(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent =
        primary.withGapsFrom(fallback).copy(
            eventDate = fallback.eventDate.takeIf { it != UNRESOLVED_EVENT_DATE } ?: primary.eventDate,
            startTime = fallback.startTime ?: primary.startTime
        )
}

/** Each of the two calendars read by its own scraper, told apart by the page's [url]. */
private fun scrapeUraniaCalendar(
    document: Document,
    url: String
): List<ScrapedEvent> =
    if (isOtherOrganisersPage(url)) UraniaOtherOrganisersPageScraper().scrape(document, url) else UraniaCalendarPageScraper().scrape(document, url)

private fun isOtherOrganisersPage(url: String): Boolean = url.endsWith(OTHER_ORGANISERS_PATH)

private const val OTHER_ORGANISERS_PATH = "/kalender-externe-events/"

/**
 * German is the house language because the programme is German in practice (#2584): on `2026-10-04`
 * the production API listed 27 upcoming talks, readings and workshops, and 26 of the 27 descriptions
 * were German. The one English talk says "in englischer Sprache", and that phrase wins over the default. It covers the house's own
 * programme only ([ScrapedEvent.houseDefaultsApply]).
 */
val URANIA_LIMITATIONS =
    VenueLimitations(
        EventSource.URANIA,
        AcceptedLimitation(LimitedAspect.GENRE, "the house is a lecture hall, and its labels name formats, never a style", verified = "2026-10-13"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the venue presents its own programme itself, and names no organiser on the calendar of other organisers' nights",
            verified = "2027-01-02"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a night of another organiser has one title, which can be an act, a show or a podcast, and nothing says which",
            verified = "2027-01-02"
        ),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the calendar of other organisers' nights has no category, and only some of its entries name a format",
            verified = "2027-01-02"
        ),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "a night of another organiser is one line on the calendar, with no text", verified = "2027-01-02"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the calendar of other organisers' nights has no pictures", verified = "2027-01-02"),
        AcceptedLimitation(LimitedAspect.PRICE, "the price of another organiser's night is only on its ticket shop", verified = "2027-01-02"),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "a night of another organiser exists only on the calendar page", verified = "2027-01-02"),
        houseLanguage = SpokenLanguage.GERMAN
    )
