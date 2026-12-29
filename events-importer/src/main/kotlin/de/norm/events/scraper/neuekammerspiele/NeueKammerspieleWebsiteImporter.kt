package de.norm.events.scraper.neuekammerspiele

import de.norm.events.scraper.AbstractTecImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Neue Kammerspiele, the 1930s cinema in Kleinmachnow, over the house's **The Events Calendar**
 * REST API.
 *
 * The calendar holds the cinema and the stage in one list, about two pages, and has no category for the films, so the
 * whole list is read and the scraper keeps the stage. The walk follows the plugin's `next_rest_url` cursor, and
 * [MAX_PAGES] bounds it. The API sends no validators, so every run reads every page.
 *
 * @see NeueKammerspieleApiScraper for the field mapping.
 * @see <a href="https://neuekammerspiele.de/">Neue Kammerspiele programme</a>
 */
@Component
class NeueKammerspieleWebsiteImporter(
    apiClient: ApiClient
) : AbstractTecImporter(apiClient, "Neue Kammerspiele", SCRAPER::scrapePage, MAX_PAGES) {
    override val eventSource: EventSource = EventSource.NEUE_KAMMERSPIELE

    override fun combine(events: List<ScrapedEvent>): List<ScrapedEvent> = SCRAPER.dropAnnouncedPlaceholders(events)

    private companion object {
        /** Safety bound on the cursor walk; the programme fills two pages today. */
        const val MAX_PAGES = 8

        val SCRAPER = NeueKammerspieleApiScraper()
    }
}

val NEUE_KAMMERSPIELE_LIMITATIONS =
    VenueLimitations(
        EventSource.NEUE_KAMMERSPIELE,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the api carries one start time per event and no doors time", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.PRICE, "the api carries no price; a ticketed night sells only through kinoheld", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.GENRE, "the house files its stage nights by format, not by style", verified = "2026-12-14"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the stage bills productions, and a reading names its author only in the prose; a foyer concert or a solo show names its act in the title",
            verified = "2026-12-14"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents its own programme and names no organiser", verified = "2026-12-14"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "the foyer nights link no shop: the free concerts and the jam session, the karaoke, the games evenings and the talks",
            verified = "2026-12-29"
        )
    )
