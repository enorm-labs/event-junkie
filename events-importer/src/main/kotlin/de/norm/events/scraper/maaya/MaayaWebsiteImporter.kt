package de.norm.events.scraper.maaya

import de.norm.events.scraper.AbstractTecImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for MAAYA Berlin, the Afro-diasporic cultural venue and open-air pool on the RAW-Gelände, over the
 * venue's **The Events Calendar** REST API. The Divi home page shows three of the same events as teasers.
 *
 * The programme is short by nature: about a month ahead, under a dozen events. The rest goes through the venue's
 * newsletter and Instagram.
 *
 * @see MaayaApiScraper for the field mapping.
 * @see <a href="https://maaya.de/">MAAYA Berlin</a>
 */
@Component
class MaayaWebsiteImporter(
    apiClient: ApiClient
) : AbstractTecImporter(apiClient, "MAAYA", MaayaApiScraper()::scrapePage, MAX_PAGES) {
    override val eventSource: EventSource = EventSource.MAAYA

    private companion object {
        /** Safety bound on the cursor walk; the programme is one page today. */
        const val MAX_PAGES = 10
    }
}

val MAAYA_LIMITATIONS =
    VenueLimitations(
        EventSource.MAAYA,
        AcceptedLimitation(LimitedAspect.PRICE, "`cost` is empty on every event", verified = "2026-11-30"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "there is no lineup field, and party titles are series names; a party bills only a description line of DJs",
            verified = "2026-12-23"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "an event carries one start time only", verified = "2026-11-30"),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the venue publishes no genre; a night of Arabic hits is Arab-Pop, and every other music night takes the house's Afrobeats, Latin",
            verified = "2026-12-23"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "no event names an organizer", verified = "2026-11-30"),
        houseGenre = "Afrobeats, Latin"
    )
