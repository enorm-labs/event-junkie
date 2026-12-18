package de.norm.events.scraper.deutscheoper

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class DeutscheOperCalendarScraperTest {
    private val scraper = DeutscheOperCalendarScraper()

    private fun page(name: String): DeutscheOperCalendarPage =
        scraper.scrape(fixtureText("deutscheoper/deutscheoper-calendar-$name.json"), BASE_URL).shouldNotBeNull()

    @Test
    fun `keeps the club nights and the Tischlereikonzert and drops opera, ballet, tours and the Salon's talk`() {
        page("club-nights").events.map { it.title } shouldContainExactly
            listOf("Glam Night nach Rigoletto", "Late Night", "4. Tischlereikonzert – LOL")
    }

    @Test
    fun `a Pop night is a party in the room the feed names`() {
        val events = page("club-nights").events

        val glam = events.single { it.title == "Glam Night nach Rigoletto" }
        glam.eventType shouldBe "PARTY"
        glam.room shouldBe "Foyer"
        glam.startTime shouldBe LocalTime.of(21, 45)
        glam.endTime.shouldBeNull()
        glam.genre.shouldBeNull()
        glam.artists.shouldBeEmpty()

        val late = events.single { it.title == "Late Night" }
        late.eventType shouldBe "PARTY"
        late.room shouldBe "Großes Haus"
        late.eventDate shouldBe LocalDate.of(2027, 2, 26)
        late.pricePresale shouldBe BigDecimal("35.00")
        late.priceNote.shouldBeNull()
    }

    @Test
    fun `a co-production line that names two partners bills each as a promoter`() {
        page("club-nights").events.single { it.title == "Glam Night nach Rigoletto" }.promoters shouldContainExactly
            listOf("Shan Rahimkhan Berlin", "MAC Cosmetics")
    }

    @Test
    fun `drops the Atelier workshop and the Salon's talk, and keeps a Jazz & Lyrics night as a concert`() {
        val events = page("workshop").events

        events.map { it.title } shouldContainExactly listOf("5. Tischlereikonzert – Ist es Liebe?", "Jazz & Lyrics III: Kasala pour mon Kaku")
        events.map { it.eventType }.distinct() shouldContainExactly listOf("CONCERT")
        events.single { it.title.startsWith("Jazz") }.genre shouldBe "Jazz"
    }

    @Test
    fun `reads the CTM night with its singers, price, times and the festival as promoter, and drops a night at another venue`() {
        val event = page("ctm").events.single()

        event.sourceId shouldBe "deutsche_oper_berlin:17940830"
        event.eventType shouldBe "CONCERT"
        event.eventDate shouldBe LocalDate.of(2027, 1, 23)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.endTime shouldBe LocalTime.of(22, 0)
        event.endDate shouldBe LocalDate.of(2027, 1, 23)
        event.room shouldBe "Tischlerei"
        event.artists.map { it.name } shouldContainExactly listOf("Sainkho Namtchylak", "HMOT")
        event.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.HEADLINER)
        event.promoters shouldContainExactly listOf("CTM Festival")
        event.pricePresale shouldBe BigDecimal("20.00")
        event.priceNote shouldBe "ermäßigt 10 €"
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://tickets.deutscheoperberlin.de/"
        event.sourceUrl shouldBe "https://deutscheoperberlin.de/de_DE/production/cantadoras-iii-sainkho-namtchylak-hmot.1388572?event_date=17940830"
        event.description.shouldNotBeNull() shouldStartWith "Bei Cantadoras"
    }

    @Test
    fun `a Tischlereikonzert is kept although the house files it as Klassik, and bills no act`() {
        val concert = page("club-nights").events.single { it.title == "4. Tischlereikonzert – LOL" }

        concert.eventType shouldBe "CONCERT"
        concert.room shouldBe "Tischlerei"
        concert.genre.shouldBeNull()
        concert.artists.shouldBeEmpty()
    }

    @Test
    fun `a series row takes its own date from the order value, not the series' first night`() {
        page("workshop").events.single { it.title.startsWith("Jazz") }.eventDate shouldBe LocalDate.of(2027, 4, 9)
    }

    @Test
    fun `the pager's IsLastPage ends the walk, and the cinema's film on the last page is dropped`() {
        page("ctm").last shouldBe false
        val last = page("last")
        last.last shouldBe true
        last.events.map { it.title to it.room } shouldContainExactly listOf("Late Night" to "Foyer")
    }

    @Test
    fun `a body that is not the calendar's JSON is null`() {
        scraper.scrape("<html></html>", BASE_URL).shouldBeNull()
        scraper.scrape("""{"error":"x"}""", BASE_URL).shouldBeNull()
    }

    private companion object {
        const val BASE_URL = "https://deutscheoperberlin.de/de_DE/calendar"
    }
}
