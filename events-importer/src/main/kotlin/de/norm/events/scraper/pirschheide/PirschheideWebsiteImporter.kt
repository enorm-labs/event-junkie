package de.norm.events.scraper.pirschheide

import de.norm.events.event.EventType
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Website importer for the Pirschheide, a Shopify shop whose products are the nights' tickets.
 *
 * `/pages/events` lists every night on sale in one page ([PirschheideListingPageScraper]). The shop's `products.json`
 * carries no date, because the theme keeps it in a metafield, so the rendered cards are read. That feed adds each night's
 * text, or the outside shop that sells it ([PirschheideProductFeedScraper]), in one request. A party night bills the DJs its
 * text names ([partyDjs]). The product pages are not
 * read: the shop answers our client there with HTTP 429 and `Retry-After: 60`, even for a first request. A failed feed
 * flags every row, and the upsert keeps the stored text.
 *
 * @see <a href="https://www.pirschheide.com/pages/events">Pirschheide Events</a>
 */
@Component
class PirschheideWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    private val apiClient: ApiClient
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Pirschheide", PirschheideListingPageScraper()::scrape) {
    private val logger = KotlinLogging.logger {}
    private val feedScraper = PirschheideProductFeedScraper()

    override val eventSource: EventSource = EventSource.PIRSCHHEIDE
    override val listsWholeProgramme: Boolean = true

    @Suppress("TooGenericExceptionCaught") // Intentional: a failed feed keeps the listing's rows, not the whole import
    override suspend fun afterListing(
        events: List<ScrapedEvent>,
        document: Document,
        url: String
    ): List<ScrapedEvent> {
        if (events.isEmpty()) return events
        val feedUrl = URI(url).resolve(FEED_PATH).toString()
        val products =
            try {
                feedScraper.scrape(apiClient.fetchJson(feedUrl))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.at(Level.WARN) {
                    message = "Pirschheide product feed failed, keeping the listing's rows"
                    cause = e
                    payload = mapOf(LogFields.URL to feedUrl)
                }
                return events.map { it.copy(detailUnavailable = true, detailPageOwns = setOf(ScrapedField.DESCRIPTION)) }
            }
        return events.map { event ->
            val product = products[event.sourceUrl.substringAfterLast('/')] ?: return@map event
            val description = product.description ?: event.description
            val djs = if (event.eventType == EventType.PARTY.name) event.artists.ifEmpty { partyDjs(description) } else event.artists
            event.copy(description = description, ticketUrl = product.ticketUrl ?: event.ticketUrl, artists = djs)
        }
    }

    private companion object {
        const val FEED_PATH = "/products.json?limit=250"
    }
}

val PIRSCHHEIDE_LIMITATIONS =
    VenueLimitations(
        EventSource.PIRSCHHEIDE,
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the site files no category, so the title types the night", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names no genre", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a party night names its DJ only in the running text, if at all; " +
                "a `DJ <name>` there is read only after `mit`, `Decks:` or `sorgt`, or opening a line",
            verified = "2026-12-19"
        ),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the shop prints only presale tiers, never the door price", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a night sold by an outside shop has no text in the house's shop, only a redirect",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the shop names the house as the vendor of every night: `Pirschheide Eventlocation`",
            verified = "2026-12-14"
        )
    )
