package de.norm.events.scraper.berlinerfestspiele

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractFanOutImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.collapseExhibitionRuns
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Clock
import java.time.LocalDate

/**
 * Website importer for the Haus der Berliner Festspiele, a Next.js front end on Magnolia. `robots.txt` disallows the CMS
 * API (every path under `/.rest/`), so the HTML pages are read. `sitemap.xml` names one child sitemap per festival; each lists every page
 * the festival ever had, so only the event pages of this year and the next are fetched, one each.
 *
 * A festival plays in rooms all over the city (MaerzMusik 2026 opened at MaHalla, Theatertreffen guests play at the
 * Deutsches Theater). The scraper keeps only the Haus's own stages, so an event elsewhere comes from that room's source
 * or not at all. The festival link comes from the festival rows' match terms, not from here.
 *
 * @see BerlinerFestspieleEventPageScraper for the field mapping.
 * @see <a href="https://www.berlinerfestspiele.de/">Berliner Festspiele</a>
 */
@Component
class BerlinerFestspieleWebsiteImporter(
    private val htmlFetcher: HtmlFetcher,
    /** Sets the first programme year read. Defaults to the system clock; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) : AbstractFanOutImporter<BerlinerFestspieleEventPage>() {
    override val eventSource: EventSource = EventSource.BERLINER_FESTSPIELE
    override val listsWholeProgramme: Boolean = true

    private val scraper = BerlinerFestspieleEventPageScraper()

    override val noInputReadMessage: String = "Every Berliner Festspiele event page failed"

    // A section sitemap that fails throws, so the run fails whole rather than leave that festival's events stale.
    override suspend fun inputs(url: String): List<BerlinerFestspieleEventPage> {
        val index = htmlFetcher.fetchHtml(URI.create(url).resolve(SITEMAP_PATH).toString())
        val firstYear = LocalDate.now(clock).year
        return BerlinerFestspieleSitemap.sectionSitemaps(index).flatMap { (section, sitemapUrl) ->
            BerlinerFestspieleSitemap.eventPages(htmlFetcher.fetchHtml(sitemapUrl), section, firstYear)
        }
    }

    override suspend fun read(input: BerlinerFestspieleEventPage): List<ScrapedEvent> = scraper.scrape(htmlFetcher.fetchDocument(input.url), input)

    override fun failure(input: BerlinerFestspieleEventPage): String = "Failed to read the Berliner Festspiele event page ${input.url}, skipping it"

    /** An installation lists each open slot as a performance; its days fold into one run per page. */
    override fun combine(events: List<ScrapedEvent>): List<ScrapedEvent> =
        events.distinctBy { it.sourceId }.collapseExhibitionRuns { "${EventSource.BERLINER_FESTSPIELE.sourceIdPrefix}${it.sourceUrl.substringAfterLast('/')}" }

    override fun doneLine(
        events: Int,
        inputs: Int
    ): String = "Scraped $events Berliner Festspiele performance(s) at the Haus from $inputs event page(s)"

    private companion object {
        const val SITEMAP_PATH = "/sitemap.xml"
    }
}

val BERLINER_FESTSPIELE_LIMITATIONS =
    VenueLimitations(
        EventSource.BERLINER_FESTSPIELE,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance and no doors time", verified = "2026-12-26"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names a format such as Konzert or Gespräch, never a genre", verified = "2026-12-26"),
        AcceptedLimitation(
            LimitedAspect.SOLD_OUT,
            "the site shows availability only in the box-office shop, after the ticket button",
            verified = "2026-12-26"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the Berliner Festspiele present every festival themselves; a partner is named only in prose",
            verified = "2026-12-26"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the performing-arts productions name a company or a director only in the prose, and bill no acts",
            verified = "2026-12-29"
        )
    )
