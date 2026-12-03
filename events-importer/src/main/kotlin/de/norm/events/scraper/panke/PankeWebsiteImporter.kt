package de.norm.events.scraper.panke

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.springframework.stereotype.Component

/**
 * Website importer for Panke Culture, the club, café and gallery on the Panke in Wedding.
 *
 * The whole programme renders on one WordPress page with no per-event pages, so one request
 * per cycle: [HtmlFetcher] fetches `/programme/` conditionally (ETag / Last-Modified),
 * [PankeProgrammePageScraper] parses the **UPCOMING EVENTS** list.
 *
 * Nothing scrapable was published until 2026 — the programme lived on social media and in a
 * newsletter, which is why it sat in the Blocked list until the 3 August 2026 re-check.
 *
 * @see PankeProgrammePageScraper for the HTML parsing logic.
 * @see <a href="https://www.pankeculture.com/programme/">Panke Culture programme</a>
 */
@Component
class PankeWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Panke Culture", PankeProgrammePageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.PANKE
    override val listsWholeProgramme: Boolean = true
}

val PANKE_LIMITATIONS =
    VenueLimitations(
        EventSource.PANKE,
        AcceptedLimitation(
            LimitedAspect.TICKET_URL,
            "an upcoming night's post names no shop, and the nights sell on Resident Advisor or at the door",
            verified = "2026-11-15"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "acts in free prose are not read; a Resident Advisor link, a `feat.`, `with`, tagged `+` or tour title, or a presenter line bills them",
            verified = "2026-12-03"
        ),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "the venue expands each event's full text inline and publishes no page per event",
            verified = "2026-08-25"
        ),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "no category is published and titles name a series; a format word, a Resident Advisor lineup, a presenter line or a late start types an event",
            verified = "2026-11-01"
        ),
        AcceptedLimitation(
            LimitedAspect.DOORS_TIME,
            "only an event whose body prints a `Doors … · Concert …` line states two clocks; for the rest the venue publishes one and calls it the start",
            verified = "2026-09-23"
        ),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the venue publishes no genre field; the style is only in the text, or in a title's `[style]` tag",
            verified = "2026-11-01"
        ),
        AcceptedLimitation(
            LimitedAspect.IMAGE,
            "a night without a poster renders an empty background image on the programme",
            verified = "2026-11-17"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "most nights print no figure and sell on Resident Advisor; a figure in a sentence, with no label opening its line, is prose",
            verified = "2026-10-13"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "a collective is named only in the title, and read only where the title marks its host: hosted by, presents, invites, meets",
            verified = "2026-11-15",
            issue = 5080
        )
    )
