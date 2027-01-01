package de.norm.events.scraper.zurklappe

import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.artistProfileLinks
import de.norm.events.scraper.flightStringOrNull
import de.norm.events.scraper.jsonArrayAt
import de.norm.events.scraper.nextFlightPayload
import de.norm.events.scraper.splitBackToBack
import de.norm.events.scraper.stringOrNull
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode

private const val DJS_KEY = "djs"

/**
 * Pure parser for the DJs' own profile links on a night's page, which the programme leaves empty (#7804). The first `djs`
 * array of the flight payload is the night's line-up; the cards of other nights below it carry one each.
 */
class ZurKlappeEventPageScraper {
    /**
     * [event] with the links the page gives each act it bills, or null when the page holds no line-up. Nothing else comes from
     * the page. A `b2b` slot is split here, because the import boundary drops the links of a slot that it splits itself.
     */
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val djs = jsonArrayAt(nextFlightPayload(document), DJS_KEY) ?: return null
        val urlsByAct =
            SCRAPER_JSON
                .readTree(djs)
                .flatMap(::actUrls)
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, urls) -> urls.flatten() }
        return event.copy(artists = event.artists.flatMap { splitBackToBack(it) }.map { it.withLinks(urlsByAct) })
    }

    private fun ScrapedArtist.withLinks(urlsByAct: Map<String, List<String>>): ScrapedArtist =
        copy(links = artistProfileLinks(urlsByAct[actKey(name)].orEmpty()))

    /** Each act of one slot with its URLs. The slot's own `links` name no act, so they count only where one act plays. */
    private fun actUrls(slot: JsonNode): List<Pair<String, List<String>>> {
        val acts = slot.path("acts").toList()
        val slotUrls = if (acts.size == 1) slot.path("links").mapNotNull { it.stringOrNull("url") } else emptyList()
        return acts.mapNotNull { act ->
            act.stringOrNull("name")?.let { name ->
                actKey(name) to listOfNotNull(act.flightStringOrNull("soundcloudUrl"), act.flightStringOrNull("spotifyUrl")) + slotUrls
            }
        }
    }

    private fun actKey(name: String): String = name.trim().lowercase()
}
