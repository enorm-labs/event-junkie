package de.norm.events.scraper.bergwerk

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AbstractMonthPagesWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.GERMAN_MONTH_NAMES
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.YearMonth

/**
 * Importer for the Bergwerk-Club in Potsdam, a Jimdo site behind Cloudflare. Cloudflare refuses curl, and serves this
 * client from a home connection, but refuses it from the clusters' Hetzner addresses. So the source is seeded switched
 * off, and the venue's events come as Instagram drafts (ADR-048, #6512). `/veranstaltungen/` shows the current month
 * and links one page per month (`/januar-2027/`), past months included, so only the current month and later are read
 * ([BergwerkMonthPageScraper]). A night has no page of its own.
 */
@Component
class BergwerkWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** The month the past pages end before; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) : AbstractMonthPagesWebsiteImporter(htmlFetcher, "Bergwerk", MONTH_LINK_SELECTOR, BergwerkMonthPageScraper()::scrape) {
    override val eventSource: EventSource = EventSource.BERGWERK

    override fun monthPageUrls(
        entry: Document,
        url: String
    ): List<String> {
        val current = YearMonth.now(clock)
        return super.monthPageUrls(entry, url).filter { monthOf(it)?.let { month -> month >= current } ?: true }
    }

    private companion object {
        /** A month page's link, `/veranstaltungen/maerz-2026/`, in the site navigation. */
        const val MONTH_LINK_SELECTOR = "a:matchesAttr(href, ^(https://www\\.bergwerk-club\\.de)?/veranstaltungen/[a-z]+-\\d{4}/?$)"

        val MONTH_SLUG = Regex("""/([a-z]+)-(\d{4})/?$""")

        /** The month a page URL names, or null for a slug that is no German month: such a page is read. */
        fun monthOf(url: String): YearMonth? {
            val match = MONTH_SLUG.find(url) ?: return null
            val index = GERMAN_MONTH_NAMES.indexOfFirst { it.lowercase().replace("ä", "ae") == match.groupValues[1] }
            return if (index < 0) null else YearMonth.of(match.groupValues[2].toInt(), index + 1)
        }
    }
}

val BERGWERK_LIMITATIONS =
    VenueLimitations(
        EventSource.BERGWERK,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site prints one time per night, the opening", verified = "2026-12-13"),
        AcceptedLimitation(
            LimitedAspect.GENRE,
            "a night names its music only in the prose, mostly as all-time favourites or club sounds",
            verified = "2026-12-13"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the club runs its own nights and names no presenter", verified = "2026-12-13"),
        AcceptedLimitation(LimitedAspect.PRICE_PRESALE, "a ticketed night links the shop and prints no price", verified = "2026-12-13")
    )
