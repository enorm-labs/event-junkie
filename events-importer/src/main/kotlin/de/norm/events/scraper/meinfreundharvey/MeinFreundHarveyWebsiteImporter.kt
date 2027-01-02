package de.norm.events.scraper.meinfreundharvey

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Website importer for Mein Freund Harvey, a Schöneberg bar whose static `/programm/` page lists
 * an undated weekly schedule: stand-up comedy on Wednesday, Friday and Saturday, jazz piano on
 * Thursday. [MeinFreundHarveyProgrammPageScraper] reads the shows, and each becomes one event a
 * week over [MeinFreundHarveyWeeklyShow.OCCURRENCE_WEEKS], the Havanna pattern.
 *
 * The page is fetched without validators: a 304 on an unedited page would freeze the rolling
 * horizon, so `etag` and `lastModified` are ignored and no cache headers are returned.
 */
@Component
class MeinFreundHarveyWebsiteImporter(
    private val htmlFetcher: HtmlFetcher,
    /** Clock anchoring the rolling occurrence horizon; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.MEIN_FREUND_HARVEY

    private val scraper = MeinFreundHarveyProgrammPageScraper()

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val shows = scraper.scrape(htmlFetcher.fetchDocument(url), url)
        val events = shows.flatMap { it.toScrapedEvents(clock) }
        logger.info { "Generated ${events.size} Mein Freund Harvey event(s) from ${shows.size} weekly show(s)" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }
}

val MEIN_FREUND_HARVEY_LIMITATIONS =
    VenueLimitations(
        EventSource.MEIN_FREUND_HARVEY,
        AcceptedLimitation(
            LimitedAspect.EVENT_DATE,
            "the venue publishes no dated programme: each show carries only a weekday, so occurrences are generated from the weekly schedule",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(
            LimitedAspect.CANCELLATION,
            "the weekly schedule announces no skipped week or holiday closure",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(LimitedAspect.PER_EVENT_PAGE, "the programme is one weekly list with no page per show", verified = "2027-01-02"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a comedy show names only its host, never the changing guests, and the jazz night names no pianist",
            verified = "2026-12-17"
        ),
        AcceptedLimitation(LimitedAspect.GENRE, "a comedy show is billed as English stand-up and names no musical style", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.DESCRIPTION, "a show has a one-line format and no text of its own", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the programme page shows no picture", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.PRICE, "comedy prices are only in the external ticket shops", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the page gives one start time per show", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the page carries no sold-out badge", verified = "2026-12-17"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the page names a host for each show, not a presenting promoter", verified = "2026-12-17")
    )
