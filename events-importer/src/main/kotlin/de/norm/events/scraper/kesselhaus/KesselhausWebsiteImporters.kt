package de.norm.events.scraper.kesselhaus

import de.norm.events.scraper.AbstractSinglePageWebsiteImporter
import de.norm.events.scraper.AcceptedLimitation
import de.norm.events.scraper.EventPageReader
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.VenueLimitations
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component

/**
 * Shared importer for the two Kulturbrauerei stages on the Kesselhaus calendar, `/de/calendar`.
 *
 * Each page shows the months around its centre, so the run walks `?part=` windows until one is empty, then reads each
 * upcoming event's own page for its tickets and its text. Both stages read the same pages and keep their own [room].
 *
 * @see KesselhausCalendarScraper for the transfer state and the window arithmetic.
 */
@Suppress("AbstractClassCanBeConcreteClass") // A base for the room importers below it; an instance of it alone names no venue.
abstract class AbstractKesselhausRoomImporter(
    htmlFetcher: HtmlFetcher,
    private val room: KesselhausRoom,
    private val scraper: KesselhausCalendarScraper = KesselhausCalendarScraper(room)
) : AbstractSinglePageWebsiteImporter(htmlFetcher, room.venueName, scraper::scrape) {
    override val eventSource: EventSource get() = room.eventSource
    override val listsWholeProgramme: Boolean = true
    override val maxListingPages: Int = MAX_WINDOWS
    override val eventPageReader: EventPageReader<KesselhausEventPage> =
        EventPageReader(scraper::readKesselhausEventPage) { _, page -> page.event.takeUnless { page.closedToPublic } }
    override val eventPageOwns: Set<ScrapedField> = setOf(ScrapedField.DESCRIPTION, ScrapedField.IMAGE, ScrapedField.PRICES)

    override fun nextListingPage(
        document: Document,
        url: String
    ): String? = scraper.nextPage(document, url)

    private companion object {
        /** About a year and a half ahead at three months a page; the venue announces about one. */
        const val MAX_WINDOWS = 6
    }
}

/** The Kesselhaus, with the nights it shares with the Maschinenhaus. */
@Component
class KesselhausWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractKesselhausRoomImporter(htmlFetcher, KesselhausRoom.KESSELHAUS)

/** The Maschinenhaus, the small stage beside it. */
@Component
class MaschinenhausWebsiteImporter(
    htmlFetcher: HtmlFetcher
) : AbstractKesselhausRoomImporter(htmlFetcher, KesselhausRoom.MASCHINENHAUS)

val KESSELHAUS_LIMITATIONS =
    VenueLimitations(
        sources = setOf(EventSource.KESSELHAUS, EventSource.MASCHINENHAUS),
        limitations =
            listOf(
                AcceptedLimitation(
                    LimitedAspect.DOORS_TIME,
                    "the calendar states one time per event; only a few event texts add an Einlass time",
                    verified = "2026-10-08"
                ),
                AcceptedLimitation(
                    LimitedAspect.GENRE,
                    "only some events carry a style topic; the others name a format such as festival or highlight",
                    verified = "2026-10-08"
                ),
                AcceptedLimitation(LimitedAspect.PRICE_BOX_OFFICE, "most events list an online price and no box-office price", verified = "2026-10-13"),
                AcceptedLimitation(
                    LimitedAspect.PRICE,
                    "a ticket entry can carry no amount: a sold-out show drops it, and a show booked by a registration form " +
                        "or sold at outside outlets names none",
                    verified = "2026-12-07"
                ),
                AcceptedLimitation(
                    LimitedAspect.PROMOTERS,
                    "a promoter is named only by a `Website <promoter>` link on the event page, and most nights carry none",
                    verified = "2026-12-09"
                )
            )
    )
