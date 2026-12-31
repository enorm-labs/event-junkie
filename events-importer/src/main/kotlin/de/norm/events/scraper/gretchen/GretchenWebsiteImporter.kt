package de.norm.events.scraper.gretchen

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Website importer for Gretchen Berlin's hand-coded listing: all upcoming events on one
 * homepage (`/`) as `.gig` blocks, parsed via [GretchenOverviewPageScraper]. Only the description is
 * missing there, so each night's own page is read for it ([gretchenDescription], event 22303).
 *
 * The ticket shop is not on the page: the `TICKETS` button opens a popup that a form POST to
 * [TICKET_POPUP_PATH] fills. One POST per night reads it in [afterListing] ([parseTicketPopup]);
 * the popup's `list_id` is the night's `detail.php` id. A night whose popup fails or names no shop
 * keeps the Resident Advisor link the card carries.
 *
 * @see GretchenOverviewPageScraper for the HTML parsing logic.
 * @see <a href="https://www.gretchen-club.de/">Gretchen Berlin</a>
 */
@Component
class GretchenWebsiteImporter(
    private val htmlFetcher: HtmlFetcher
) : AbstractSinglePageWebsiteImporter(htmlFetcher, "Gretchen", GretchenOverviewPageScraper()::scrape) {
    private val logger = KotlinLogging.logger {}

    override val eventSource: EventSource = EventSource.GRETCHEN
    override val listsWholeProgramme: Boolean = true

    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.DESCRIPTION)

    /** A page without its `.gig_main` block is broken; one with the block and no text is a night without a description. */
    override val enrichFromEventPage: (ScrapedEvent, Document) -> ScrapedEvent? = { event, page ->
        page.selectFirst(GIG_MAIN)?.let { event.copy(description = gretchenDescription(it)) }
    }

    // Logged in afterListing, once the ticket links are known.
    override val listedLine: ((Int) -> String)? = null

    override suspend fun afterListing(
        events: List<ScrapedEvent>,
        document: Document,
        url: String
    ): List<ScrapedEvent> {
        val popupUrl = URI(url).resolve(TICKET_POPUP_PATH).toString()
        val withShops = events.map { withTicketShop(it, popupUrl) }
        logger.info { "Scraped ${withShops.size} event(s) from Gretchen, ${withShops.count { it.ticketUrl != null }} with a ticket link" }
        return withShops
    }

    /** [event] with the shop its `TICKETS` popup names, or unchanged when the popup names none or fails. */
    @Suppress("TooGenericExceptionCaught") // Intentional: one failed popup keeps the card's link, not the whole import
    private suspend fun withTicketShop(
        event: ScrapedEvent,
        popupUrl: String
    ): ScrapedEvent {
        val listId = event.sourceId.removePrefix(EventSource.GRETCHEN.sourceIdPrefix)
        return try {
            val shop = parseTicketPopup(htmlFetcher.postForm(popupUrl, mapOf("list_id" to listId, "pfad" to "./", "lang" to "de")))
            if (shop != null) event.copy(ticketUrl = shop) else event
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.at(Level.WARN) {
                message = "Gretchen ticket popup for '${event.title}' failed, keeping the card's link"
                cause = e
                payload = mapOf(LogFields.URL to popupUrl, LogFields.EVENT_SOURCE_ID to event.sourceId)
            }
            event
        }
    }

    private companion object {
        /** The endpoint the `TICKETS` button's `get_vvk_popup(<id>)` posts to. */
        const val TICKET_POPUP_PATH = "/funk/get_popup_vvk.php"

        const val GIG_MAIN = ".gig_main"
    }
}

/** The prose under the line-up, without the credit lines `Photo: …`, `Text: …` and `Artwork: …`. */
internal fun gretchenDescription(gig: Element): String? =
    gig
        .select("> p")
        .mapNotNull { it.descriptionText() }
        .joinToString("\n\n")
        .lines()
        .filterNot { CREDIT_LINE.containsMatchIn(it) }
        .joinToString("\n")
        .trim()
        .blankToNull()

private val CREDIT_LINE = Regex("""^(?:Photos?|Fotos?|Text|Artwork)\s*:""", RegexOption.IGNORE_CASE)

val GRETCHEN_LIMITATIONS =
    VenueLimitations(
        EventSource.GRETCHEN,
        AcceptedLimitation(
            LimitedAspect.DESCRIPTION,
            "a club night's page often holds only the line-up and no text",
            verified = "2026-12-31"
        ),
        AcceptedLimitation(
            LimitedAspect.START_TIME,
            "a club night prints only its doors, `Doors: 22.00`; a concert prints doors and a show time",
            verified = "2026-10-17"
        ),
        AcceptedLimitation(
            LimitedAspect.PRICE,
            "club nights print no price, and a cancelled show loses its line; presale concerts list theirs",
            verified = "2026-09-30"
        ),
        AcceptedLimitation(
            LimitedAspect.IMAGE,
            "where the venue uploads no flyer, the gig shows only the house template `vorlage website.jpg`, and its detail page has no image",
            verified = "2026-12-04"
        ),
        AcceptedLimitation(
            LimitedAspect.PROMOTERS,
            "the club presents most nights itself, credited `Veranstalter*in: Gretchen`; only an outside promoter is named",
            verified = "2026-12-10"
        )
    )
