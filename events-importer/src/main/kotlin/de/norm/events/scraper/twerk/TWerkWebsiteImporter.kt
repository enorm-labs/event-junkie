package de.norm.events.scraper.twerk

import de.norm.events.common.BERLIN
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
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.MonthDay

private val logger = KotlinLogging.logger {}

/**
 * Website importer for T-Werk, the theatre workshop on the Schiffbauergasse in Potsdam. The front
 * page lists the whole programme. Each date then reads its production page for the text, the
 * picture, the prices and the house it plays at. A date at another house is dropped there: WOW,
 * the Winterzirkus variety show, plays in the Waschhaus Arena next door (#6580).
 *
 * @see TWerkProgrammScraper for the front page.
 * @see TWerkProductionPageScraper for a production page.
 * @see <a href="https://www.t-werk.de/">T-Werk</a>
 */
@Component
class TWerkWebsiteImporter(
    htmlFetcher: HtmlFetcher,
    /** Clock for the year the weekday decides; override in tests. */
    clock: Clock = Clock.system(BERLIN)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "T-Werk", TWerkProgrammScraper(clock).let { scraper -> { document, _ -> scraper.scrape(document) } }) {
    override val eventSource: EventSource = EventSource.T_WERK
    override val listsWholeProgramme: Boolean = true

    private val productionPageScraper = TWerkProductionPageScraper()

    override val eventPageReader = EventPageReader({ _, document -> productionPageScraper.scrape(document) }, ::withProduction)

    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.PRICES)
}

/** [listed] with what its production page adds, or null when the page places the date at another house. */
internal fun withProduction(
    listed: ScrapedEvent,
    production: TWerkProduction
): ScrapedEvent? {
    val house = listed.startTime?.let { production.houses[MonthDay.from(listed.eventDate) to it] }
    if (house != null && !HOUSE.containsMatchIn(house)) {
        logger.info { "Dropping T-Werk date ${listed.sourceId}: it plays at another house ($house)" }
        return null
    }
    return listed.copy(
        eventType = production.genre?.let(::tWerkEventType) ?: EventType.SHOW.name,
        description = production.description,
        imageUrl = production.imageUrl ?: listed.imageUrl,
        pricePresale = production.pricePresale,
        priceBoxOffice = production.priceBoxOffice
    )
}

/** The type the line under the title names; theatre, puppetry, circus and dance are shows. */
internal fun tWerkEventType(genre: String): String =
    when {
        CONCERT.containsMatchIn(genre) -> EventType.CONCERT.name
        READING.containsMatchIn(genre) -> EventType.READING.name
        else -> EventType.SHOW.name
    }

private val HOUSE = Regex("""^\s*T-Werk\b""", RegexOption.IGNORE_CASE)
private val CONCERT = Regex("""\bkonzert""", RegexOption.IGNORE_CASE)
private val READING = Regex("""\blesung\b""", RegexOption.IGNORE_CASE)

val T_WERK_LIMITATIONS =
    VenueLimitations(
        EventSource.T_WERK,
        AcceptedLimitation(LimitedAspect.DOORS_TIME, "the site states one start time per date", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.GENRE, "the site names a form such as puppetry or circus theatre, not a style", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.ARTISTS, "a date names its theatre company, not acts to bill", verified = "2026-12-14"),
        AcceptedLimitation(LimitedAspect.PROMOTERS, "the house presents its own and its guests' productions", verified = "2026-12-14")
    )
