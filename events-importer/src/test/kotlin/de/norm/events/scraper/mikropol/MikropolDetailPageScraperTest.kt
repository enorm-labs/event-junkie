package de.norm.events.scraper.mikropol

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Uses real detail-page snapshots: a fully-populated sold-out concert (support,
 * description, image, ticket link), a cancelled show, a relocated show whose title prefix
 * is stripped, a plain concert with no support act, a free night with a zero door price, and a
 * title that repeats its support act.
 */
class MikropolDetailPageScraperTest {
    private val scraper = MikropolDetailPageScraper()

    private fun parse(
        fixture: String,
        url: String
    ): ScrapedEvent? = scraper.scrape(fixtureDocument("mikropol/$fixture", url), url)

    @Test
    fun `parses all detail fields for a fully populated sold-out concert`() {
        val url = "https://mikropol-berlin.de/event/2026-07-14-house-of-protection/"
        val event = parse("mikropol-detail-soldout.html", url).shouldNotBeNull()

        event.title shouldBe "HOUSE OF PROTECTION"
        event.eventType shouldBe "CONCERT"
        event.eventDate shouldBe LocalDate.of(2026, 7, 14)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.status shouldBe "SCHEDULED"
        event.soldOut shouldBe true
        event.sourceUrl shouldBe url
        event.sourceId shouldBe "mikropol:2026-07-14-house-of-protection"
        event.subtitle shouldBe "support: noise of the voiceless"
        event.description.shouldNotBeNull() shouldStartWith "House of Protection"
        // Each paragraph of the description is a line of its own (#4778).
        event.description
            .shouldNotBeNull()
            .lines()
            .size shouldBeGreaterThan 1
        event.imageUrl shouldBe "https://mikropol-berlin.de/wp-content/uploads/2026/04/house-of-protection-berlin-333x500-1.webp"
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.eventim.de/"
        event.artists shouldBe
            listOf(
                ScrapedArtist("HOUSE OF PROTECTION", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("noise of the voiceless", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `cuts a support act the title repeats from the headliner`() {
        val url = "https://mikropol-berlin.de/event/2026-11-14-tomas-tulpe/"
        val event = parse("mikropol-detail-support-in-title.html", url).shouldNotBeNull()

        event.title shouldBe "tomas tulpe DJANE SHEENA"
        event.artists shouldBe
            listOf(
                ScrapedArtist("tomas tulpe", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("djane sheena", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `bills a support act whose name holds a conjunction as one act (#4507)`() {
        val url = "https://mikropol-berlin.de/event/2027-02-09-comastatic/"
        val html =
            """<html><body><h1 class="entry-title">comastatic</h1>
            <h2 class="support">support: all to get her + down and out</h2>
            </body></html>"""
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.subtitle shouldBe "support: all to get her + down and out"
        event.artists shouldBe
            listOf(
                ScrapedArtist("comastatic", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("all to get her", ArtistRole.SUPPORT),
                ScrapedArtist("down and out", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `bills a band whose name holds a conjunction as one headliner (#7151)`() {
        val url = "https://mikropol-berlin.de/event/2027-12-03-inge-heinz/"
        val html = """<html><body><h1 class="entry-title">INGE & HEINZ</h1></body></html>"""
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.artists shouldBe listOf(ScrapedArtist("INGE & HEINZ", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `keeps a title that is only the support act or holds it inside a word`() {
        withoutTrailingSupport("DJANE SHEENA", "support: djane sheena") shouldBe "DJANE SHEENA"
        withoutTrailingSupport("Superhans", "support: Hans") shouldBe "Superhans"
        withoutTrailingSupport("Band A Band B", "support: Band B, Other") shouldBe "Band A"
        withoutTrailingSupport("Band A", null) shouldBe "Band A"
    }

    @Test
    fun `reads the cancelled status from the badge`() {
        val url = "https://mikropol-berlin.de/event/2026-07-25-vowws/"
        val event = parse("mikropol-detail-cancelled.html", url).shouldNotBeNull()

        event.title shouldBe "Vowws"
        event.status shouldBe "CANCELLED"
        event.soldOut shouldBe false
        event.artists shouldBe listOf(ScrapedArtist("Vowws", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `strips the relocation prefix from the title and reads it as a relocated status`() {
        val url = "https://mikropol-berlin.de/event/2026-07-16-verlegt-in-den-frannz-club-culture-wars/"
        val event = parse("mikropol-detail-relocated.html", url).shouldNotBeNull()

        event.title shouldBe "CULTURE WARS"
        event.status shouldBe "RELOCATED"
        event.artists shouldBe listOf(ScrapedArtist("CULTURE WARS", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `parses a plain concert with no support act`() {
        val url = "https://mikropol-berlin.de/event/2026-07-17-dueja/"
        val event = parse("mikropol-detail-simple.html", url).shouldNotBeNull()

        event.title shouldBe "DUEJA"
        event.subtitle shouldBe null
        event.startTime shouldBe LocalTime.of(20, 0)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.description.shouldNotBeNull() shouldStartWith "Schwarz und Rosa"
        event.artists shouldBe listOf(ScrapedArtist("DUEJA", ArtistRole.HEADLINER, titleDerived = true))
    }

    // The credit sits above the title as "<promoter> presents:"; a page without one stores none (#1532).
    @Test
    fun `reads the promoter credit above the title`() {
        val url = "https://mikropol-berlin.de/event/2026-09-17-dice/"
        val event = parse("mikropol-detail-promoter.html", url).shouldNotBeNull()

        event.title shouldBe "Dice"
        event.promoters shouldBe listOf("Trinity Music")
        val coPromoted =
            fixtureText("mikropol/mikropol-detail-promoter.html")
                .replace("Trinity Music presents:", "DRIFT &amp; Puschen presents:")
        scraper.scrape(Jsoup.parse(coPromoted, url), url)!!.promoters shouldBe listOf("DRIFT", "Puschen")
        parse("mikropol-detail-simple.html", "https://mikropol-berlin.de/event/2026-07-14-house-of-protection/")
            .shouldNotBeNull()
            .promoters shouldBe emptyList()
    }

    @Test
    fun `reads the door price and flags a free night`() {
        val url = "https://mikropol-berlin.de/event/2026-10-05-grosse-hip-hop-offensive-17/"
        val event = parse("mikropol-detail-free.html", url).shouldNotBeNull()

        event.title shouldBe "Große Hip Hop Offensive 17"
        event.priceBoxOffice shouldBe BigDecimal("0.00")
        event.pricePresale shouldBe null
        event.free shouldBe true
    }

    // The venue bolds act names and a lineup (#5983).
    @Test
    fun `keeps the bold of the notes`() {
        val event = parse("mikropol-detail-free.html", "https://mikropol-berlin.de/event/2026-10-05-grosse-hip-hop-offensive-17/").shouldNotBeNull()

        event.description.shouldNotBeNull() shouldContain "**Graf Fidi**"
    }

    @Test
    fun `reads a free-entry phrase the notes set in bold`() {
        val url = "https://mikropol-berlin.de/event/2026-10-06-x/"
        val html =
            """<html><body><h1 class="entry-title">X</h1>
            <div class="eventnotes"><p>Eintritt: <b>frei</b></p></div>
            </body></html>"""
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.description shouldBe "Eintritt: **frei**"
        event.free shouldBe true
    }

    // The free-entry rule reads the plain copy, so every fixture reads the words it read before #5983.
    @Test
    fun `strips the markup to the plain text the readers read before`() {
        val notes = FIXTURES.mapNotNull { fixtureDocument("mikropol/mikropol-detail-$it.html", "https://mikropol-berlin.de/").selectFirst("div.eventnotes") }
        notes.mapNotNull { it.descriptionText(keepMarkup = true) }.count { "**" in it } shouldBeGreaterThan 3
        notes.forEach { stripMarkupOrNull(it.descriptionText(keepMarkup = true)) shouldBe it.descriptionText() }
    }

    @Test
    fun `stores no price when the door price slot is empty`() {
        val event = parse("mikropol-detail-simple.html", "https://mikropol-berlin.de/event/2026-07-17-dueja/").shouldNotBeNull()

        event.priceBoxOffice shouldBe null
        event.free shouldBe false
    }

    @Test
    fun `reads a paid door price`() {
        val url = "https://mikropol-berlin.de/event/2026-10-05-paid/"
        val html =
            """<html><body><h1 class="entry-title">Paid</h1>
            <div class="event-details"><div><b>Beginn:</b> 20:00</div><div><br><b>Abendkasse:</b> 15,50&nbsp;€</div></div>
            </body></html>"""
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.priceBoxOffice shouldBe BigDecimal("15.50")
        event.free shouldBe false
    }

    @Test
    fun `reads a Fest as a festival with its run's end date and bills no act, as event 14865`() {
        val url = "https://mikropol-berlin.de/event/2027-01-08-berlin-bowie-fest-2027/"
        val html =
            """<html><body><h1 class="entry-title">Berlin Bowie Fest 2027</h1>
            <div class="event-details"><span class="eventdates">8.01.2027 - 10.01.2027</span><div><b>Beginn:</b> 19:00</div></div>
            <div class="eventnotes"><p>TANGERINE DREAM will headline BERLIN BOWIE FEST.</p></div>
            </body></html>"""
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.eventType shouldBe EventType.FESTIVAL.name
        event.eventDate shouldBe LocalDate.of(2027, 1, 8)
        event.endDate shouldBe LocalDate.of(2027, 1, 10)
        event.artists shouldBe emptyList()
    }

    @Test
    fun `bills a festival's programme list, its feat guests and its DJs, as event 16865`() {
        val url = "https://mikropol-berlin.de/event/2027-01-10-berlin-bowie-fest-2027/"
        val html =
            """<html><body><h1 class="entry-title">Berlin Bowie Fest 2027</h1>
            <div class="event-details"><span class="eventdates">8.01.2027 - 10.01.2027</span></div>
            <div class="eventnotes"><p>The festival brings together musicians from Krautrock and post-punk.</p>
            <p><strong>The festival programme includes:</strong></p>
            <p><b>Tangerine Dream</b><br />
            <b>Hahn Solo &amp; Friends</b><br />
            <b>I&#8217;m Waiting For You</b> feat Anika &amp; Avishag Cohen Rodrigues<br />
            <b>Lust For Live<br />
            </b>feat The Ringbahn Passengers<br />
            <b>St. Monika</b></p>
            <p><strong>DJs</strong><br />
            <b>DJs Sonic Sisters Society</b><br />
            <b>Art Decade</b></p>
            <p><em>PLEASE NOTE THAT THE <strong>BERLIN BOWIE FEST</strong> IS TAKING PLACE ON TWO DAYS IN TWO VENUES</em></p>
            </div></body></html>"""
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.eventType shouldBe EventType.FESTIVAL.name
        event.artists shouldBe
            listOf(
                ScrapedArtist("Tangerine Dream"),
                ScrapedArtist("Hahn Solo"),
                ScrapedArtist("I’m Waiting For You"),
                ScrapedArtist("Anika", ArtistRole.GUEST),
                ScrapedArtist("Avishag Cohen Rodrigues", ArtistRole.GUEST),
                ScrapedArtist("Lust For Live"),
                ScrapedArtist("The Ringbahn Passengers", ArtistRole.GUEST),
                ScrapedArtist("St. Monika"),
                ScrapedArtist("Sonic Sisters Society", ArtistRole.DJ),
                ScrapedArtist("Art Decade", ArtistRole.DJ)
            )
    }

    @Test
    fun `a one-day show keeps no end date and stays a concert`() {
        val event = parse("mikropol-detail-simple.html", "https://mikropol-berlin.de/event/2026-07-17-dueja/").shouldNotBeNull()

        event.eventType shouldBe EventType.CONCERT.name
        event.endDate shouldBe null
    }

    @Test
    fun `returns null for a page without an event title`() {
        val url = "https://mikropol-berlin.de/event/missing/"
        scraper.scrape(Jsoup.parse("<html><body></body></html>", url), url) shouldBe null
    }

    private companion object {
        val FIXTURES = listOf("cancelled", "free", "promoter", "relocated", "simple", "soldout", "support-in-title")
    }
}
