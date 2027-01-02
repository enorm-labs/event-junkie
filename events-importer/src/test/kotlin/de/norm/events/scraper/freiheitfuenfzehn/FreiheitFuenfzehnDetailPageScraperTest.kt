package de.norm.events.scraper.freiheitfuenfzehn

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

class FreiheitFuenfzehnDetailPageScraperTest {
    private val scraper = FreiheitFuenfzehnDetailPageScraper()
    private val url = "https://freiheit15.com/kulturwelt/some-night"

    private fun listed(
        title: String,
        eventType: String,
        date: String = "2027-02-13",
        typeIsFallback: Boolean = true
    ) = ScrapedEvent(
        title = title,
        eventType = eventType,
        typeIsFallback = typeIsFallback,
        eventDate = LocalDate.parse(date),
        sourceUrl = url,
        sourceId = "freiheit_fuenfzehn:some-night"
    )

    private fun enriched(
        fixture: String,
        listed: ScrapedEvent
    ) = scraper.enrich(listed, fixtureDocument("freiheitfuenfzehn/freiheit-fuenfzehn-detail-$fixture.html", url)).shouldNotBeNull()

    @Test
    fun `the text leaves out the price footnote and the VIP lounge advert`() {
        val event = enriched("schlager-party", listed("Die Schlager Party", "PARTY", typeIsFallback = false))

        val text = event.description.shouldNotBeNull()
        text shouldStartWith "💃 Schlagerparty in der freiheit fünfzehn 🕺"
        text shouldEndWith "🔞 Einlass ab 18 Jahren"
        text shouldNotContain "Lounge"
        text shouldNotContain "Gebühren"
        event.status shouldBe "SCHEDULED"
        event.soldOut shouldBe false
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `a running order bills its DJs with their sets across midnight`() {
        val artists = enriched("altstadt-beats", listed("Altstadt Beats", "PARTY")).artists

        artists.map { it.name } shouldContainExactly listOf("DJ Ilja", "DJ MADZEE", "DJ R2V")
        artists.first().setStart shouldBe Instant.parse("2027-02-13T21:00:00Z")
        artists.last().setStart shouldBe Instant.parse("2027-02-14T01:30:00Z")
        artists.last().setEnd shouldBe Instant.parse("2027-02-14T03:00:00Z")
    }

    @Test
    fun `a DJ named at the decks is billed without a set`() {
        val artists = enriched("2000er-party", listed("2000er Party", "PARTY", typeIsFallback = false)).artists

        artists.map { it.name } shouldContainExactly listOf("DJ MADZEE")
        artists.single().setStart.shouldBeNull()
    }

    @Test
    fun `an author's dated night is a reading that bills the author`() {
        val event = enriched("kaminer", listed("Wladimir Kaminer", "PARTY", "2027-04-23"))

        event.eventType shouldBe "READING"
        event.typeIsFallback shouldBe false
        event.artists.map { it.name } shouldContainExactly listOf("Wladimir Kaminer")
    }

    @Test
    fun `a concert keeps its act and gets its text`() {
        val event = enriched("jailbreakers", listed("Jailbreakers", "CONCERT", "2027-01-16"))

        event.eventType shouldBe "CONCERT"
        event.artists.map { it.name } shouldContainExactly listOf("Jailbreakers")
        event.description.shouldNotBeNull() shouldContain "Bon Scott Ära"
    }

    @Test
    fun `the page's status and availability are read from its JSON-LD`() {
        val page =
            """
            <script type="application/ld+json">{"@graph": [{"@type": "Event", "name": "Jailbreakers",
            "eventStatus": "https://schema.org/EventCancelled", "offers": [{"@type": "Offer", "availability": "https://schema.org/SoldOut"}]}]}</script>
            <div class="event-type__description"><p>Rock</p></div>
            """.trimIndent()

        val event = scraper.enrich(listed("Jailbreakers", "CONCERT"), Jsoup.parse(page, url)).shouldNotBeNull()

        event.status shouldBe "CANCELLED"
        event.soldOut shouldBe true
    }

    @Test
    fun `an English text is read for the night it describes, not for last year's`() {
        fun english(fixture: String) = scraper.scrapeEnglishDescription(fixtureDocument("freiheitfuenfzehn/freiheit-fuenfzehn-detail-$fixture-en.html", url))

        english("new-wave-party").shouldNotBeNull() shouldContain "6 February 2027"
        english("super-bowl").shouldBeNull()
    }

    @Test
    fun `a page without a text enriches nothing`() {
        scraper.enrich(listed("Jailbreakers", "CONCERT"), Jsoup.parse("<main></main>", url)).shouldBeNull()
    }

    private fun night(
        title: String,
        eventType: String,
        text: String
    ) = scraper
        .enrich(
            listed(title, eventType, typeIsFallback = false),
            Jsoup.parse("""<div class="event-type__description">$text</div>""", url)
        ).shouldNotBeNull()

    private fun genreOf(
        title: String,
        text: String
    ) = night(title, "PARTY", "<p>$text</p>").genre

    @Test
    fun `reads the style of a party from the house's own phrases`() {
        enriched("schlager-party", listed("Die Schlager Party", "PARTY", typeIsFallback = false)).genre shouldBe "Schlager"
        enriched("altstadt-beats", listed("Altstadt Beats", "PARTY")).genre shouldBe "Electronic"
        enriched("2000er-party", listed("2000er Party", "PARTY", typeIsFallback = false)).genre.shouldBeNull()
        // Event 22778: the slogan is a joke, and the shared reader took Techno from it.
        genreOf("JECK ATTACK ! - Karneval", "BERLIN HAT TECHNO. KÖLN HAT KARNEVAL. Mit kölschen Hymnen und Mallorca-Sounds.") shouldBe "Schlager"
        genreOf("MALLE MEETS HÜTTENGAUDI", "Ballermann-Hits treffen auf Après-Ski-Klassiker") shouldBe "Schlager"
        genreOf("POP.arty", "Auf dem dritten Floor erwarten euch Afro Beats") shouldBe "Pop, Afrobeats"
        genreOf("Ballhaus Nacht", "getanzt wird bei Standard- und Lateinmusik") shouldBe "Latin"
        genreOf("Ballhaus Nacht", "Im Fokus: LindyHop / Boogie") shouldBe "Swing"
    }

    @Test
    fun `a slam bills its hosts`() {
        val slam = night("Poetry Slam", "READING", "<p>Der Wettstreit.</p><p>Moderation: Inke Sommerlang, Birdy &amp; Ortwin Bader-Iskraut</p>")

        slam.artists.map { it.name } shouldContainExactly listOf("Inke Sommerlang", "Birdy", "Ortwin Bader-Iskraut")
    }

    @Test
    fun `the text leaves out the button to the act's own site (event 22806)`() {
        enriched("jailbreakers", listed("Jailbreakers", "CONCERT", "2027-01-16")).description.shouldNotBeNull() shouldNotContain "Zur Webseite"
    }
}
