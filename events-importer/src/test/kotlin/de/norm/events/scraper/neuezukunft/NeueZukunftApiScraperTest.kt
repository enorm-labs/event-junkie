package de.norm.events.scraper.neuezukunft

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.plainMathAlphanumerics
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Parses a saved snapshot of Neue Zukunft's Elfsight Event Calendar boot response
 * (`core.service.elfsight.com/p/boot/?w=<widgetId>`). One-off entries come back as-is, past ones
 * included; dropping past-dated events is the persistence layer's concern (`EventUpsertService`)
 * and is tested there. Only the recurring entries depend on the date, so the clock is fixed at
 * 2026-10-01.
 */
class NeueZukunftApiScraperTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val scraper = NeueZukunftApiScraper(Clock.fixed(LocalDate.of(2026, 10, 1).atStartOfDay(berlin).toInstant(), berlin))

    private val events: List<ScrapedEvent> by lazy { scraper.scrape(fixtureText("neuezukunft/neuezukunft-api.json")) }

    private fun event(sourceId: String): ScrapedEvent = events.first { it.sourceId == sourceId }

    @Test
    fun `parses every event in the widget response`() {
        // 40 one-off entries, and 4 monthly series with 6 occurrences each in the 26-week horizon.
        events shouldHaveSize 64
    }

    @Test
    fun `expands each monthly series onto the nth Wednesday the widget renders`() {
        // The dates the live widget showed for October and November 2026, matching the descriptions:
        // "every 1st and 3rd Wednesday" and "every 2nd and 4th Wednesday" (#333).
        fun dates(title: String) =
            events
                .filter { it.title == title }
                .map { it.eventDate }
                .filter { it < LocalDate.of(2026, 12, 1) }
                .sorted()

        dates("Jazz After Dark") shouldContainExactly
            listOf(LocalDate.of(2026, 10, 7), LocalDate.of(2026, 10, 21), LocalDate.of(2026, 11, 4), LocalDate.of(2026, 11, 18))
        dates("Future Bash Reloaded") shouldContainExactly
            listOf(LocalDate.of(2026, 10, 14), LocalDate.of(2026, 10, 28), LocalDate.of(2026, 11, 11), LocalDate.of(2026, 11, 25))
    }

    @Test
    fun `gives a series occurrence a dated sourceId and drops the past ones`() {
        val first = events.filter { it.title == "Jazz After Dark" }.minBy { it.eventDate }

        first.sourceId shouldBe "neue_zukunft:161c9267-49e6-43a1-9bf9-8bb6805d10ca-2026-10-07"
        first.startTime shouldBe LocalTime.of(20, 30)
        events.filter { it.title == "Future Bash Reloaded" }.map { it.eventDate }.last() shouldBe LocalDate.of(2027, 3, 24)
    }

    @Test
    fun `maps all fields of a representative concert`() {
        val backengrillen = event("neue_zukunft:5f68aab9-d858-4cf9-894a-79aa287f5159")
        backengrillen.title shouldBe "Backengrillen + Stinking Lizaveta"
        backengrillen.eventType shouldBe "CONCERT"
        backengrillen.eventDate shouldBe LocalDate.of(2026, 7, 8)
        backengrillen.startTime shouldBe LocalTime.of(19, 0)
        backengrillen.ticketUrl shouldBe
            "https://www.eventbrite.de/e/usu-pres-backengrillen-refused-members-gustafsson-stinking-lizaveta-tickets-1985279206549"
        backengrillen.soldOut shouldBe false
        backengrillen.status shouldBe "SCHEDULED"
        backengrillen.imageUrl.shouldBeNull()
        backengrillen.sourceUrl shouldBe "https://neue-zukunft.org/konzerte.html"
        backengrillen.artists shouldContainExactly
            listOf(
                ScrapedArtist("Backengrillen", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Stinking Lizaveta", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    @Test
    fun `flattens the HTML description into paragraph-separated text`() {
        val description = event("neue_zukunft:5f68aab9-d858-4cf9-894a-79aa287f5159").description
        description.shouldStartWith("Unlimited Sonic Use presents:")
        // The nested <a> text survives and paragraph breaks become newlines, not run-together text.
        description shouldContain "https://backengrillen.bandcamp.com"
        description shouldContain "\n"
    }

    @Test
    fun `captures the sold-out flag and leaves no ticket URL for a Sold Out marker`() {
        val deadMoon = event("neue_zukunft:44ce48df-2ab5-46f0-bb23-87f27de8167e")
        deadMoon.soldOut shouldBe true
        // The "Sold Out!" action carries an empty link, so no ticket URL is stored.
        deadMoon.ticketUrl.shouldBeNull()
        deadMoon.status shouldBe "SCHEDULED"
    }

    @Test
    fun `classifies a festival title as FESTIVAL and extracts no headliner from it`() {
        val festival = event("neue_zukunft:d8796ac9-00d7-47fa-a651-1b2a6a217e8f")
        festival.title shouldBe "Festival Entre Trópicos"
        festival.eventType shouldBe "FESTIVAL"
        festival.artists.shouldBeEmpty()
        // A festival still keeps its ticket link.
        festival.ticketUrl shouldContain "dice.fm"
    }

    @Test
    fun `reads the cover image URL and splits a co-billed title into headliners`() {
        val tvod = event("neue_zukunft:1191ae02-f408-4e6b-89c3-151c6bb995a1")
        tvod.imageUrl.shouldStartWith("https://dice-media.imgix.net/attachments/2026-03-16/")
        tvod.artists shouldContainExactly
            listOf(
                ScrapedArtist("TVOD", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Twiggy", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    @Test
    fun `bills a band whose name opens with a number and a singular Year`() {
        // Event 3847, the widget's title on 2026-10-30: `13 Year Cicada` read as an anniversary and was dropped.
        headlinersFromTitle("13 Year Cicada + Teamwork").map { it.name } shouldContainExactly listOf("13 Year Cicada", "Teamwork")
    }

    @Test
    fun `drops the Im Anschluss label in front of the act that plays after`() {
        // The stored title; it billed `Im Anschlusz: Constant Disappointment` until V167 (#3415).
        headlinersFromTitle("Im Anschlusz: Constant Disappointment + Dosenstolz (feat. Tancred) + Mangel").map { it.name } shouldContainExactly
            listOf("Constant Disappointment", "Dosenstolz (feat. Tancred)", "Mangel")
        headlinersFromTitle("Im Anschluss: Constant Disappointment").map { it.name } shouldContainExactly
            listOf("Constant Disappointment")
        // Without its colon the phrase is left alone.
        headlinersFromTitle("Anschluss").map { it.name } shouldContainExactly listOf("Anschluss")
    }

    @Test
    fun `leaves optional fields null when the event omits them`() {
        val minimal = event("neue_zukunft:be410164-693a-475c-86fc-1aa49db2ff73")
        minimal.description.shouldBeNull()
        minimal.imageUrl.shouldBeNull()
        minimal.ticketUrl.shouldBeNull()
        minimal.soldOut shouldBe false
        minimal.artists shouldContainExactly
            listOf(
                ScrapedArtist("Daniela Ljungsberg", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Shaul Dahan", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    @Test
    fun `builds a stable sourceId prefixed from the widget event id`() {
        val backengrillen = event("neue_zukunft:5f68aab9-d858-4cf9-894a-79aa287f5159")
        backengrillen.sourceId shouldBe "neue_zukunft:5f68aab9-d858-4cf9-894a-79aa287f5159"
    }

    @Test
    fun `returns an empty list for a payload without widgets`() {
        scraper.scrape("""{"status":1,"data":{}}""").shouldBeEmpty()
    }

    @Test
    fun `returns an empty list for unparseable JSON`() {
        scraper.scrape("not json at all").shouldBeEmpty()
    }

    private fun imageOf(
        cover: String,
        gallery: String? = null
    ): String? {
        val images = gallery?.let { """{"url":"$it"}""" }.orEmpty()
        val json =
            """
            {"data":{"widgets":{"w":{"data":{"settings":{"events":[{
              "id":"0e0d296d-710e-4dc4-9b0e-809fec5d5f02","name":"Jazz After Dark",
              "start":{"type":"datetime","date":"2026-10-07","time":"20:00"},
              "coverImage":{"url":"$cover"},"images":[$images]
            }]}}}}}}
            """.trimIndent()
        return scraper.scrape(json).single().imageUrl
    }

    @Test
    fun `skips an expired Facebook cover and takes the gallery image, or none`() {
        // The cover of Jazz After Dark, trimmed: `oe` is 2026-06-21, before this class's clock (#7839).
        val expired = "https://scontent-fra5-2.xx.fbcdn.net/v/t39.30808-6/461494895_n.jpg?_nc_cat=109&oe=6A3865F4"
        val gallery = "https://files.elfsightcdn.com/eafe4a4d/jazz.jpg"

        imageOf(expired).shouldBeNull()
        imageOf(expired, gallery) shouldBe gallery
    }

    @Test
    fun `keeps a Facebook cover that has not expired or names no expiry, and another host's oe parameter`() {
        // 0x6B000000 is 2026-11-20.
        listOf(
            "https://scontent-fra5-2.xx.fbcdn.net/v/461494895_n.jpg?_nc_cat=109&oe=6B000000",
            "https://scontent-fra5-2.xx.fbcdn.net/v/461494895_n.jpg?_nc_cat=109",
            "https://dice-media.imgix.net/attachments/poster.jpg?oe=6A3865F4"
        ).forEach { imageOf(it) shouldBe it }
    }

    @Test
    fun `reads a free-entry button as the price note and a gallery image as the fallback poster`() {
        // The Herbstfest node from the widget on 2026-09-30, trimmed to the fields the scraper reads.
        val json =
            """
            {"data":{"widgets":{"w":{"data":{"settings":{"events":[{
              "id":"0e0d296d-710e-4dc4-9b0e-809fec5d5f02","name":"Herbstfest!",
              "start":{"type":"datetime","date":"2026-10-02","time":"16:00"},
              "actions":[{"type":"link","text":"Eintritt frei!","link":{"type":"url","value":""}}],
              "coverImage":null,
              "images":[{"url":"https://files.elfsightcdn.com/eafe4a4d/9dbf9c61/Herbstsfest-2026.jpg"}]
            }]}}}}}}
            """.trimIndent()
        val herbstfest = scraper.scrape(json).single()

        herbstfest.priceNote shouldBe "Eintritt frei!"
        herbstfest.ticketUrl.shouldBeNull()
        herbstfest.imageUrl shouldBe "https://files.elfsightcdn.com/eafe4a4d/9dbf9c61/Herbstsfest-2026.jpg"
        herbstfest.toEventEntity(venueId = 1L, venueSlug = "neue-zukunft", eventSourceId = 1L).free shouldBe true
        // The house's own fest is a party, and its name is not an act (#2271).
        herbstfest.eventType shouldBe "PARTY"
        herbstfest.artists.shouldBeEmpty()
    }

    // The venue bolds the acts, the date and the price where the text names them (#6023).
    @Test
    fun `keeps the bold of the description`() {
        val description = event("neue_zukunft:5f68aab9-d858-4cf9-894a-79aa287f5159").description!!
        description shouldContain "**"
        stripMarkupOrNull(description) shouldBe description.replace("**", "")
    }

    // Every description strips to the words it stored before #6023. The old text kept a no-break space where the new
    // one has a space, and a `<br>` can now end a line where a paragraph ended, so the comparison ignores spacing. The
    // old text is stripped too: a handle in it, `@_h__c__s_`, already reads as an italic pair, in both texts alike.
    @Test
    fun `strips the markup to the plain description stored before`() {
        val descriptions =
            SCRAPER_JSON
                .readTree(fixtureText("neuezukunft/neuezukunft-api.json"))
                .findValues("description")
                .filter { it.isString }
                .map { it.asString() }
        descriptions.size shouldBe 44
        descriptions.forEach { html ->
            stripMarkupOrNull(neueZukunftDescription(html))?.replace(SPACING, " ") shouldBe
                stripMarkupOrNull(htmlParagraphText(html)?.let(::plainMathAlphanumerics))?.replace(SPACING, " ")
        }
    }

    // Event 17309 (Fauna): the widget separates its paragraphs with `</div><br><div>`.
    @Test
    fun `drops a ticket table pasted from a ticket shop`() {
        // Event 17304: the shop's table ran together as one line above the band's text.
        val html =
            "<div><strong>Tickets – THEO VANDENHOFF</strong></div><br><div>PreiskategoriePreisAnzahl&nbsp;<span>Stehplatz</span>22,40 €12345678910</div>" +
                "<br><div><strong>Informationen</strong></div><br><div>The sullen yet danceable post-punk of Theo Vandenhoff.</div>"

        withoutTicketShopPaste(neueZukunftDescription(html)) shouldBe "The sullen yet danceable post-punk of Theo Vandenhoff."
        withoutTicketShopPaste("Tickets – bald\n\nInformationen") shouldBe "Tickets – bald\n\nInformationen"
    }

    @Test
    fun `ends a paragraph at a div followed by a br`() {
        neueZukunftDescription("<div>The <strong>Gothenburg</strong> collective.</div><br><div>Combining beats.</div>") shouldBe
            "The **Gothenburg** collective.\n\nCombining beats."
        neueZukunftDescription("<div>One line<br>and the next</div>") shouldBe "One line\nand the next"
        neueZukunftDescription("Plain text\n\nwithout tags") shouldBe "Plain text\n\nwithout tags"
    }

    // Event 5123 (Lemongrab): the widget stresses the acts in Unicode bold italic letters.
    @Test
    fun `writes the fake bold italic letters as markup`() {
        neueZukunftDescription(
            "<div><span>Lemongrab and MILK ME present.<br><br>𝙇𝙚𝙢𝙤𝙣𝙜𝙧𝙖𝙗<br>Lemongrab is a garage punk 4-piece.</span></div>"
        ) shouldBe
            "Lemongrab and MILK ME present.\n\n**_Lemongrab_**\nLemongrab is a garage punk 4-piece."
    }

    @Test
    fun `reads the promoter from an opening presents credit in the fixture`() {
        event("neue_zukunft:5f68aab9-d858-4cf9-894a-79aa287f5159").promoters shouldContainExactly listOf("Unlimited Sonic Use")
    }

    // Event 17296 (Donkey Kid): the credit closes the text, and it stays in the description.
    @Test
    fun `reads the co-promoters of a closing presented-by line`() {
        val description = neueZukunftDescription("<div>Er bricht mit alten Mustern.</div><br><div>Presented by ByteFM, Bedroomdisco &amp; Picky Magazine</div>")
        neueZukunftPromoters(description) shouldContainExactly listOf("ByteFM", "Bedroomdisco", "Picky Magazine")
        description shouldContain "Presented by ByteFM"
        neueZukunftPromoters("Text.\n\npresented by Swamp Conspiracy") shouldContainExactly listOf("Swamp Conspiracy")
    }

    @Test
    fun `reads the promoters of a presents line, bold or plural`() {
        neueZukunftPromoters("**DUSTOWN** presents:\n\nHEAVY PSYCH SOUNDS Fest") shouldContainExactly listOf("DUSTOWN")
        neueZukunftPromoters("Crunch Tapes & Positive Transmitter present:\n\nGlimmer") shouldContainExactly
            listOf("Crunch Tapes", "Positive Transmitter")
    }

    @Test
    fun `a bare presented-by line takes the next line, and the house is no promoter`() {
        neueZukunftPromoters("Doors 19:30 h\n\nPresented by\nDOOM IN BLOOM") shouldContainExactly listOf("DOOM IN BLOOM")
        neueZukunftPromoters("Presented by\nNew Future").shouldBeEmpty()
    }

    @Test
    fun `prose that presents an album or a show names no promoter`() {
        neueZukunftPromoters("Teresa Riemann presents her new solo album 'Can I stare at you publicly?'").shouldBeEmpty()
        neueZukunftPromoters("Das Wiener Kollektiv TAKESHI'S CASHEW präsentiert am 30.10.2026 ihr neues Album.").shouldBeEmpty()
        neueZukunftPromoters("Die Show wird präsentiert von Rausgegangen, Picky Magazine & ByteFM.").shouldBeEmpty()
        neueZukunftPromoters("Greyzone presents - Sold Out!").shouldBeEmpty()
        neueZukunftPromoters(null).shouldBeEmpty()
    }

    private companion object {
        val SPACING = Regex("""[\s\u00A0]+""")
    }
}
