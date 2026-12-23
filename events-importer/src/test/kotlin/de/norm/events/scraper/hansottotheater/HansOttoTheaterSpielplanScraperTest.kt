package de.norm.events.scraper.hansottotheater

import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class HansOttoTheaterSpielplanScraperTest {
    private val baseUrl = "https://www.hansottotheater.de/spielplan/monatsplan/"
    private val events by lazy {
        HansOttoTheaterSpielplanScraper().scrape(fixtureDocument("hansottotheater/hansottotheater-monatsplan.html", baseUrl), baseUrl)
    }

    private fun event(id: String) = events.single { it.sourceId == "hans_otto_theater:$id" }

    @Test
    fun `parses every performance at the house, one event per showing`() {
        events shouldHaveSize 69
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
        events.filter { it.endTime != null && it.endDate == null }.shouldBeEmpty()
        events.map { it.status }.distinct() shouldContainExactly listOf("SCHEDULED")
    }

    @Test
    fun `parses a play with its stage, end time and ticket link`() {
        val play = event("4166")

        play.title shouldBe "DIE ZAUBERFLÖTE. THE OPERA BUT NOT THE OPERA"
        play.subtitle shouldBe "von Nils Strunk und Lukas Schrenk frei nach Mozart und Schikaneder"
        play.eventType shouldBe EventType.SHOW.name
        play.eventDate shouldBe LocalDate.of(2026, 12, 19)
        play.startTime shouldBe LocalTime.of(19, 30)
        play.endDate shouldBe LocalDate.of(2026, 12, 19)
        play.endTime shouldBe LocalTime.of(21, 20)
        play.room shouldBe "Großes Haus"
        play.sourceUrl shouldBe "https://www.hansottotheater.de/spielplan/monatsplan/die_zauberfloete_2025_26/4166/"
        play.ticketUrl?.startsWith("https://") shouldBe true
        play.features.shouldBeEmpty()
        play.artists.shouldBeEmpty()
    }

    @Test
    fun `splits a row of two showings, which the microdata states as one start time`() {
        val showings = events.filter { it.sourceId.startsWith("hans_otto_theater:4156") }

        showings.map { it.sourceId } shouldContainExactly listOf("hans_otto_theater:4156", "hans_otto_theater:4156-1100")
        showings.map { it.startTime } shouldContainExactly listOf(LocalTime.of(9, 0), LocalTime.of(11, 0))
        showings.map { it.endTime }.distinct() shouldContainExactly listOf(null)
        showings.map { it.endDate }.distinct() shouldContainExactly listOf(null)
    }

    @Test
    fun `marks a show of the Junges Hans Otto for children by its age line`() {
        event("4156").features.map { it.feature to it.phrase } shouldContainExactly listOf(EventFeature.FOR_CHILDREN to "6+ / 9+")
    }

    @Test
    fun `drops a performance in another town, at another house, and the guided tour`() {
        val ids = events.map { it.sourceId.removePrefix("hans_otto_theater:").substringBefore('-') }

        ids shouldNotContain "4158" // zu Gast im Brandenburger Theater
        ids shouldNotContain "4235" // zu Gast im Kleist Forum Frankfurt (Oder)
        ids shouldNotContain "4254" // Volkshochschule im Bildungsforum
        ids shouldNotContain "4165" // Führung durch das Hans Otto Theater
    }

    @Test
    fun `takes the date from the row id where the day block is hidden`() {
        event("4160").eventDate shouldBe LocalDate.of(2026, 12, 16)
    }

    @Test
    fun `reads sold out, a printed price, free entry and the dotted clock`() {
        event("4160").soldOut shouldBe true
        event("4160").priceNote.shouldBeNull()
        event("4256").pricePresale shouldBe BigDecimal("10")
        event("4256").priceNote shouldBe "12 € / 10 €"
        event("4168").free shouldBe true
        event("4180").startTime shouldBe LocalTime.of(19, 30)
    }

    @Test
    fun `types a reading series and the after-show DJ night`() {
        event("4239").eventType shouldBe EventType.READING.name
        event("4289").eventType shouldBe EventType.PARTY.name
        event("4289").room shouldBe "Foyer Reithalle"
    }
}
