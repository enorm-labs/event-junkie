package de.norm.events.scraper.fabrikpotsdam

import de.norm.events.event.EventType
import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventPageReader
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseExhibitionRuns
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.lastPathSegment
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

private val logger = KotlinLogging.logger {}

/**
 * Website importer for fabrik Potsdam, a Laravel site that serves English unless a session asks for
 * German. The Spielplan runs a year ahead over about ten pages, walked by their `next` link.
 *
 * An exhibition is listed once per open day and room. After the walk, its days fold into one run
 * per room, because a run spans several pages. Each remaining row then reads its event page for
 * the text, the picture, the prices, the genre and, where the listing names none, the room. A row
 * the page places at another house, such as the Waschhaus next door, is dropped there.
 *
 * @see FabrikPotsdamSpielplanScraper for a listing page.
 * @see FabrikPotsdamEventPageScraper for the event page.
 * @see <a href="https://www.fabrikpotsdam.de/spielplan">fabrik Potsdam Spielplan</a>
 */
@Component
class FabrikPotsdamWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "fabrik Potsdam", FabrikPotsdamSpielplanScraper()::scrape) {
    override val eventSource: EventSource = EventSource.FABRIK_POTSDAM
    override val listsWholeProgramme: Boolean = true
    override val maxListingPages: Int = 20

    private val eventPageScraper = FabrikPotsdamEventPageScraper()

    override val eventPageReader = EventPageReader({ _, document -> eventPageScraper.scrape(document) }, ::withEventPage)

    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.EVENT_TYPE, ScrapedField.PRICES)

    override fun nextListingPage(
        document: Document,
        url: String
    ): String? =
        document
            .select("a.btn[href*=\"page=\"]")
            .firstOrNull { NEXT.matches(it.text()) }
            ?.absUrl("href")
            ?.blankToNull()

    override suspend fun afterListing(
        events: List<ScrapedEvent>,
        document: Document,
        url: String
    ): List<ScrapedEvent> = events.collapseExhibitionRuns(::exhibitionRunId)

    private companion object {
        val NEXT = Regex("""\s*(?:next|weiter)\s*""", RegexOption.IGNORE_CASE)
    }
}

/** One run per production and room: the exhibition in the café is not the one in the gallery. */
internal fun exhibitionRunId(event: ScrapedEvent): String {
    val room = event.room?.let(SlugGenerator::slugify)?.blankToNull()
    return "${EventSource.FABRIK_POTSDAM.sourceIdPrefix}${lastPathSegment(event.sourceUrl)}${room?.let { "-$it" }.orEmpty()}"
}

/** [listed] with what its event page adds, or null when the page places the date at another house. */
internal fun withEventPage(
    listed: ScrapedEvent,
    page: FabrikPotsdamEventPage
): ScrapedEvent? {
    val room = listed.room ?: listed.startTime?.let { page.rooms[listed.eventDate.atTime(it)] }
    if (room != null && isElsewhere(room)) {
        logger.info { "Dropping fabrik Potsdam date ${listed.sourceId}: it plays at another house ($room)" }
        return null
    }
    return listed
        .copy(
            room = room,
            eventType = listed.eventType ?: page.genre?.let(::fabrikEventType) ?: EventType.SHOW.name,
            description = page.description,
            imageUrl = page.imageUrl ?: listed.imageUrl,
            pricePresale = page.pricePresale,
            priceBoxOffice = page.priceBoxOffice,
            free = listed.free || page.free
        ).forChildrenIf(childrensPhrase(listed.title, page.genre))
}

val FABRIK_POTSDAM_LIMITATIONS =
    VenueLimitations(
        EventSource.FABRIK_POTSDAM,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per date", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names a format such as dance or performance, not a style", verified = "2026-12-14"),
        AcceptedLimitation(
            LimitedAspect.ARTISTS,
            "a date names its dance company or choreographer, not acts to bill",
            verified = "2026-12-14"
        ),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents its own programme", verified = "2026-12-14")
    )
