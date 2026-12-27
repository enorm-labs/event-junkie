package de.norm.events.scraper.club119

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class Club119HomePageScraperTest {
    private val url = "https://119berlin.de/"
    private val scraper = Club119HomePageScraper()
    private val events = scraper.scrape(fixtureDocument("club119/club119-overview.html", url), url)

    private fun on(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    private fun scrapeScript(script: String) = scraper.scrape(Jsoup.parse("<script>$script</script>", url), url)

    @Test
    fun `reads every night in the list`() {
        events shouldHaveSize 8
    }

    @Test
    fun `reads a night's fields, keyed by its Resident Advisor id`() {
        val night = on("2026-11-14")
        night.title shouldBe "HAUSNACHT [001]"
        night.startTime shouldBe LocalTime.of(23, 0)
        night.endDate shouldBe LocalDate.of(2026, 11, 15)
        night.endTime shouldBe LocalTime.of(7, 0)
        night.eventType shouldBe "PARTY"
        night.sourceId shouldBe "club_119:ra-2580396"
        night.sourceUrl shouldBe "https://119berlin.de/#programm"
        night.ticketUrl shouldBe "https://ra.co/events/2580396"
        night.pricePresale shouldBe BigDecimal(11)
        night.priceNote shouldBe "ab 11 €"
        night.artists.map { it.name } shouldContainExactly listOf("Ernesto Noise", "Daughters (GAEL & Skungal)", "Gerhardt", "Al Aslan")
        night.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.DJ)
    }

    @Test
    fun `a printed price range is the price note, its lowest figure the price`() {
        val night = on("2026-12-31")
        night.priceNote shouldBe "35–55 €"
        night.pricePresale shouldBe BigDecimal(35)
        night.endDate shouldBe LocalDate.of(2027, 1, 1)
        night.endTime shouldBe LocalTime.of(14, 0)
    }

    @Test
    fun `a night with no times and no line-up yet still imports`() {
        val night = on("2026-12-11")
        night.startTime.shouldBeNull()
        night.endDate.shouldBeNull()
        night.artists.shouldBeEmpty()
        night.pricePresale.shouldBeNull()
    }

    @Test
    fun `a night without a Resident Advisor link is keyed by its date`() {
        val night = scrapeScript("const EVENTS = [ { date:'2027-01-23', title:'GOYA', lineup:[] }, ];").single()
        night.sourceId shouldBe "club_119:2027-01-23"
        night.ticketUrl.shouldBeNull()
    }

    @Test
    fun `an escaped quote and a bracket in a title do not end the list`() {
        val nights = scrapeScript("const EVENTS = [ { date:'2027-01-23', title:'Rock \\'n\\' Roll [B2B]', lineup:['A b2b B'] } ];")
        nights.single().title shouldBe "Rock 'n' Roll [B2B]"
        nights.single().artists.map { it.name } shouldContainExactly listOf("A", "B")
    }

    @Test
    fun `a night without a date is skipped`() {
        scrapeScript("const EVENTS = [ { title:'No date', lineup:[] }, { date:'2027-02-01', title:'Dated', lineup:[] } ];")
            .map { it.title } shouldContainExactly listOf("Dated")
    }

    @Test
    fun `a page without the list yields nothing`() {
        scrapeScript("const OTHER = [];").shouldBeEmpty()
    }
}
