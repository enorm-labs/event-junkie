package de.norm.events.scraper.theaterjaro

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SharedPages
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Theater JARO, a ProcessWire site. The Spielplan (`/spielplan/`) is one page with every
 * performance of the season, about four months ahead. The performances of a play share its page (`/stuecke/<slug>/`),
 * which is read once for the subtitle, the text, the photo and the running time.
 *
 * The 10:30 performances are for Kita groups and school classes, and they are kept: EVENT_SCOPE.md §3.5 marks
 * them `for-children` like the afternoons.
 *
 * @see TheaterJaroSpielplanScraper for the listing.
 * @see TheaterJaroPlayPage for the play pages.
 */
@Component
class TheaterJaroWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Theater JARO", TheaterJaroSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.THEATER_JARO

    override val listsWholeProgramme: Boolean = true

    override val sharedPages: SharedPages<TheaterJaroPlayPage> =
        SharedPages(
            TheaterJaroPlayPage::parse,
            TheaterJaroPlayPage::applyTo,
            pageOwns = setOf(ScrapedField.SUBTITLE, ScrapedField.DESCRIPTION, ScrapedField.IMAGE)
        )
}

val THEATER_JARO_LIMITATIONS =
    VenueLimitations(
        EventSource.THEATER_JARO,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per performance", verified = "2026-12-24"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "the programme prints no price; the tickets page gives one price list for the whole house",
            verified = "2026-12-24"
        ),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a morning performance often links no shop, because groups reserve by e-mail", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the programme marks no performance as sold out", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "the house ensemble plays every show and the site names no cast per performance", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.GENRE, "every show is children's theatre, and the site names no other genre", verified = "2026-12-24"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents its own repertoire", verified = "2026-12-24")
    )
