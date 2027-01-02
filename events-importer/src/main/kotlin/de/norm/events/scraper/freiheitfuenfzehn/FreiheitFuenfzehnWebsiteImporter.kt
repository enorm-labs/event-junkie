package de.norm.events.scraper.freiheitfuenfzehn

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.SecondLanguagePage
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for freiheit fünfzehn, a Kirby site that renders everything on the server.
 *
 * `/kulturwelt` lists the whole programme on one page, up to ten months ahead ([FreiheitFuenfzehnOverviewPageScraper]).
 * Each night's own page adds the text, the status and the DJs ([FreiheitFuenfzehnDetailPageScraper]). Its JSON-LD repeats the
 * listing's fields without the doors time, so only the status and the availability are read from it. The Markdown twin
 * of each page (`/kulturwelt.md`) holds less than the HTML.
 *
 * Most nights have an English page, which the German one names by `hreflang`. Its text becomes the second language.
 *
 * A failed page keeps the listing row, and the upsert keeps the stored text.
 *
 * @see <a href="https://freiheit15.com/kulturwelt">freiheit fünfzehn programme</a>
 */
@Component
class FreiheitFuenfzehnWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "the freiheit fünfzehn programme", FreiheitFuenfzehnOverviewPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.FREIHEIT_FUENFZEHN
    override val listsWholeProgramme: Boolean = true

    private val detailPageScraper = FreiheitFuenfzehnDetailPageScraper()

    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = detailPageScraper::enrich
    override val eventPageSecondLanguage = SecondLanguagePage("en", detailPageScraper::scrapeEnglishDescription)
    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.EVENT_TYPE, ScrapedField.ARTISTS, ScrapedField.GENRE)
}

val FREIHEIT_FUENFZEHN_LIMITATIONS =
    VenueLimitations(
        EventSource.FREIHEIT_FUENFZEHN,
        AcceptedLimitation(LimitedAspect.SUBTITLE, "most nights have a title only", verified = "2027-01-01"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the site names no category; the type is read from the title, the text and the kind of page",
            verified = "2027-01-01"
        ),
        AcceptedLimitation(LimitedAspect.ARTISTS, "most parties name no DJ, and a slam only its hosts", verified = "2027-01-02"),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "the site has no style field; the style is read from the title and the text, which some nights leave open",
            verified = "2027-01-02"
        ),
        AcceptedLimitation(LimitedAspect.END_TIME, "the site states an end only in the prose of a few nights", verified = "2027-01-01"),
        AcceptedLimitation(LimitedAspect.PRICE, "the Oktoberfest nights print no price and point to their own site", verified = "2027-01-01"),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "the quiz sells at the door, and a night far ahead has no shop link yet", verified = "2027-01-01"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the site credits no promoter", verified = "2027-01-01")
    )
