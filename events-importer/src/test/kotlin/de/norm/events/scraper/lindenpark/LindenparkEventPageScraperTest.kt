package de.norm.events.scraper.lindenpark

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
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

/** Unit tests for [LindenparkEventPageScraper], against saved event pages. */
class LindenparkEventPageScraperTest {
    private val scraper = LindenparkEventPageScraper()

    private fun row(title: String) =
        ScrapedEvent(
            title = title,
            eventType = EventType.CONCERT.name,
            typeIsFallback = true,
            eventDate = LocalDate.of(2027, 6, 11),
            sourceUrl = "https://lindenpark.de/events/x/",
            sourceId = "lindenpark:x"
        )

    private fun read(
        name: String,
        title: String
    ) = scraper.read(row(title), fixtureDocument("lindenpark/lindenpark-$name.html", "https://lindenpark.de/events/$name/")).shouldNotBeNull()

    @Test
    fun `a concert takes its clocks, prices and ticket shop from the page`() {
        val page = read("castle-rat", "CASTLE RAT – ‚Summon The Beasts‘ European Tour 2027")
        val event = page.event

        page.outOfScope.shouldBeNull()
        event.startTime shouldBe LocalTime.of(20, 0)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.pricePresale shouldBe BigDecimal("28.00")
        event.priceBoxOffice shouldBe BigDecimal("34.00")
        event.ticketUrl shouldBe "https://lindenpark-ticketshop.reservix.de/p/reservix/group/559805"
        event.eventType shouldBe EventType.CONCERT.name
        event.typeIsFallback shouldBe false
        event.imageUrl.shouldNotBeNull() shouldStartWith "https://lindenpark.de/wp-content/uploads/"
        event.description.shouldNotBeNull() shouldStartWith "Castle Rat is a Medieval Fantasy Metal band"
        event.artists.map { it.name } shouldBe listOf("CASTLE RAT")
    }

    @Test
    fun `a party takes its type and an outside promoter from the page`() {
        val event = read("x-mas-party", "POTSDAMS GROßE X-MAS PARTY").event

        event.eventType shouldBe EventType.PARTY.name
        event.startTime shouldBe LocalTime.of(22, 0)
        event.pricePresale shouldBe BigDecimal("9.00")
        event.priceBoxOffice shouldBe BigDecimal("20.00")
        event.promoters shouldBe listOf("After Hours")
        event.promoterWebsites shouldBe mapOf("After Hours" to "https://after-hours.events/")
        event.priceNote.shouldNotBeNull() shouldContain "Early Bird 9,00€ / Regulär 12,00€"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `a tiered presale stores its lowest tier with every tier in the note, and the DJ at the decks is billed (event 18035)`() {
        val event = read("depeche-mode-party", "DEPECHE MODE PARTY – Waiting for the Night").event

        event.eventType shouldBe EventType.PARTY.name
        event.pricePresale shouldBe BigDecimal("8")
        event.priceBoxOffice shouldBe BigDecimal("16.00")
        event.priceNote shouldBe "Vorverkauf: 12€ Normalpreis / 8€ Studierende (zzgl. Geb.) · Eintritt Abendkasse: 16,00 €"
        event.artists.map { it.name to it.role } shouldBe listOf("DJ HEIKO K" to ArtistRole.DJ)
    }

    @Test
    fun `a party bills the DJ its text credits, and one presale price has no note (event 18013)`() {
        val event = read("silvester-sause", "SILVESTER SAUSE 2026").event

        event.pricePresale shouldBe BigDecimal("20.00")
        event.priceNote.shouldBeNull()
        event.artists.map { it.name to it.role } shouldBe listOf("DJ Pasi" to ArtistRole.DJ)
    }

    @Test
    fun `a party's DJ list ends at a comma, und, an exclamation mark or a word in lower case`() {
        fun djs(description: String) =
            scraper
                .read(row("PARTY"), inlinePage("Party", description))
                .shouldNotBeNull()
                .event.artists
                .map { it.name }

        djs("<p><strong>AN DEN DECKS: DJ A-Ha, Lady B und DJ C!</strong></p>") shouldBe listOf("DJ A-Ha", "Lady B", "DJ C")
        djs("<p>Mit DJ Rengo und DJ Katjuscha tanzen wir bis zum Morgen.</p>") shouldBe listOf("DJ Rengo", "DJ Katjuscha")
        djs("<p>Party mit DJ Pasi.</p>") shouldBe listOf("DJ Pasi")
        djs("<p>Mit einem DJ und Musik von gestern.</p>").shouldBeEmpty()
        djs("<p>Die große Party des Jahres!</p>").shouldBeEmpty()
    }

    @Test
    fun `a concert's text does not bill a DJ`() {
        scraper
            .read(row("CASTLE RAT"), inlinePage("Konzert", "<p>Danach Aftershow mit DJ Pasi.</p>"))
            .shouldNotBeNull()
            .event.artists
            .map { it.name } shouldBe listOf("CASTLE RAT")
    }

    @Test
    fun `a comedy night is typed by its category`() {
        val event = read("caveman", "CAVEMAN – „Du sammeln. Ich jagen!“").event

        event.eventType shouldBe EventType.COMEDY.name
        event.promoters shouldBe listOf("d2m Berlin")
    }

    @Test
    fun `the main organiser is the promoter, and the house is none`() {
        read("kinderfasching", "LKC FASCHING – 48. Faschingssession – KINDERFASCHING").event.promoters shouldBe listOf("LKC Babelsberg")

        val house =
            Jsoup.parse(
                """<div class="mec-wrap"><article class="mec-single-event"><div class="mec-single-event-organizer">
                  <dd class="mec-organizer"><h6>Lindenpark Potsdam</h6></dd></div></article></div>"""
            )
        scraper
            .read(row("X"), house)
            .shouldNotBeNull()
            .event.promoters
            .shouldBeEmpty()
    }

    @Test
    fun `a house night takes an outside promoter from Weitere Veranstalter, and a page without a Veranstalter box stores none`() {
        fun promoters(organizers: String) =
            scraper
                .read(row("X"), Jsoup.parse("""<div class="mec-wrap"><article class="mec-single-event">$organizers</article></div>"""))
                .shouldNotBeNull()
                .event
                .let { it.promoters to it.promoterWebsites }

        val house = """<div class="mec-single-event-organizer"><dd class="mec-organizer"><h6>Lindenpark Potsdam</h6></dd></div>"""

        fun additional(name: String) =
            """<div class="mec-single-event-additional-organizers"><div class="mec-single-event-additional-organizer">
              <dd class="mec-organizer"><h6>$name</h6></dd></div></div>"""

        promoters(house + additional("LCC Productions")) shouldBe (listOf("LCC Productions") to emptyMap())
        promoters(house + additional("Lindenpark Potsdam")) shouldBe (emptyList<String>() to emptyMap())
        promoters("") shouldBe (emptyList<String>() to emptyMap())
    }

    @Test
    fun `the Kinder category marks a show for children`() {
        val sukini = read("sukini", "SUKINI").event
        sukini.eventType shouldBe EventType.CONCERT.name
        sukini.features.map { it.feature } shouldBe listOf(EventFeature.FOR_CHILDREN)

        read("kinderfasching", "LKC FASCHING – 48. Faschingssession – KINDERFASCHING").event.features.map { it.feature } shouldBe
            listOf(EventFeature.FOR_CHILDREN)
    }

    @Test
    fun `a sold-out label marks the night sold out`() {
        val event = read("weihnachtszaubershow", "WEIHNACHTSZAUBERSHOW MIT FELIX WOHLFARTH").event

        event.soldOut shouldBe true
        event.eventType shouldBe EventType.SHOW.name
    }

    @Test
    fun `a Kostenfrei label marks a night without a price box free (event 20063)`() {
        val event = read("kino-kostenfrei", "LINDENKINO & BAR – DAS FILMHIGHTLIGHT DES MONATS").event

        event.free shouldBe true
        event.pricePresale.shouldBeNull()
        event.priceBoxOffice.shouldBeNull()
        event.priceNote.shouldBeNull()
        event.eventType shouldBe EventType.SCREENING.name
        event.startTime shouldBe LocalTime.of(19, 30)
        event.doorsTime shouldBe LocalTime.of(19, 0)
    }

    @Test
    fun `a free-entry label counts only as a whole and beside no price above zero`() {
        fun free(
            label: String,
            vararg prices: String
        ) = scraper
            .read(row("X"), labelledPage(label, prices.toList()))
            .shouldNotBeNull()
            .event.free

        free("Kostenfrei") shouldBe true
        free("18+, KOSTENFREI") shouldBe true
        free("Eintritt frei") shouldBe true
        free("Kostenfrei", "Vorverkauf:", "Eintritt Abendkasse: 0,00 €") shouldBe true
        free("Kostenfrei", "Vorverkauf:", "Eintritt Abendkasse: 5,00 €") shouldBe false
        free("Kostenfrei", "Eintritt: 5,00 €") shouldBe false
        free("Kostenfrei (zzgl. Parkeintritt)") shouldBe false
        free("18+") shouldBe false
        free("NEU") shouldBe false
    }

    private fun labelledPage(
        label: String,
        prices: List<String>
    ) = Jsoup.parse(
        """
        <div class="mec-wrap"><div class="mec-single-event">
          <div class="mec-event-cost">${prices.joinToString("") { "<dd class=\"mec-events-event-cost\">$it</dd>" }}</div>
          <div class="mec-single-event-label"><dl><dd>$label</dd></dl></div>
        </div></div>
        """.trimIndent()
    )

    @Test
    fun `a market and a competition with a starter fee are out of scope`() {
        read("flohmarkt", "FAMILIENFLOHMARKT").outOfScope.shouldNotBeNull() shouldContain "Flohmarkt"
        read("xmas-battle", "Crossover X-MAS Battle 2026").outOfScope.shouldNotBeNull() shouldContain "starter"
    }

    @Test
    fun `builder shortcodes do not reach the text`() {
        read("xmas-battle", "Crossover X-MAS Battle 2026").event.description.shouldNotBeNull() shouldNotContain "fusion_"
    }

    @Test
    fun `a video's consent box does not reach the text`() {
        read("castle-rat", "CASTLE RAT – ‚Summon The Beasts‘ European Tour 2027").event.description.shouldNotBeNull() shouldNotContain "YouTube"
    }

    @Test
    fun `the text keeps the venue's bold, and the billing reads it plain (event 18051)`() {
        val event =
            scraper
                .read(
                    row("APFELTRAUM & ENGERLING"),
                    inlinePage("Konzert", "<p>DAS Doppelkonzert!</p><p><strong>Engerling</strong></p>")
                ).shouldNotBeNull()
                .event

        event.description shouldBe "DAS Doppelkonzert!\n\n**Engerling**"
        event.artists.map { it.name } shouldBe listOf("APFELTRAUM", "ENGERLING")
    }

    @Test
    fun `a comedy night bills the act its title opens with (event 18053)`() {
        val page = inlinePage("Comedy", "<p>SERAPHINA KALZE · JETZT FETZT!</p><p>Im Pflegealltag geht es humorvoll zu, erklärt Seraphina.</p>")

        scraper
            .read(row("SERAPHINA KALZE – JETZT FETZT!"), page)
            .shouldNotBeNull()
            .event.artists
            .map { it.name } shouldBe listOf("SERAPHINA KALZE")
        val docs = inlinePage("Comedy", "<p>Die Pubertäts-Docs Jan Muster und Max Muster.</p>")
        scraper
            .read(row("DIE PUBERTÄTS-DOCS – „Chill mal!“"), docs)
            .shouldNotBeNull()
            .event.artists
            .shouldBeEmpty()
    }

    private fun inlinePage(
        category: String,
        description: String
    ) = Jsoup.parse(
        """
        <div class="mec-wrap"><div class="mec-single-event">
          <div class="mec-single-event-category"><a rel="tag">$category</a></div>
          <div class="mec-single-event-description">$description
            <div class="fusion-video"><div class="fusion-privacy-placeholder"><div class="fusion-privacy-label">Aus datenschutzrechtlichen Gründen
            benötigt YouTube Ihre Einwilligung um geladen zu werden.</div><button>Akzeptieren</button></div></div>
          </div>
        </div></div>
        """.trimIndent(),
        "https://lindenpark.de/events/x/"
    )

    @Test
    fun `a bracketed special guest is billed as support`() {
        read("kyles-tolone", "Kyles Tolone – Youth Revisited Tour 2026/27 (+ Special Guest: Paul Holland)").event.artists.map { it.name } shouldBe
            listOf("Kyles Tolone", "Paul Holland")
    }

    @Test
    fun `a page without a calendar event gives nothing`() {
        scraper.read(row("X"), Jsoup.parse("<main></main>")).shouldBeNull()
    }
}
