package de.norm.events.scraper.scala

import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.VenueLimitations
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

/**
 * Website importer for the Scala Kulturpalast in Werder (Havel), a cinema with a stage programme. Its site is a Cineamo
 * Next.js app that renders from Cineamo's public REST API, so the importer reads the API, not the page's payload. The
 * configured URL is the cinema's API base, `https://api.cineamo.com/cinemas/1329/`. One request reads every future
 * showing, and one the cinema's contents, which hold each show's text and poster ([ScalaApiScraper]). The API sends no
 * validators.
 *
 * @see <a href="https://www.scala-werder.de/de/programm">Scala Kulturpalast Programm</a>
 */
@Component
class ScalaWebsiteImporter(
    private val apiClient: ApiClient
) : EventImporter {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.SCALA
    override val listsWholeProgramme: Boolean = true

    override suspend fun importEvents(
        url: String,
        etag: String?,
        lastModified: String?
    ): ImportResult {
        val base = url.trimEnd('/')
        val showings = apiClient.fetchJson("$base/showings-future?perPage=$PAGE_SIZE")
        val contents = apiClient.fetchJson("$base/contents?perPage=$PAGE_SIZE")
        val events = ScalaApiScraper().scrape(showings, contents)
        logger.info { "Scraped ${events.size} event(s) from Scala Kulturpalast" }
        return ImportResult.Success(events = events, etag = null, lastModified = null)
    }

    private companion object {
        /** Above the cinema's roughly 50 showings and 25 contents, films included. */
        const val PAGE_SIZE = 100
    }
}

val SCALA_LIMITATIONS =
    VenueLimitations(
        EventSource.SCALA,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "a showing has one start time", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.END_TIME, "the API's end time is empty on every stage show", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.PRICE, "the API's price fields are empty; prices are only in the kinoheld shop", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.GENRE, "the showing tags name the house's series, not a music style", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.SOLD_OUT, "the API carries no sold-out flag", verified = "2026-12-18"),
        AcceptedLimitation(LimitedAspect.EVENT_TYPE, "the API has no category; a title without a format word stays other", verified = "2026-12-18"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "the act is read from the title's head; a poetry slam names its poets only in the text",
            verified = "2026-12-18"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the API names no organiser", verified = "2026-12-18")
    )
