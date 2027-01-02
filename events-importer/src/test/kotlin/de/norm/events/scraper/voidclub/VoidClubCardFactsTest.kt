package de.norm.events.scraper.voidclub

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The hours and prices of the homepage as it stood on 2027-01-02 (#7971). */
class VoidClubCardFactsTest {
    private val clock: Clock = Clock.fixed(Instant.parse("2027-01-02T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val baseUrl = "https://www.void-club.de/"
    private val events: List<ScrapedEvent> =
        VoidClubOverviewPageScraper(clock).scrape(fixtureDocument("voidclub/voidclub-hours-and-prices.html", baseUrl), baseUrl)

    private fun event(title: String): ScrapedEvent = events.single { it.title.startsWith(title, ignoreCase = true) }

    private fun facts(vararg paragraphs: String): VoidClubCardFacts =
        readCardFacts(Jsoup.parse("<article>${paragraphs.joinToString("") { "<p>$it</p>" }}</article>").selectFirst("article")!!)

    @Test
    fun `dates every card of a programme whose labels print the year`() {
        events.map { it.eventDate } shouldContainExactly listOf(1, 2, 8, 8, 9, 15, 16, 16, 29).map { LocalDate.of(2027, 1, it) }
    }

    @Test
    fun `reads hours over midnight and a from price as presale with a note`() {
        events shouldHaveSize 9
        val night = event("DIONYS & GLOVEX")
        night.eventDate shouldBe LocalDate.of(2027, 1, 2)
        night.startTime shouldBe LocalTime.of(23, 0)
        night.endTime shouldBe LocalTime.of(7, 0)
        night.endDate shouldBe LocalDate.of(2027, 1, 3)
        night.doorsTime.shouldBeNull()
        night.pricePresale shouldBe BigDecimal("6")
        night.priceBoxOffice.shouldBeNull()
        night.priceNote shouldBe "Tickets from €6"
    }

    @Test
    fun `gives each amount the label behind it and keeps every tier in the note`() {
        val night = event("VOID DNB pres. Redpill")
        night.startTime shouldBe LocalTime.of(23, 0)
        night.pricePresale shouldBe BigDecimal("13")
        night.priceBoxOffice shouldBe BigDecimal("15")
        night.priceNote shouldBe
            "€13 presale · €15 at the door · €10 before midnight · €10 all night for students and trainees (ID required)"
    }

    @Test
    fun `reads hours behind a repeated date, and a house rule on free tickets does not make the night free`() {
        val night = event("Expedicion 33")
        night.startTime shouldBe LocalTime.of(23, 0)
        night.endTime shouldBe LocalTime.of(7, 0)
        night.endDate shouldBe LocalDate.of(2027, 1, 9)
        night.pricePresale shouldBe BigDecimal("13")
        night.priceBoxOffice shouldBe BigDecimal("15")
        night.priceNote shouldBe
            "€13 presale · €15 at the door · €10 before midnight · €10 all night for students and trainees (please show ID)"
        night.free shouldBe false
    }

    @Test
    fun `reads a card's only, unlabelled amount as the door price without a note`() {
        val night = event("VOID pres. Trance")
        night.priceBoxOffice shouldBe BigDecimal("18")
        night.pricePresale.shouldBeNull()
        night.priceNote.shouldBeNull()
    }

    @Test
    fun `reads the night's hours, not a floor's opening time, and leaves the early entry to the note`() {
        val night = event("RAVE2RAVE")
        night.startTime shouldBe LocalTime.of(22, 0)
        night.endTime shouldBe LocalTime.of(5, 0)
        night.endDate shouldBe LocalDate.of(2027, 1, 30)
        night.pricePresale.shouldBeNull()
        night.priceBoxOffice shouldBe BigDecimal("15")
        night.priceNote shouldBe
            "€5 Early Entry (limited, arrive before midnight; €10 extra after midnight) · €12 Regular (all night) · €15 at the door"
    }

    @Test
    fun `keeps the free night free and without a price`() {
        events.filter { it.free }.map { it.title } shouldBe listOf("FREE PARTY")
        val night = event("FREE PARTY")
        night.startTime shouldBe LocalTime.of(23, 0)
        night.pricePresale.shouldBeNull()
        night.priceBoxOffice.shouldBeNull()
        night.priceNote.shouldBeNull()
    }

    @Test
    fun `stores nothing for the cards that print neither hours nor amounts`() {
        listOf(event("VOID x Dejawie"), event("LEVEL UP!")).forEach {
            it.startTime.shouldBeNull()
            it.endTime.shouldBeNull()
            it.endDate.shouldBeNull()
            it.pricePresale.shouldBeNull()
            it.priceBoxOffice.shouldBeNull()
            it.priceNote.shouldBeNull()
        }
    }

    @Test
    fun `takes a free entry only from a card without amounts`() {
        facts("23:00–07:00 · Free entry").freeEntry shouldBe true
        facts("Free entry · €10 after midnight").freeEntry shouldBe false
    }

    @Test
    fun `keeps a lone amount under an unknown label in the note only`() {
        val night = facts("€10 before midnight")
        night.presale.shouldBeNull()
        night.boxOffice.shouldBeNull()
        night.priceNote shouldBe "€10 before midnight"
    }
}
