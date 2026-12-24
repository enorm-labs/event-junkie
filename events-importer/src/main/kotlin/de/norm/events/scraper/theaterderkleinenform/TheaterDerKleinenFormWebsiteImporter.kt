package de.norm.events.scraper.theaterderkleinenform

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for the Theater der kleinen Form, a hand-written site. The home page lists every performance of the
 * next months. The performances of a play share its page (`<play>_stueckbeschreibung.htm`), which is read once for the
 * subtitle, the text and the photo. A guest play that links only its company's site keeps the home page as its page.
 * The site has no `robots.txt`.
 *
 * @see TheaterDerKleinenFormHomePageScraper for the listing.
 * @see TheaterDerKleinenFormPlayPage for the play pages.
 */
@Component
class TheaterDerKleinenFormWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Theater der kleinen Form", TheaterDerKleinenFormHomePageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.THEATER_DER_KLEINEN_FORM

    override val listsWholeProgramme: Boolean = true

    override val sharedPages: SharedPages<TheaterDerKleinenFormPlayPage> =
        SharedPages(
            TheaterDerKleinenFormPlayPage::parse,
            ::applyPlayPage,
            pageOwns = setOf(ScrapedField.SUBTITLE, ScrapedField.DESCRIPTION, ScrapedField.IMAGE, ScrapedField.ARTISTS)
        )

    /** A row whose page is the home page itself, a guest play's, gets nothing from it. */
    private fun applyPlayPage(
        page: TheaterDerKleinenFormPlayPage,
        event: ScrapedEvent
    ): ScrapedEvent = if (event.sourceUrl.endsWith(STUECK_PAGE)) page.applyTo(event) else event

    private companion object {
        const val STUECK_PAGE = "_stueckbeschreibung.htm"
    }
}

val THEATER_DER_KLEINEN_FORM_LIMITATIONS =
    VenueLimitations(
        EventSource.THEATER_DER_KLEINEN_FORM,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site gives no running time per play, only about 45 minutes for all", verified = "2026-12-24"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the programme prints no price; the tickets page gives one price list for the whole house",
            verified = "2026-12-24"
        ),
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a guest play that links only its company's site has no text on the venue's own pages",
            verified = "2026-12-24"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a house play names its players only in the credits of its text; a guest company is billed only where a play page names it",
            verified = "2026-12-24"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "every show is puppet and object theatre for children, and the site names no genre", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents its own plays and its guests", verified = "2026-12-24")
    )
