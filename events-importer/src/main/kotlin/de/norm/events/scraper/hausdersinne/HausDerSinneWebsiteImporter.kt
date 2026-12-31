package de.norm.events.scraper.hausdersinne

import de.norm.events.scraper.AbstractTecImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Haus der Sinne, the culture stage on Ystader Straße, over the house's **The Events Calendar** REST API
 * (`/wp-json/tribe/events/v1/events`).
 *
 * The whole programme fills one page of fifty today, about ten weeks ahead. The walk follows the plugin's `next_rest_url`
 * cursor, and [MAX_PAGES] bounds it. The API sends no validators, and upserts are idempotent by `sourceId`.
 *
 * @see HausDerSinneApiScraper for the field mapping and the scope rules.
 * @see <a href="https://hausdersinne-berlin.de/events/">Haus der Sinne programme</a>
 */
@Component
class HausDerSinneWebsiteImporter(
    apiClient: ApiClient
) : AbstractTecImporter(apiClient, "Haus der Sinne", HausDerSinneApiScraper()::scrapePage, MAX_PAGES) {
    override val eventSource: EventSource = EventSource.HAUS_DER_SINNE

    private companion object {
        /** Safety bound on the cursor walk; the programme fills one page today. */
        const val MAX_PAGES = 5
    }
}

val HAUS_DER_SINNE_LIMITATIONS =
    VenueLimitations(
        EventSource.HAUS_DER_SINNE,
        AcceptedLimitation(LimitedAspect.ARTISTS, "the monthly open mic names no act", verified = "2026-12-31"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the api carries one start time per event and no doors time", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.GENRE, "the house files its nights by format, and tango is the only style it names", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the house sells at the door and through one shop page, with no link per event", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.END_DATE, "an exhibition is listed by its vernissage evening, without the day it closes", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the api names no organizer, and a visiting series is named only in the prose", verified = "2026-12-29")
    )
