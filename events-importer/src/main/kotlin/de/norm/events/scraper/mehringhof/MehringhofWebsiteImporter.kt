package de.norm.events.scraper.mehringhof

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.SpokenLanguage
import de.norm.events.scraper.AbstractTwoPageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.troupeNamedIn
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Website importer for the Mehringhof-Theater in Kreuzberg: the month tables on its IONOS site,
 * then each performance's ticket page for text, image, price and availability.
 *
 * `/programm/` is the current month; its menu links the following months' pages. Each page links
 * the others but not itself, so the walk follows the first menu link it has not read: October to
 * November to December, where the only link left points back. The theatre lists later months in
 * `robots.txt` as disallowed until it opens them.
 *
 * The listing keeps the title, the act and the date; the ticket page supplies the rest. A row that bills nobody is read
 * again with the ticket page's text, which can confirm its title as an act or list the cast, and a `GAST:` line adds the guest.
 *
 * A row whose title links the theatre's own `/altprogramm/<show>/` page instead of the shop has no
 * ticket page. `MehringhofProgrammPageScraper` reads only `a[href*=/produkte/]`, so such a row keeps
 * the programme page as its source and only the listing fields. The show page has price, text and
 * poster, but `robots.txt` disallows `/altprogramm/` and the importer obeys it (ADR-007), so it stays
 * unread (#3101).
 *
 * @see MehringhofProgrammPageScraper for the month table.
 * @see MehringhofTicketPageScraper for the ticket page.
 * @see <a href="https://www.mehringhoftheater.de/programm/">Mehringhof-Theater Programm</a>
 */
@Component
class MehringhofWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractTwoPageWebsiteImporter(htmlFetcher, MehringhofProgrammPageScraper()::scrape, MehringhofTicketPageScraper()::scrape) {
    /** The ticket page states the minute, which the programme mostly leaves out (#2505). */
    override val detailPageOwns: Set<ScrapedField> = setOf(ScrapedField.IMAGE, ScrapedField.START_TIME)

    override val eventSource: EventSource = EventSource.MEHRINGHOF

    override fun nextOverviewPage(
        document: Document,
        url: String
    ): String? = document.selectFirst(MONTH_LINK)?.absUrl("href")?.takeIf { it.isNotEmpty() }

    override fun fillGapsFromOverview(
        primary: ScrapedEvent,
        fallback: ScrapedEvent
    ): ScrapedEvent {
        val text = stripMarkupOrNull(primary.description)
        val billed = fallback.artists.ifEmpty { mehringhofActs(fallback.title, text) }.ifEmpty { troupeNamedIn(text) }
        return primary.withGapsFrom(fallback).copy(
            title = fallback.title,
            sourceId = fallback.sourceId,
            soldOut = primary.soldOut || fallback.soldOut,
            artists = billed + guests(text)
        )
    }

    /** `GAST: KINAN AL`, a line of its own (event 22812). */
    private fun guests(text: String?): List<ScrapedArtist> =
        GUEST.findAll(text.orEmpty()).map { ScrapedArtist(name = it.groupValues[1].trim(), role = ArtistRole.GUEST) }.toList()

    private companion object {
        val GUEST = Regex("""^GAST:\s*(\p{Lu}[\p{L}'’ -]+)$""", RegexOption.MULTILINE)

        /** Another month page in the menu: `a.level_2` under the programme entry, not the page itself. */
        const val MONTH_LINK = "a.level_2:not(.current)[href*=/programm/]"
    }
}

/**
 * German is the house language, stated by the theatre on https://www.mehringhoftheater.de/über-uns/:
 * "Wir versuchen als Veranstalter eine permanente Bestandsaufnahme des deutschsprachigen Kabaretts/Comedy
 * zu leisten" (#2584).
 */
val MEHRINGHOF_LIMITATIONS =
    VenueLimitations(
        EventSource.MEHRINGHOF,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the programme states one time per performance", verified = "2026-10-03"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the ticket shop gives every performance the same 6 a.m. end", verified = "2026-10-03"),
        AcceptedLimitation(
            LimitedAspect.EVENT_TYPE,
            "the programme names no format unless a title says Konzert or Liederabend; Kabarett, comedy and readings share one table",
            verified = "2027-01-02"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "the programme names no genre", verified = "2026-10-03"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the theatre presents every performance itself", verified = "2026-10-04"),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "a show linking the theatre's own page, not the shop, has its price only there, and robots.txt closes it",
            verified = "2026-10-13"
        ),
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a show linking the theatre's own page, not the shop, has its text only there, and robots.txt closes it",
            verified = "2026-10-13"
        ),
        AcceptedLimitation(
            LimitedAspect.IMAGE,
            "a show linking the theatre's own page, not the shop, has its poster only there, and robots.txt closes it",
            verified = "2026-10-13"
        ),
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "a show linking the theatre's own page, not the shop, points at the programme: robots.txt closes it",
            verified = "2026-10-13"
        ),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "most ensemble shows are billed by the title, and the prose names no cast in a form the importer reads",
            verified = "2027-01-02"
        ),
        houseLanguage = SpokenLanguage.GERMAN
    )
