package de.norm.events.scraper.bflat

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class BFlatEventPageScraperTest {
    private val scraper = BFlatEventPageScraper()

    private fun listed(
        slug: String,
        title: String,
        artists: List<String> = emptyList()
    ) = ScrapedEvent(
        title = title,
        eventType = "CONCERT",
        eventDate = LocalDate.of(2027, 1, 1),
        startTime = LocalTime.of(21, 0),
        sourceUrl = "https://b-flat-berlin.de/events/$slug",
        sourceId = "b_flat:$slug",
        artists = artists.map { ScrapedArtist(it) }
    )

    private fun enrich(
        fixture: String,
        event: ScrapedEvent
    ) = scraper.enrich(event, fixtureDocument("bflat/$fixture", event.sourceUrl)).shouldNotBeNull()

    @Test
    fun `reads the style, the doors time, both blurbs and the full price`() {
        val denim = enrich("bflat-event-emily-intsiful.html", listed("denim", "Emily Intsiful Band DENIM", listOf("Emily Intsiful Band DENIM")))

        denim.genre shouldBe "Afrojazz, Soul"
        denim.doorsTime shouldBe LocalTime.of(20, 0)
        denim.startTime shouldBe LocalTime.of(21, 0)
        denim.priceBoxOffice shouldBe BigDecimal("30")
        denim.free shouldBe false
        denim.description!! shouldStartWith "Emily Intsiful (voc, lyric leder)"
        denim.description shouldContain "DENIM ist mehr als eine Band"
        denim.description shouldNotContain "DENIM is more than"
        denim.descriptionAlt!! shouldContain "DENIM is more than just a band"
        denim.description shouldNotContain "30/25"
        denim.artists.map { it.name } shouldContainExactly listOf("Emily Intsiful Band DENIM")
    }

    @Test
    fun `takes the night's own clocks over the page's tag`() {
        val silvester = enrich("bflat-event-silvester.html", listed("silvester", "Emily Intsiful Band DENIM", listOf("Emily Intsiful Band DENIM")))

        silvester.doorsTime shouldBe LocalTime.of(21, 0)
        silvester.startTime shouldBe LocalTime.of(22, 0)
        silvester.priceBoxOffice shouldBe BigDecimal("35")
    }

    @Test
    fun `bills the line-up of a tribute night, whose title names no act`() {
        val burrell = enrich("bflat-event-kenny-burrell.html", listed("burrell", "Kenny Burrell – Midnight Blue: A Tribute"))

        burrell.genre shouldBe "Hardbop Jazz"
        burrell.artists.map { it.name } shouldContainExactly listOf("Gur Liraz", "Tal Balshai", "Giacomo Tagliavia", "Heinrich Köbberling")
        burrell.priceBoxOffice shouldBe BigDecimal("20")
    }

    @Test
    fun `bills the host a jam session names in its text (event 22475)`() {
        val jam = enrich("bflat-event-jamsession.html", listed("jam", "Robins Nest - Jamsession"))

        jam.genre.shouldBeNull()
        jam.artists shouldContainExactly listOf(ScrapedArtist("Robin Draganiç", ArtistRole.HEADLINER))
        jam.description!! shouldStartWith "die legendäre Jam Session mit Robin Draganiç"
        jam.descriptionAlt.shouldBeNull()
        jam.priceBoxOffice shouldBe BigDecimal("3")
    }

    @Test
    fun `keeps a big band's sectioned line-up as text, not as acts`() {
        val fete = enrich("bflat-event-fete-bigband.html", listed("fete", "FETE Bigband feat. Mette Nadja (voc)", listOf("FETE Bigband")))

        fete.genre shouldBe "Bigband Jazz"
        fete.artists.map { it.name } shouldContainExactly listOf("FETE Bigband")
        fete.description!! shouldStartWith "Reeds: Otto Hirte"
        fete.descriptionAlt!! shouldContain "The FETE Big Band"
    }

    @Test
    fun `writes an ellipsis between two styles as a comma, and drops one at the end`() {
        val page =
            Jsoup.parse(
                """
                <article class="eventitem"><div class="sqs-html-content">
                  <p>Soul Jazz…Groove Jazz…</p><p>Doors open: 20:00 – Concert: 21:00</p><p>Lionel Haas - piano</p>
                </div></article>
                """.trimIndent()
            )

        scraper.enrich(listed("blowing-front", "Blowing Front"), page)?.genre shouldBe "Soul Jazz, Groove Jazz"
    }

    @Test
    fun `yields null for a page without the event article`() {
        scraper.enrich(listed("gone", "Gone"), Jsoup.parse("<html><body></body></html>")).shouldBeNull()
    }
}
