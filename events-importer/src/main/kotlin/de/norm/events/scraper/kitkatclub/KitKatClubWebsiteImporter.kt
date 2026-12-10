package de.norm.events.scraper.kitkatclub

import de.norm.events.common.BERLIN
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.elfsight.OCCURRENCE_HORIZON_WEEKS
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Clock
import java.time.LocalDate

/**
 * Website importer for KitKatClub's event calendar. The configured URL is the calendar's own data source,
 * `Community/Eventkalender/api/events.php`, which `embed/kalender.js` reads; `Events.html` renders it with JavaScript.
 * One request asks for the nights from today over [OCCURRENCE_HORIZON_WEEKS], because the calendar repeats each weekly
 * series far ahead. No conditional request: the API sends no validators.
 *
 * @see KitKatClubApiScraper for the fields.
 * @see <a href="https://kitkatclub.org/Community/Eventkalender/Events.html">KitKatClub event calendar</a>
 */
@Component
class KitKatClubWebsiteImporter(
    private val apiClient: ApiClient,
    private val clock: Clock = Clock.system(BERLIN)
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.KITKATCLUB

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val today = LocalDate.now(clock)
        val json = apiClient.fetchJson("$url?from=$today&to=${today.plusWeeks(OCCURRENCE_HORIZON_WEEKS)}")
        val events = KitKatClubApiScraper().scrape(json, URI.create(url).resolve(CALENDAR_PAGE).toString())
        logger.info { "Scraped ${events.size} event(s) from KitKatClub" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }

    private companion object {
        /** The page that renders the API, relative to it. */
        const val CALENDAR_PAGE = "../Events.html"
    }
}

val KITKATCLUB_LIMITATIONS =
    VenueLimitations(
        EventSource.KITKATCLUB,
        AcceptedLimitation(
            LimitedAspect.PER_EVENT_PAGE,
            "every night points at its month in the calendar, which has no page per night",
            verified = "2026-12-01"
        ),
        AcceptedLimitation(
            LimitedAspect.DOORS_TIME,
            "the calendar gives one opening time per night; only the weekend notes add a start after a warm-up",
            verified = "2026-12-01"
        ),
        AcceptedLimitation(LimitedAspect.PRICE, "the club prints no admission and refers to each night's organiser", verified = "2026-12-01"),
        AcceptedLimitation(LimitedAspect.IMAGE, "the calendar carries no flyer", verified = "2026-12-01"),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the calendar names each series but rarely the collective behind it; a title that marks its host is read, and so is a w/: line over the floors",
            verified = "2026-12-06",
            issue = 5080
        ),
        AcceptedLimitation(LimitedAspect.TICKET_URL, "a night links tickets only where its notes carry a Resident Advisor URL", verified = "2026-12-01"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the calendar lists each weekly series a year ahead with only its title and hours; the line-up is added a few weeks before, " +
                "and the tango night bills none",
            verified = "2026-12-10"
        ),
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a night listed ahead carries no notes, motto or dress code until the series fills them in",
            verified = "2026-12-10"
        ),
        houseGenre = "Techno, House"
    )
