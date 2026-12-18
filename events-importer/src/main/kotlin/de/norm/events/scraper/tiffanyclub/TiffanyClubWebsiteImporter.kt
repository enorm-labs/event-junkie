package de.norm.events.scraper.tiffanyclub

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for Tiffany Club, a WordPress and Elementor site.
 *
 * `/upcoming-events/` lists the whole programme, months ahead, and supplies every field but the
 * blurb ([TiffanyClubOverviewPageScraper]). Each night's `/event/<slug>/` page adds that blurb
 * ([TiffanyClubDetailPageScraper]), and the decades a `Musik:` line in it names become the genre. A party bills the DJs
 * the blurb names under a heading.
 * A failed or blurb-less page keeps the listing row, flagged `detailUnavailable` so the upsert keeps
 * the stored description (see #2425). The WordPress `event` REST type carries the title and
 * nothing else, so the HTML is the source.
 *
 * @see <a href="https://tiffany-berlin.de/upcoming-events/">Tiffany Club upcoming events</a>
 */
@Component
class TiffanyClubWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the Tiffany Club listing", TiffanyClubOverviewPageScraper(clock)::scrape) {
    override val eventSource: EventSource = EventSource.TIFFANY_CLUB
    override val listsWholeProgramme: Boolean = true

    private val detailPageScraper = TiffanyClubDetailPageScraper()

    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = ::addDescription
    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.ARTISTS)

    private fun addDescription(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? =
        detailPageScraper.scrapeDescription(document)?.let { text ->
            event.copy(
                description = text,
                genre = detailPageScraper.musicGenre(text),
                artists = if (event.eventType == EventType.PARTY.name) detailPageScraper.djs(text) else event.artists
            )
        }
}

val TIFFANY_CLUB_LIMITATIONS =
    VenueLimitations(
        EventSource.TIFFANY_CLUB,
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the comedy nights bill a brand and an unnamed mix of comedians, and most parties name no DJ",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the site names no category; the type is read from the title and defaults to a party",
            verified = "2026-10-01"
        ),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site prints one start time per night", verified = "2026-10-01"),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "most nights name no style; a few name one in the second line, which the genre vocabulary reads",
            verified = "2026-12-01"
        ),
        AcceptedLimitation(LimitedAspect.PRICE, "the site prints no ticket price, only a guest-list discount inside a form", verified = "2026-10-01"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the site credits no promoter beside the night's name", verified = "2026-10-01"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the site states no ticket status", verified = "2026-10-01"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the site has no cancelled marker for a night", verified = "2026-10-01")
    )
