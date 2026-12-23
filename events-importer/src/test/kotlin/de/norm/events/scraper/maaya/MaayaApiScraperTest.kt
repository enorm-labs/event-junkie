package de.norm.events.scraper.maaya

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class MaayaApiScraperTest {
    private val scraper = MaayaApiScraper()
    private val page = scraper.scrapePage(fixtureText("maaya/maaya-events.json"))

    private fun event(slug: String) = page.events.single { it.sourceId == "maaya:$slug" }

    @Test
    fun `reads every event of the one page`() {
        page.events.map { it.sourceId } shouldContainExactly
            listOf(
                "maaya:hoa-hoa-hoa-rave",
                "maaya:latino-fest-party-berlin",
                "maaya:tasha-tracie",
                "maaya:umoja-festival-jamhuri-day",
                "maaya:5355-all-white-edition",
                "maaya:shattaland-with-dj-limitlezz",
                "maaya:maaya-new-years-party"
            )
        page.nextPageUrl.shouldBeNull()
    }

    @Test
    fun `maps a party night with its overnight end, ticket shop and flyer`() {
        val night = event("shattaland-with-dj-limitlezz")

        night.title shouldBe "Shattaland with DJ Limitlezz"
        night.eventType shouldBe EventType.PARTY.name
        night.typeIsFallback shouldBe false
        night.eventDate shouldBe LocalDate.of(2026, 12, 19)
        night.startTime shouldBe LocalTime.of(23, 0)
        night.endDate shouldBe LocalDate.of(2026, 12, 20)
        night.endTime shouldBe LocalTime.of(5, 0)
        night.sourceUrl shouldBe "https://maaya.de/event/shattaland-with-dj-limitlezz/"
        night.ticketUrl!! shouldStartWith "https://www.eventbrite.de/"
        night.imageUrl!! shouldStartWith "https://maaya.de/wp-content/uploads/"
        night.description.shouldNotBeBlank()
        night.artists.shouldBeEmpty()
    }

    @Test
    fun `a concert that is also a party is a concert, and its title is the act`() {
        val concert = event("tasha-tracie")

        concert.eventType shouldBe EventType.CONCERT.name
        concert.artists.map { it.name } shouldContainExactly listOf("Tasha and Tracie")
    }

    @Test
    fun `a culture night that is also a party is a party`() {
        event("umoja-festival-jamhuri-day").eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `a night filed only under culture is typed from its title as a fallback`() {
        val json =
            """
            {"events": [{"slug": "beats-bites-kenya", "title": "BEATS &amp; BITES KENYA", "url": "https://maaya.de/event/beats-bites-kenya/",
              "start_date": "2026-12-05 16:00:00", "categories": [{"name": "culture-community", "slug": "culture-community"}]}]}
            """.trimIndent()

        val night = scraper.scrapePage(json).events.single()

        night.eventType shouldBe EventType.OTHER.name
        night.typeIsFallback shouldBe true
        night.ticketUrl.shouldBeNull()
    }

    @Test
    fun `drops the Christmas Creative Market, which names the market only in its opening text`() {
        page.events.map { it.sourceId } shouldNotContain "maaya:maaya-christmas"
    }

    @Test
    fun `drops a market named in the title`() {
        val json =
            """
            {"events": [{"slug": "flohmarkt", "title": "MAAYA Flohmarkt", "url": "https://maaya.de/event/flohmarkt/",
              "start_date": "2026-12-06 12:00:00", "categories": []}]}
            """.trimIndent()

        scraper.scrapePage(json).events.shouldBeEmpty()
    }

    @Test
    fun `keeps a party that names a market only after its opening paragraph`() {
        val json =
            """
            {"events": [{"slug": "afterparty", "title": "Winter Afterparty", "url": "https://maaya.de/event/afterparty/",
              "start_date": "2026-12-06 22:00:00", "categories": [{"name": "party", "slug": "party"}],
              "description": "<p>Dance all night on two floors.</p><p>After the market, the party.</p>"}]}
            """.trimIndent()

        scraper
            .scrapePage(json)
            .events
            .single()
            .eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `a night of Arabic hits is Arab-Pop, and its line of DJs is billed (events 21185, 21186)`() {
        val json =
            """
            {"events": [{"slug": "hiz-ya-wiz", "title": "Hiz Ya Wiz", "url": "https://maaya.de/event/hiz-ya-wiz/",
              "start_date": "2027-01-09 23:00:00", "categories": [{"name": "party", "slug": "party"}],
              "description": "<p>BERLIN, WE’RE BACK!</p><p>Arabic hits, throwbacks &amp; the sounds we all grew up with — all night long.</p><p>MAAYA Berlin</p><p>Saturday, 09 January 2027</p><p>DJ ABAN &amp; DJ HORANI</p><p>Tickets available now.</p>"}]}
            """.trimIndent()

        val night = scraper.scrapePage(json).events.single()

        night.genre shouldBe "Arab-Pop"
        night.artists.map { it.name to it.role } shouldContainExactly listOf("DJ ABAN" to ArtistRole.DJ, "DJ HORANI" to ArtistRole.DJ)
    }

    @Test
    fun `a party that names neither Arabic hits nor a line of DJs keeps the house genre and bills nobody`() {
        val night = event("maaya-new-years-party")

        night.genre.shouldBeNull()
        night.artists.shouldBeEmpty()
    }

    @Test
    fun `the house's concert billing makes a concert of the rest of the title`() {
        val json =
            """
            {"events": [{"slug": "concert-jizzle", "title": "CONCERT JIZZLE", "url": "https://maaya.de/event/concert-jizzle/",
              "start_date": "2026-12-05 20:00:00", "end_date": "2026-12-05 23:00:00", "categories": []}]}
            """.trimIndent()

        val concert = scraper.scrapePage(json).events.single()

        concert.eventType shouldBe EventType.CONCERT.name
        concert.typeIsFallback shouldBe false
        concert.artists.map { it.name } shouldContainExactly listOf("JIZZLE")
    }

    @Test
    fun `skips an event without a title or a start`() {
        val json =
            """
            {"events": [{"slug": "a", "title": "", "url": "https://maaya.de/event/a/", "start_date": "2026-12-05 16:00:00"},
                        {"slug": "b", "title": "B", "url": "https://maaya.de/event/b/"}]}
            """.trimIndent()

        scraper.scrapePage(json).events.shouldBeEmpty()
    }
}
