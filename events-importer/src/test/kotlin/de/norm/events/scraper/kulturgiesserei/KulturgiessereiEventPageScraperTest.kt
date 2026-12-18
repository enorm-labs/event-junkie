package de.norm.events.scraper.kulturgiesserei

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [KulturgiessereiEventPageScraper], against four saved event pages. */
class KulturgiessereiEventPageScraperTest {
    private val scraper = KulturgiessereiEventPageScraper()

    @Test
    fun `a concert page gives the doors, the prices, the shop, the text and the act`() {
        val event = enrich("kulturgiesserei-engerling.html", "Engerling 50+1 Tour Abschlusskonzert", EventType.CONCERT).shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.pricePresale shouldBe BigDecimal("25")
        event.priceBoxOffice shouldBe BigDecimal("30")
        event.priceNote shouldBe "VVK 25 € | AK 30 € | Erm. 20 €"
        event.free shouldBe false
        event.ticketUrl shouldBe "https://kulturgiesserei-schoeneiche.reservix.de/p/reservix/event/2614931"
        event.imageUrl shouldBe "https://kulturgiesserei.de/img/source/veranstaltungen/2025/50_Jahre_Engerling.jpg"
        event.description.shouldNotBeNull() shouldStartWith "„Erdige Ehrlichkeit!“"
        event.artists shouldBe listOf(ScrapedArtist("Engerling", ArtistRole.HEADLINER))
    }

    @Test
    fun `a page with no shop link keeps the hidden sold-out banner out of the ticket and the flag`() {
        val event = enrich("kulturgiesserei-biedermann.html", "Biedermann und die Brandstifter", EventType.SHOW).shouldNotBeNull()

        event.ticketUrl.shouldBeNull()
        event.soldOut shouldBe false
        event.pricePresale shouldBe BigDecimal("12")
        event.artists.map { it.name }.first() shouldBe "ThaSch"
    }

    @Test
    fun `a play bills its ensemble and the cast on its Es spielen line (events 19090, 19093-19095)`() {
        val event = enrich("kulturgiesserei-biedermann.html", "Biedermann und die Brandstifter", EventType.SHOW).shouldNotBeNull()

        event.artists shouldBe
            listOf(
                "ThaSch",
                "Andreas Steffens",
                "Christian Weser",
                "Christine Weser",
                "Claudia Pech",
                "Evi Erler",
                "Henry Drozdzynski",
                "Jens Eberlein",
                "Jörg Rauschenbach",
                "Marit Juling",
                "Mathias Buchallik",
                "Robby Buchallik"
            ).map { ScrapedArtist(it, ArtistRole.HEADLINER) }
    }

    @Test
    fun `a doors time equal to the start is no doors time, and a screening bills no act`() {
        val event = enrich("kulturgiesserei-kinderkino.html", "KinderKino + Bastelei: Weihnachten der Tiere", EventType.SCREENING).shouldNotBeNull()

        event.doorsTime.shouldBeNull()
        event.startTime shouldBe LocalTime.of(15, 0)
        event.pricePresale.shouldBeNull()
        event.priceBoxOffice shouldBe BigDecimal("5")
        event.artists shouldBe emptyList()
    }

    @Test
    fun `freier Eintritt marks the night free`() {
        val event = enrich("kulturgiesserei-jamsession.html", "Woltersdorfer Jamsession + Open Stage", EventType.CONCERT).shouldNotBeNull()

        event.free shouldBe true
        event.doorsTime.shouldBeNull()
        event.priceNote.shouldBeNull()
        event.artists shouldBe emptyList()
    }

    @Test
    fun `the list under a line-up heading in the text bills the bands of a one-night festival (event 19079)`() {
        val page =
            """
            <section id="vt"><div class="colstr_con">Einlass: 17:30 Uhr<br>Start: 18:00 Uhr</div></section>
            <div id="bt"><div class="readableTxt">
              <p>Der "Einklang zum Ausklang" ist ein One-Night-Festival mit lokalen Bands.</p>
              <h2>Line Up 2027:</h2>
              <p>&nbsp;</p>
              <ul>
                <li><h1><strong>Die B&Auml;ND</strong></h1></li>
                <li><h1><strong>Pelican REX</strong></h1></li>
                <li><h1><strong>Banjo Inferno</strong></h1></li>
              </ul>
            </div></div>
            """.trimIndent()

        val event = scraper.enrich(event("Einklang zum Ausklang – Neujahrskonzert 2027", EventType.CONCERT), Jsoup.parse(page)).shouldNotBeNull()

        event.artists.map { it.name } shouldBe listOf("Die BÄND", "Pelican REX", "Banjo Inferno")
    }

    @Test
    fun `a page without the event head is no event`() {
        scraper.enrich(event("x", EventType.CONCERT), Jsoup.parse("<main></main>")).shouldBeNull()
    }

    private fun enrich(
        fixture: String,
        title: String,
        type: EventType
    ): ScrapedEvent? = scraper.enrich(event(title, type), fixtureDocument("kulturgiesserei/$fixture", "https://kulturgiesserei.de/veranstaltung/x/1"))

    private fun event(
        title: String,
        type: EventType
    ) = ScrapedEvent(
        title = title,
        eventType = type.name,
        eventDate = LocalDate.of(2026, 12, 19),
        sourceUrl = "https://kulturgiesserei.de/veranstaltung/x/1",
        sourceId = "kulturgiesserei:1"
    )
}
