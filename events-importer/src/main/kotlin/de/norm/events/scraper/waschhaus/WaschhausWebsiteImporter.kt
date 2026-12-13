package de.norm.events.scraper.waschhaus

import de.norm.events.scraper.AbstractJsonApiImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.JsonEventPages
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Website importer for the Waschhaus Potsdam, an Odoo site. The `/veranstaltungen` page renders its list in the
 * browser from the JSON-RPC route `/theme_prime_waschhaus/events`, which answers only a POST and at most 120 events
 * a call. So the importer posts one page of [PAGE_SIZE] after another while the response says `has_more`, up to
 * [MAX_PAGES]. Each event's own page adds its text and prices, and a failed page keeps the row as the list built it.
 *
 * @see WaschhausApiScraper for the list.
 * @see WaschhausEventPageScraper for the event pages.
 * @see <a href="https://www.waschhaus.de/veranstaltungen">Waschhaus events</a>
 */
@Component
class WaschhausWebsiteImporter(
    apiClient: ApiClient,
    htmlFetcher: HtmlFetcher
) : AbstractJsonApiImporter(apiClient, "Waschhaus", { body, _ -> WaschhausApiScraper().scrape(body) }) {
    override val eventSource: EventSource = EventSource.WASCHHAUS
    override val listsWholeProgramme: Boolean = true

    private val eventPageScraper = WaschhausEventPageScraper()
    override val eventPages: JsonEventPages =
        JsonEventPages(htmlFetcher::fetchDocument, owns = setOf(ScrapedField.DESCRIPTION, ScrapedField.PRICES)) { event, document ->
            eventPageScraper.enrich(event, document)
        }

    override suspend fun fetchBodies(url: String): List<String> {
        val endpoint = URI(url).resolve(EVENTS_PATH).toString()
        val bodies = mutableListOf<String>()
        var offset: Int? = 0
        while (offset != null && bodies.size < MAX_PAGES) {
            val body = apiClient.postJson(endpoint, requestBody(offset))
            bodies += body
            offset = waschhausNextOffset(body)
        }
        return bodies
    }

    private companion object {
        const val EVENTS_PATH = "/theme_prime_waschhaus/events"
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 5

        fun requestBody(offset: Int): String =
            """{"jsonrpc":"2.0","method":"call","params":{"offset":$offset,"limit":$PAGE_SIZE,"type_ids":[],""" +
                """"search":null,"month":null,"show_done":false,"load_filters":false},"id":1}"""
    }
}

val WASCHHAUS_LIMITATIONS =
    VenueLimitations(
        EventSource.WASCHHAUS,
        AcceptedLimitation(
            LimitedAspect.END_TIME,
            "the list fills an end for every night, also where the event page shows none, so only a run over several days keeps it",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the categories name formats, not styles", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "an outside organiser is named only in the prose, except Wunderlich Music, whose logo the presenter credit links",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a party names its DJs only in the prose, and a family or interactive format often names no act",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a night that sells through an outside shop prints no figure, and a sold-out night drops its price",
            verified = "2026-12-13"
        )
    )
