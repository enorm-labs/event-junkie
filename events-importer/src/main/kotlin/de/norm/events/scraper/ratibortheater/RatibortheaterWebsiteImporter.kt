package de.norm.events.scraper.ratibortheater

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.blankToNull
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for the Ratibortheater, a Kirby CMS site. The Spielplan (`/spielplan`) is one
 * page with every performance announced, about five months ahead. A show that links its own page
 * (`/shows/<slug>`) has its photo there, so each such page is read once. The rows of a one-off show
 * share the Spielplan as their page, so it is read a second time, and its header photo is not used. The English Spielplan repeats the
 * German text. The site answers `robots.txt` with its 404 page.
 *
 * @see RatibortheaterSpielplanScraper for the listing.
 * @see <a href="https://www.ratibortheater.de/spielplan">Ratibortheater Spielplan</a>
 */
@Component
class RatibortheaterWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Ratibortheater", RatibortheaterSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.RATIBORTHEATER

    override val listsWholeProgramme: Boolean = true

    override val sharedPages: SharedPages<ShowPhoto> =
        SharedPages(::showPhoto, ShowPhoto::applyTo)

    /** The Spielplan has a header photo of its own, which is not the show's. */
    private fun showPhoto(document: Document): ShowPhoto =
        ShowPhoto(
            document
                .takeIf { "/shows/" in it.location() }
                ?.selectFirst("figure.show-photo img[src]")
                ?.absUrl("src")
                .blankToNull()
        )
}

/** The photo of a show page. A one-off show links the Spielplan itself, read once more, where no photo is found. */
class ShowPhoto(
    private val url: String?
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent = url?.let { event.copy(imageUrl = it) } ?: event
}

val RATIBORTHEATER_LIMITATIONS =
    VenueLimitations(
        EventSource.RATIBORTHEATER,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the text gives a running time in words, not an end", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PRICE, "the programme prints no price, only the shop does", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.IMAGE, "a one-off show links no page of its own, and the listing has no picture", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "an improv evening names the ensemble, not the players", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.GENRE, "every show is improv theatre, and the site names no other genre", verified = "2026-12-21"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the ensemble Die Gorillas runs the house and presents its own shows", verified = "2026-12-21")
    )
