package de.norm.events.scraper.peteredel

import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The booking notes [PeterEdelOverviewPageScraper] takes out of the subtitle paragraph (#5705): one case per row the
 * issue measured on production, then the other statuses a note can sit beside. The `ZUSATZSHOW!` case stays in
 * [PeterEdelOverviewPageScraperTest], on its fixture.
 */
class PeterEdelOverviewPageScraperBookingNoteTest {
    private val scraper = PeterEdelOverviewPageScraper()
    private val baseUrl = "https://www.peteredel.de/events/"

    private fun grid(
        heading: String,
        dateLine: String,
        main: String,
        ticketColumn: String
    ) = Jsoup.parse(
        """<div class="grid-section"><div><h1>$heading</h1></div>
           |<div class="box-rc-dark-grey"><div class="container"><div class="row clearfix">
           |<div class="col-md-2 column"><div><div><h3>$dateLine</h3></div></div></div>
           |<div class="col-md-8 column"><div>$main</div></div>
           |<div class="col-md-2 column"><div>$ticketColumn</div></div>
           |</div></div></div></div>
        """.trimMargin(),
        baseUrl
    )

    /** One box whose subtitle paragraph is [subtitle], as the venue writes it: bold, lines split by `<br />`. */
    private fun bookingNoteBox(
        title: String,
        dateLine: String,
        subtitle: String,
        ticketColumn: String = "<h3>Tickets: 10,00€</h3>",
        heading: String = "November 2026"
    ): ScrapedEvent =
        scraper
            .scrape(
                grid(
                    heading,
                    dateLine,
                    "<h3><a href=\"https://tickets.example.de/e/1\"><strong>$title</strong></a></h3><p><strong>$subtitle</strong></p>" +
                        "<div class=\"text-block\"><div class=\"text-container\">Es ist wieder soweit!</div></div><p>Beginn &amp; Einlass: 16:00 Uhr</p>",
                    ticketColumn
                ),
                baseUrl
            ).single()

    private fun ScrapedEvent.entity() = toEventEntity(venueId = 1, venueSlug = "kulturhaus-peter-edel", eventSourceId = 1)

    @Test
    fun `keeps a move note on the new date out of the subtitle`() {
        // Event 13422.
        val event =
            bookingNoteBox(
                "SONNTAGSSCHÖN",
                "SO | 29.11.",
                "Terminverschiebung vom 22.11.2026 auf den 29.11.2026!<br />Indie &amp; Wave Tanzcafé - mit DJ Iron Henning"
            )
        event.subtitle shouldBe "Indie & Wave Tanzcafé - mit DJ Iron Henning"
        event.statusNote shouldBe "Terminverschiebung vom 22.11.2026 auf den 29.11.2026!"
        event.status shouldBe "SCHEDULED"
        event.genre shouldBe "Indie, Wave"
        event.entity().status shouldBe "SCHEDULED"
        event.entity().relocatedOn.shouldBeNull()
    }

    @Test
    fun `keeps a move note on the date the show left out of the subtitle`() {
        // Event 13501.
        val event =
            bookingNoteBox(
                "SONNTAGSSCHÖN [Achtung: Terminverschiebung!]",
                "SO | 22.11.",
                "Terminverschiebung auf 29.11.2026!<br />Indie &amp; Wave Tanzcafé - mit DJ Iron Henning"
            )
        event.subtitle shouldBe "Indie & Wave Tanzcafé - mit DJ Iron Henning"
        event.statusNote shouldBe "Terminverschiebung auf 29.11.2026!"
        event.status shouldBe "POSTPONED"
        event.entity().status shouldBe "POSTPONED"
        event.entity().relocatedOn shouldBe LocalDate.of(2026, 11, 29)
    }

    @Test
    fun `takes a leading plus-framed note off the subtitle line`() {
        // Event 14768: note and subtitle on one line.
        val event =
            bookingNoteBox(
                "Talkshow \"Woher Wohin - Veronika Fischer persönlich\"",
                "DO | 19.11.",
                "+++ Zusatztermin aufgrund hoher Nachfrage am 24.01.2027! +++ Moderiert von Kai Suttner"
            )
        event.subtitle shouldBe "Moderiert von Kai Suttner"
        event.statusNote shouldBe "+++ Zusatztermin aufgrund hoher Nachfrage am 24.01.2027! +++"
        event.status shouldBe "SCHEDULED"
        event.entity().status shouldBe "SCHEDULED"
        event.entity().relocatedOn.shouldBeNull()
    }

    @Test
    fun `stores no subtitle when the paragraph is only a notice`() {
        // Event 13045, its new date a link to the box of 24.02.
        val event =
            bookingNoteBox(
                "Neu-Zeit: Dr. Neu trifft Gabriele Gysi [VERSCHOBEN!]",
                "DI | 08.12.",
                "Hinweis: Veranstaltung verschoben auf <a href=\"/events#neuzeit-feb\">24.02.2027</a>!",
                heading = "Dezember 2026"
            )
        event.entity().title shouldBe "Neu-Zeit: Dr. Neu trifft Gabriele Gysi"
        event.subtitle.shouldBeNull()
        event.statusNote shouldBe "Hinweis: Veranstaltung verschoben auf 24.02.2027!"
        event.status shouldBe "POSTPONED"
        event.entity().status shouldBe "POSTPONED"
        event.entity().relocatedOn shouldBe LocalDate.of(2027, 2, 24)
    }

    @Test
    fun `keeps the date a show moved to scheduled without the note as subtitle`() {
        // Event 13046, the other end of 13045's move.
        val event =
            bookingNoteBox("Neu-Zeit: Dr. Neu trifft Gabriele Gysi", "MI | 24.02.", "Verschoben vom 08.12.2026 auf 24.02.2027", heading = "Februar 2027")
        event.subtitle.shouldBeNull()
        event.statusNote shouldBe "Verschoben vom 08.12.2026 auf 24.02.2027"
        event.entity().status shouldBe "SCHEDULED"
        event.entity().relocatedOn.shouldBeNull()
    }

    @Test
    fun `joins several note lines and keeps the cancelled and sold-out marks`() {
        val cancelled =
            bookingNoteBox(
                "Ein sehr langer Abend mit vielen Gästen und noch mehr Liedern aus fünf Jahrzehnten [Abgesagt!]",
                "SA | 28.11.",
                "*** Hinweis: Die Veranstaltung entfällt! ***<br />Zusatztermin am 05.12.2026<br />Mit dem Chor der Stadt",
                ticketColumn = "<h3>Leider abgesagt!</h3>"
            )
        cancelled.title shouldBe "Ein sehr langer Abend mit vielen Gästen und noch mehr Liedern aus fünf Jahrzehnten"
        cancelled.subtitle shouldBe "Mit dem Chor der Stadt"
        cancelled.statusNote shouldBe "*** Hinweis: Die Veranstaltung entfällt! *** Zusatztermin am 05.12.2026"
        cancelled.status shouldBe "CANCELLED"
        cancelled.entity().status shouldBe "CANCELLED"

        val soldOut = bookingNoteBox("SONNTAGSSCHÖN", "SO | 29.11.", "Zusatztermin am 06.12.2026!<br />Tanzcafé", ticketColumn = "<h3>AUSVERKAUFT</h3>")
        soldOut.subtitle shouldBe "Tanzcafé"
        soldOut.statusNote shouldBe "Zusatztermin am 06.12.2026!"
        soldOut.soldOut shouldBe true
        soldOut.entity().status shouldBe "SCHEDULED"
    }

    @Test
    fun `leaves a subtitle with no booking note whole`() {
        val event = bookingNoteBox("Tanztee im PETER EDEL", "SO | 29.11.", "Mit der Alex-Band<br />und Gästen")
        event.subtitle shouldBe "Mit der Alex-Band und Gästen"
        event.statusNote.shouldBeNull()
    }
}
