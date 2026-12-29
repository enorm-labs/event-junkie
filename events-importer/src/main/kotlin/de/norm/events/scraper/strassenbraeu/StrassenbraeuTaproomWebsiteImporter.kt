package de.norm.events.scraper.strassenbraeu

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractJsonApiImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.querySeparator
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for one [StrassenbraeuBar] of the Straßenbräu brewery, a Shopify shop.
 *
 * The programme is the shop's `upcoming-events` collection, read as `products.json` in one request
 * ([StrassenbraeuProductFeedScraper]). Every bar's source reads the same feed and keeps the products
 * whose text names its bar. The Elfsight calendar on `/pages/events` stopped at 31 August 2026, and
 * the rest of the programme is announced on Instagram, which we do not read.
 *
 * @see <a href="https://strassenbraeu.de/collections/upcoming-events">Straßenbräu Upcoming Events</a>
 */
open class StrassenbraeuBarImporter(
    apiClient: ApiClient,
    venueName: String,
    bar: StrassenbraeuBar,
    clock: Clock
) : AbstractJsonApiImporter(apiClient, venueName, StrassenbraeuProductFeedScraper(bar, clock)::scrape) {
    final override val eventSource: EventSource = bar.eventSource

    final override val listsWholeProgramme: Boolean = true

    final override fun requestUrl(url: String): String = "$url${url.querySeparator()}limit=$LIMIT"

    private companion object {
        /** Shopify's largest page; the collection holds a handful of products. */
        const val LIMIT = 250
    }
}

/** The brewery's first bar, at Ostkreuz, where it brewed until 2020. */
@Component
class StrassenbraeuTaproomWebsiteImporter(
    apiClient: ApiClient,
    clock: Clock = Clock.system(BERLIN)
) : StrassenbraeuBarImporter(apiClient, "Straßenbräu Taproom", StrassenbraeuBar.TAPROOM, clock)

/** What the shop withholds, the same at both bars. */
internal fun strassenbraeuLimitations(source: EventSource): VenueLimitations =
    VenueLimitations(
        source,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the shop prints one start time per event", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the shop files no category, so the title and the text type the event", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.GENRE, "the shop names no genre", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "the shop prints only its own price, never a door price", verified = "2026-12-29"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "the text names an act only after `Hosted by:`, if at all", verified = "2026-12-29")
    )

val STRASSENBRAEU_TAPROOM_LIMITATIONS = strassenbraeuLimitations(EventSource.STRASSENBRAEU_TAPROOM)
