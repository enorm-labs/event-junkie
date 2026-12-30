package de.norm.events.scraper.yorckschloesschen

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class YorckschloesschenOverviewPageScraperTest {
    private val sourceUrl = "https://www.yorckschloesschen.de/livemusik/"
    private val scraper = YorckschloesschenOverviewPageScraper(Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), BERLIN))
    private val events = scraper.scrape(fixtureDocument("yorckschloesschen/yorckschloesschen-overview.html", sourceUrl), sourceUrl)

    private fun on(date: String): ScrapedEvent = events.single { it.eventDate == LocalDate.parse(date) }

    private fun names(date: String): List<Pair<String, ArtistRole>> = on(date).artists.map { it.name to it.role }

    @Test
    fun `reads every night of the listing`() {
        events shouldHaveSize 38
        events.first().eventDate shouldBe LocalDate.parse("2026-12-30")
        events.last().eventDate shouldBe LocalDate.parse("2027-03-03")
    }

    @Test
    fun `reads a night's act, style, start, hat and picture`() {
        val night = on("2026-12-30")

        night.title shouldBe "Desney Baileys Three4Soul"
        night.subtitle shouldBe null
        night.genre shouldBe "Soul Jazz"
        night.eventType shouldBe EventType.CONCERT.name
        night.startTime shouldBe LocalTime.of(20, 0)
        night.priceNote shouldBe "Die Band sammelt"
        night.free shouldBe false
        night.sourceUrl shouldBe sourceUrl
        night.sourceId shouldBe "yorckschloesschen:2026-12-30"
        night.imageUrl shouldBe
            "https://image.jimcdn.com/app/cms/image/transf/dimension=origxorig:format=jpg/path/s1373c40d1679319c/image/i037d90e6efe2f734/version/1793433368/image.jpg"
        names("2026-12-30") shouldContainExactly listOf("Desney Baileys Three4Soul" to ArtistRole.HEADLINER)
    }

    @Test
    fun `bills a feat or mit line as the act's guest and drops Party from the style`() {
        on("2027-01-01").genre shouldBe "Soul Blues RnB"
        on("2027-01-01").subtitle shouldBe "feat. Rolan Satterwhite"
        names("2027-01-01") shouldContainExactly
            listOf("Katarina Holmberg Band" to ArtistRole.HEADLINER, "Rolan Satterwhite" to ArtistRole.GUEST)
        names("2027-01-08") shouldContainExactly
            listOf("Woman in Blues and Boogie" to ArtistRole.HEADLINER, "Anja Tschenisch" to ArtistRole.GUEST)
    }

    @Test
    fun `keeps a band's members in the subtitle and bills only its guest`() {
        val night = on("2027-02-24")

        night.title shouldBe "The Big Four"
        night.subtitle shouldBe "mit Jan Hirte, K.C. Miller, Matthias Falkenau und Michael Maass · Gast Paula Stellar"
        night.genre shouldBe "Blues"
        names("2027-02-24") shouldContainExactly listOf("The Big Four" to ArtistRole.HEADLINER, "Paula Stellar" to ArtistRole.GUEST)
    }

    @Test
    fun `reads the misspelled Tuesday and bills no act for a school's concert`() {
        val night = on("2027-01-19")

        night.title shouldBe "Jazzschule Berlin"
        night.subtitle shouldBe "Semesterabschlusskonzert · Teil 1"
        night.genre shouldBe null
        night.artists.shouldBeEmpty()
        on("2027-01-26").subtitle shouldBe "Semesterabschlusskonzert · Teil 2"
    }

    @Test
    fun `keeps a programme line that names no style in the subtitle`() {
        on("2027-02-27").subtitle shouldBe "The King of Cool"
        on("2027-02-27").genre shouldBe "Swing Boogie RnR"
    }

    @Test
    fun `takes the widest srcset size of a picture without a lightbox link`() {
        events.count { it.imageUrl == null } shouldBe 0
        on("2027-01-02").imageUrl shouldBe
            "https://image.jimcdn.com/app/cms/image/transf/dimension=398x10000:format=jpg/path/s1373c40d1679319c/image/id3684f00068346f2/version/1793433568/image.jpg"
    }

    @Test
    fun `skips a night whose date it cannot read`() {
        val html =
            """
            <div id="content_area"><div class="j-module n j-hgrid"><div class="cc-m-hgrid-column">
              <p><strong>Demnächst</strong></p><p><strong>Some Band<br/>Blues</strong></p>
            </div></div></div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl).shouldBeEmpty()
    }
}
