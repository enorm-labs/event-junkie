package de.norm.events.scraper.gorki

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class GorkiSpielplanScraperTest {
    private val baseUrl = "https://www.gorki.de/de/spielplan"
    private val events = GorkiSpielplanScraper().scrape(fixtureDocument("gorki/gorki-spielplan.html", baseUrl), baseUrl)

    @Test
    fun `reads every date in the house and folds the gallery's exhibition into one run`() {
        events shouldHaveSize 26
        events.map { it.sourceId }.toSet() shouldHaveSize 26
    }

    @Test
    fun `reads a performance with its start, end, stage and shop`() {
        val show = events.first { it.title == "Back to the Present. New Version" }

        show.eventType shouldBe EventType.SHOW.name
        show.subtitle shouldBe "Constanza Macras · DorkyPark"
        show.eventDate shouldBe LocalDate.of(2026, 12, 21)
        show.startTime shouldBe LocalTime.of(19, 30)
        show.endTime shouldBe LocalTime.of(22, 10)
        show.room shouldBe "Bühne"
        show.sourceUrl shouldBe "https://www.gorki.de/de/back-to-the-present"
        show.sourceId shouldBe "maxim_gorki_theater:back-to-the-present-2026-12-21-1930"
        show.ticketUrl shouldBe "https://tickets.gorki.de/eventim.webshop/webticket/shop?event=14197"
        show.free shouldBe false
    }

    @Test
    fun `stores the gallery's exhibition as one free run without opening hours`() {
        val run = events.single { it.eventType == EventType.EXHIBITION.name }

        run.title shouldBe "Vielleicht gibt es einen Zauberbann, der mich in Mexiko festhält"
        run.sourceId shouldBe "maxim_gorki_theater:vielleicht-gibt-es-einen-zauberbann-der-mich-in-mexiko-festhaelt"
        run.eventDate shouldBe LocalDate.of(2026, 12, 22)
        run.endDate shouldBe LocalDate.of(2027, 2, 14)
        run.startTime shouldBe null
        run.endTime shouldBe null
        run.free shouldBe true
    }

    @Test
    fun `drops the premiere badge from the title`() {
        events.count { it.title == "Le Sacre du Printemps" } shouldBe 9
    }

    @Test
    fun `leaves out workshops, talks around one performance and the Kronprinzenpalais`() {
        events.filter { it.title.contains("Workshop") || it.title.startsWith("Einführung") || it.title.startsWith("Nachgespräch") }.shouldBeEmpty()
        events.filter { it.room == "Kronprinzenpalais" }.shouldBeEmpty()
    }

    @Test
    fun `reads a sold-out date`() {
        val html =
            """
            <ul><li data-day="2027-03-01" class="DateList-module__x__row"><span class="DateList-module__x__time"><span>19:30 –</span></span>
            <a class="DateList-module__x__what" href="/de/stueck"><span class="DateList-module__x__work">Stück</span></a>
            <span class="DateList-module__x__where">Studio Я</span>
            <span class="DateList-module__x__tickets"><span class="DateList-module__x__ticketStatus">Ausverkauft</span></span></li></ul>
            """.trimIndent()

        val event = GorkiSpielplanScraper().scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.soldOut shouldBe true
        event.endTime shouldBe null
        event.room shouldBe "Studio Я"
    }
}
