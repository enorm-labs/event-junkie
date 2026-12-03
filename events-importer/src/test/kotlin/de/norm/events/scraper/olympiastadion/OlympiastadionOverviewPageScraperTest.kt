package de.norm.events.scraper.olympiastadion

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class OlympiastadionOverviewPageScraperTest {
    private val baseUrl = "https://olympiastadion.berlin/termine-und-tickets/"
    private val scraper = OlympiastadionOverviewPageScraper()

    private val events = scraper.scrape(fixtureDocument("olympiastadion/olympiastadion-overview.html", baseUrl), baseUrl)

    @Test
    fun `reads each event card once and skips Hertha's game cards`() {
        events.map { it.sourceId } shouldContainExactly
            listOf(
                "olympiastadion:deutschland-niederlande",
                "olympiastadion:s25-berlin-2027",
                "olympiastadion:u2-the-greatest-show-on-earth-world-tour"
            )
    }

    @Test
    fun `reads title, date, poster and act of a concert card`() {
        val u2 = events.single { it.sourceId.endsWith("u2-the-greatest-show-on-earth-world-tour") }
        u2.title shouldBe "U2 – The Greatest Show On Earth World Tour"
        u2.eventDate shouldBe LocalDate.of(2027, 6, 30)
        u2.eventType shouldBe EventType.CONCERT.name
        u2.sourceUrl shouldBe "https://olympiastadion.berlin/events/u2-the-greatest-show-on-earth-world-tour/"
        u2.imageUrl shouldBe "https://olympiastadion.berlin/wp-content/uploads/2026/11/U2_SocialIcon_01B.jpg"
        u2.artists.map { it.name to it.role } shouldContainExactly listOf("U2" to ArtistRole.HEADLINER)
    }

    @Test
    fun `reads a festival day as a festival that bills no act`() {
        val html =
            """
            <section class="termine"><a href="https://olympiastadion.berlin/events/lollapalooza-berlin-2027-presented-by-essence-tag-1/" class="card-link">
            <div class="card__content"><div class="card__date c-date"><span>17.07</span> <span>2027</span></div>
            <h3 class="h6-bold">Lollapalooza Berlin 2027 presented by essence Tag 1</h3></div></a></section>
            """.trimIndent()
        val lolla = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        lolla.eventDate shouldBe LocalDate.of(2027, 7, 17)
        lolla.eventType shouldBe EventType.FESTIVAL.name
        lolla.artists.shouldBeEmpty()
    }

    @Test
    fun `skips a card without a date`() {
        val html =
            """
            <section class="termine"><a href="https://olympiastadion.berlin/events/x/" class="card-link">
            <div class="card__content"><h3>No date</h3></div></a></section>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).shouldBeEmpty()
    }
}
