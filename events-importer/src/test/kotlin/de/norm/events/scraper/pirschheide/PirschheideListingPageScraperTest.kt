package de.norm.events.scraper.pirschheide

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class PirschheideListingPageScraperTest {
    private val events = PirschheideListingPageScraper().scrape(fixtureDocument("pirschheide/pirschheide-events.html", LISTING), LISTING)

    @Test
    fun `every card is a night, once`() {
        events shouldHaveSize 8
        events.map { it.sourceId }.distinct() shouldHaveSize 8
    }

    @Test
    fun `a card gives the date, both clocks, the lowest presale tier and the poster`() {
        val rocknacht = events.single { it.sourceId == "pirschheide:pirschheide-rocknacht-mit-blacksmith-2026" }
        rocknacht.title shouldBe "Pirschheide Rocknacht mit Blacksmith 2026"
        rocknacht.eventDate shouldBe LocalDate.of(2026, 12, 19)
        rocknacht.doorsTime shouldBe LocalTime.of(18, 30)
        rocknacht.startTime shouldBe LocalTime.of(20, 0)
        rocknacht.pricePresale shouldBe BigDecimal("21.00")
        rocknacht.sourceUrl shouldBe "https://www.pirschheide.com/products/pirschheide-rocknacht-mit-blacksmith-2026"
        rocknacht.ticketUrl shouldBe rocknacht.sourceUrl
        rocknacht.imageUrl shouldBe "https://www.pirschheide.com/cdn/shop/files/20261219Rocknacht1920x108001.jpg?v=1773282425"
    }

    @Test
    fun `a rock night is a concert billing the band after mit, and the rest are parties without acts`() {
        val rocknacht = events.single { it.title.startsWith("Pirschheide Rocknacht") }
        rocknacht.eventType shouldBe EventType.CONCERT.name
        rocknacht.artists.map { it.name } shouldBe listOf("Blacksmith")
        val parties = events - rocknacht
        parties.map { it.eventType }.distinct() shouldBe listOf(EventType.PARTY.name)
        parties.flatMap { it.artists }.shouldBeEmpty()
    }

    @Test
    fun `a doors clock on or a minute before the start is dropped`() {
        val afterWork = events.single { it.title == "After Work Party Potsdam 01/27" }
        afterWork.doorsTime.shouldBeNull()
        afterWork.startTime shouldBe LocalTime.of(18, 0)
        val phasora = events.single { it.title.startsWith("PHASORA") }
        phasora.doorsTime.shouldBeNull()
        phasora.startTime shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `a card without a date is skipped`() {
        val html =
            """
            <div class="card card-event"><div class="card-event__date"></div>
              <h3 class="card__heading"><a href="/products/no-date">No Date</a></h3></div>
            """.trimIndent()
        PirschheideListingPageScraper().scrape(Jsoup.parse(html, LISTING), LISTING).shouldBeEmpty()
    }

    private companion object {
        const val LISTING = "https://www.pirschheide.com/pages/events"
    }
}
