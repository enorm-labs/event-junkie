package de.norm.events.scraper.stadtklubhaushennigsdorf

import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * The Stadtklubhaus Hennigsdorf, from the town's event calendar on hennigsdorf.de (iKISS CMS, ISO-8859-15). The source URL
 * filters the calendar to the venue (`vo=ID:1101.193.1`); the list is one page, the year ahead. The list gives the title, the
 * date and a teaser; each event's page adds the clock times, the prices, the Reservix link and the doors line.
 */
@Component
class StadtklubhausHennigsdorfWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(
        htmlFetcher,
        StadtklubhausHennigsdorfListingScraper()::scrape,
        StadtklubhausHennigsdorfEventPageScraper()::scrape
    ) {
    override val eventSource: EventSource = EventSource.STADTKLUBHAUS_HENNIGSDORF
    override val listsWholeProgramme: Boolean = true

    /** The list's teaser is the page's first sentence; the page has the whole text. */
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.DESCRIPTION)
}

val STADTKLUBHAUS_HENNIGSDORF_LIMITATIONS =
    VenueLimitations(
        EventSource.STADTKLUBHAUS_HENNIGSDORF,
        AcceptedLimitation(LimitedAspect.ARTISTS, "the calendar names a show by its title and its performers only in prose", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.GENRE, "the calendar names no style", verified = "2026-12-17"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the house presents most nights itself and names a guest producer only in a `Veranstalter:` line",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the ticket status sits in the outside ticket shop", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.CANCELLATION, "the calendar has no status field, so a cancelled event can only disappear", verified = "2026-12-17"),
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "the monthly Tanztee sells only at the box office, and the New Year's party only in direct sale",
            verified = "2026-12-29"
        )
    )
