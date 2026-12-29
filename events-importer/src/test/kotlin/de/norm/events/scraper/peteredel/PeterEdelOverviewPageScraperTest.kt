package de.norm.events.scraper.peteredel

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.isForChildren
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContainDuplicates
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Driven by the `/events/` page of 2026-12-29: 47 cards, house nights and outside promoters, prices not yet announced, a
 * free concert, presales not yet open, seven children's concerts on one day, and both spellings of the live podcast.
 * Hand-built cards cover what the live page does not show: a sold-out, cancelled or postponed night, an uncategorised
 * one, the categories `tanz,konzert` and `vortrag`, and the artist rules.
 */
class PeterEdelOverviewPageScraperTest {
    private val scraper = PeterEdelOverviewPageScraper()
    private val baseUrl = "https://www.peteredel.de/events/"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureDocument("peteredel/peteredel-overview.html", baseUrl), baseUrl)
    }

    private fun event(slug: String): ScrapedEvent = events.single { it.sourceUrl == "$baseUrl$slug/" }

    /** One card with the given text and `data-types`; an empty [types] leaves the type to the fallbacks. */
    private fun card(
        title: String,
        subtitle: String? = null,
        blurb: String? = null,
        types: String = "",
        statusText: String = "Tickets verfügbar!",
        status: String = "tickets-verfuegbar"
    ): ScrapedEvent =
        scraper
            .scrape(
                Jsoup.parse(
                    """<ul><li class="card-event" data-start-date="2026-12-20" data-status="$status" data-types="$types">
                       |<div class="card-event__badge"><span class="card-event__badge-time">20:00</span></div>
                       |<div class="card-event__content"><div class="card-event__status">$statusText</div>
                       |<h3 class="card-event__title"><a href="/events/night-00001/" class="card-event__title-link">$title</a></h3>
                       |${subtitle?.let { """<p class="card-event__subtitle">$it</p>""" }.orEmpty()}
                       |${blurb?.let { """<p class="card-event__description">$it</p>""" }.orEmpty()}
                       |</div></li></ul>
                    """.trimMargin(),
                    baseUrl
                ),
                baseUrl
            ).single()

    @Test
    fun `reads every card in listing order`() {
        events shouldHaveSize 47
        events.first().eventDate shouldBe LocalDate.of(2026, 12, 30)
        events.first().title shouldBe "KINDERPHILHARMONIE - Klassik für Kleine (0-18 Monate)"
        events.last().eventDate shouldBe LocalDate.of(2027, 10, 12)
        events.map { it.sourceId }.shouldNotContainDuplicates()
    }

    @Test
    fun `parses every field of a concert card`() {
        val event = event("flower-face-00004")
        event.title shouldBe "Flower Face"
        event.subtitle shouldBe "'Kill the Muse'-Tour 2027"
        event.eventDate shouldBe LocalDate.of(2027, 4, 13)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.eventType shouldBe "CONCERT"
        event.typeIsFallback shouldBe false
        event.sourceId shouldBe "peter_edel:flower-face-00004"
        event.imageUrl shouldBe "https://www.peteredel.de/assets/images/events/00004.webp"
        event.pricePresale shouldBe BigDecimal("27.00")
        // The card shows `0.00 €` for a box office not yet announced; the event page says TBA.
        event.priceBoxOffice.shouldBeNull()
        event.free shouldBe false
        event.promoters shouldContainExactly listOf("LOFT Concerts")
        event.artists shouldContainExactly listOf(ScrapedArtist("Flower Face", ArtistRole.HEADLINER, titleDerived = true))
        event.soldOut shouldBe false
        event.status shouldBe "SCHEDULED"
    }

    @Test
    fun `reads both prices and credits no promoter for a house night`() {
        val event = event("after-work-videodome-100274")
        event.pricePresale shouldBe BigDecimal("11.34")
        event.priceBoxOffice shouldBe BigDecimal("15.00")
        event.promoters.shouldBeEmpty()
        event.eventType shouldBe "PARTY"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `marks the sold-out card`() {
        val event = card("Das große Advents-Rudelsingen", types = "konzert", statusText = "Ausverkauft", status = "ausverkauft")
        event.soldOut shouldBe true
        event.status shouldBe "SCHEDULED"
        events.count { it.soldOut } shouldBe 0
    }

    @Test
    fun `keeps a card whose presale has not opened scheduled`() {
        val event = event("switch-104238")
        event.soldOut shouldBe false
        event.status shouldBe "SCHEDULED"
        event.pricePresale shouldBe BigDecimal("15.00")
    }

    @Test
    fun `marks the free concert free and leaves an unannounced price unpriced`() {
        val free = event("schubert-und-beethoven-zwei-romantiker-104484")
        free.free shouldBe true
        free.pricePresale.shouldBeNull()
        free.priceBoxOffice.shouldBeNull()
        val unannounced = event("klavierfest-berlin-weissensee-2027-94390")
        unannounced.free shouldBe false
        unannounced.pricePresale.shouldBeNull()
        events.count { it.free } shouldBe 1
    }

    @Test
    fun `keeps three children's concerts of one title on one day apart`() {
        val sameTitle = events.filter { it.title == "KINDERPHILHARMONIE - Klassik für Kleine (1-3 Jahre)" }
        sameTitle shouldHaveSize 3
        sameTitle.map { it.eventDate }.distinct() shouldContainExactly listOf(LocalDate.of(2026, 12, 30))
        sameTitle.map { it.startTime } shouldContainExactly
            listOf(LocalTime.of(10, 0), LocalTime.of(15, 0), LocalTime.of(17, 15))
    }

    @Test
    fun `marks the kinder category and the children's concerts as for children`() {
        events.filter { it.isForChildren }.map { it.title }.distinct() shouldContainExactly
            listOf(
                "KINDERPHILHARMONIE - Klassik für Kleine (0-18 Monate)",
                "KINDERPHILHARMONIE - Klassik für Kleine (3-7 Jahre)",
                "KINDERPHILHARMONIE - Klassik für Kleine (1-3 Jahre)",
                "Hops & Hopsi",
                // No `kinder` category: the title's `für Kinder` marks it.
                "Familienkonzert - Schubertiade für Kinder"
            )
        events.count { it.isForChildren } shouldBe 10
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // `lesung,party`: the first category wins.
            "bad-meditators-club-00008 | READING",
            "woher-wohin-veronika-fischer-persoenlich-00006 | READING",
            // `livepodcast` and `live-podcast`: the venue spells it both ways.
            "mama-leisa-100878 | READING",
            "luca-leander-wolz-104669 | READING",
            "fil-00007 | COMEDY",
            "sinatra-and-the-swingin-ladies-101106 | CONCERT",
            "tanztee-im-peter-edel-100137 | PARTY"
        ]
    )
    fun `types a card from the venue's own categories`(
        slug: String,
        type: String
    ) {
        event(slug).eventType shouldBe type
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            // A swing ball is a party.
            "tanz,konzert | PARTY",
            "vortrag | READING"
        ]
    )
    fun `types a hand-built card from a category the live page lacks`(
        types: String,
        type: String
    ) {
        card("Something", types = types).eventType shouldBe type
    }

    @Test
    fun `reads the styles a dance café names`() {
        event("sonntagsschoen-00017").genre shouldBe "Indie, Wave"
    }

    @Test
    fun `reads the decade a party names as its genre`() {
        event("gays-and-friends-00016").genre shouldBe "90s"
    }

    @Test
    fun `types a screening by its title over the venue's live-podcast category and bills its guest`() {
        val screening = event("secret-screening-mit-beau-miles-00018")

        screening.eventType shouldBe EventType.SCREENING.name
        screening.artists shouldContainExactly listOf(ScrapedArtist("Beau Miles", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `bills the guest of an evening and of a talk, and the talk's host as support`() {
        event("bad-meditators-club-00008").artists shouldContainExactly
            listOf(ScrapedArtist("Michael Curse Kurth", ArtistRole.HEADLINER, titleDerived = true))
        event("woher-wohin-veronika-fischer-persoenlich-00006").artists shouldContainExactly
            listOf(
                ScrapedArtist("Veronika Fischer", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Kai Suttner", ArtistRole.SUPPORT, titleDerived = true)
            )
    }

    @Test
    fun `bills the guest a host meets as the headliner and the host as support (#7644)`() {
        event("buchgespraeche-00014").artists shouldContainExactly
            listOf(
                ScrapedArtist("Arne Semsrott", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Sören Benn", ArtistRole.SUPPORT, titleDerived = true)
            )
        event("neu-zeit-104127").artists shouldContainExactly listOf(ScrapedArtist("Gabriele Gysi", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `strips an academic title from a meeting's sides and drops a side left with one word`() {
        card("Gesprächsreihe", "Dr. Muster trifft Prof. Anna Beispiel", types = "gespräch").artists shouldContainExactly
            listOf(ScrapedArtist("Anna Beispiel", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `bills a host alone as the headliner`() {
        card("Klubgespräch", "Moderiert von Anna Muster", types = "gespräch").artists shouldContainExactly
            listOf(ScrapedArtist("Anna Muster", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `bills FIL off his card`() {
        event("fil-00007").artists shouldContainExactly listOf(ScrapedArtist("FIL", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `reads the blurb a card carries`() {
        event("erika-vikman-101942").description?.startsWith("Erika Vikman is one of Finland") shouldBe true
        event("flower-face-00004").description.shouldBeNull()
    }

    @Test
    fun `strips the cancelled marker from the title and reads the cancelled ticket line`() {
        val marked = card("Ein sehr langer Abend mit vielen Gästen und noch mehr Liedern aus fünf Jahrzehnten [Abgesagt!]", types = "konzert")
        marked.title shouldBe "Ein sehr langer Abend mit vielen Gästen und noch mehr Liedern aus fünf Jahrzehnten"
        marked.status shouldBe "CANCELLED"
        card("Wolf Parade", statusText = "Leider abgesagt!", types = "konzert").status shouldBe "CANCELLED"
    }

    @Test
    fun `marks the date a show left as postponed and strips the marker`() {
        val event = card("SONNTAGSSCHÖN [Achtung: Terminverschiebung!]", "Indie &amp; Wave Tanzcafé", types = "party")
        event.title shouldBe "SONNTAGSSCHÖN"
        event.status shouldBe "POSTPONED"
    }

    @Test
    fun `drops a night for invited guests only`() {
        val document =
            Jsoup.parse(
                """<ul><li class="card-event" data-start-date="2026-12-20" data-types="party">
                   |<h3><a class="card-event__title-link" href="/events/x-1/">Firmenfeier</a></h3>
                   |<p class="card-event__subtitle">Geschlossene Gesellschaft</p></li></ul>
                """.trimMargin(),
                baseUrl
            )
        scraper.scrape(document, baseUrl).shouldBeEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "2026-13-40"])
    fun `skips a card without a usable date`(date: String) {
        val document =
            Jsoup.parse(
                """<ul><li class="card-event" data-start-date="$date"><a class="card-event__title-link" href="/events/x-1/">Night</a></li></ul>""",
                baseUrl
            )
        scraper.scrape(document, baseUrl).shouldBeEmpty()
    }

    @Test
    fun `skips a card without an event page`() {
        val document = Jsoup.parse("""<ul><li class="card-event" data-start-date="2026-12-20"><h3>Night</h3></li></ul>""", baseUrl)
        scraper.scrape(document, baseUrl).shouldBeEmpty()
    }

    @Test
    fun `accepts a card announced without prices or a subtitle`() {
        val event = card("Something")
        event.pricePresale.shouldBeNull()
        event.priceBoxOffice.shouldBeNull()
        event.subtitle.shouldBeNull()
        event.promoters.shouldBeEmpty()
        event.eventType shouldBe "OTHER"
        event.typeIsFallback shouldBe true
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '"',
        value = [
            "FIL'S TESTSHOWS | Rohe neue Scherze und unfertige Songs | probiert Fil neue Witze und Lieder aus. | COMEDY",
            "Rudelsingen - Das Original aus Münster | | Wir singen gemeinsam die größten Hits. | CONCERT",
            "Miriam Davoudvandi | Das können wir uns nicht leisten - Tour 2026 | Mit ihrem Buch bringt sie ihre Geschichte auf die Bühne. | READING",
            "Sip & Smash X Sublime | | Das PETER EDEL wird zum sportlichsten Dancefloor der Stadt. | PARTY",
            "Something | | Ein Abend aus Varieté und Konzert. | SHOW",
            "Something | | Seine neue Show, live erlebbar. | OTHER",
            "Hops & Hopsi | Hops, der Oberkellner | | OTHER"
        ]
    )
    fun `types an uncategorised card from its own words`(
        title: String,
        subtitle: String?,
        blurb: String?,
        type: String
    ) {
        card(title, subtitle, blurb).eventType shouldBe type
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '\'',
        value = [
            "Wolf Parade | 20 Jahre \"Apologies to the Queen Mary\" | Wolf Parade",
            "Veljanov - Shanderilan Tour | | Veljanov",
            "Wolf Parade - EU/UK-Tour 2027 | Europe Tour 2027 | Wolf Parade",
            "Klassische Adventsmatinée - mit Yannick Rafalimanana | Vorfestliche Klänge | Yannick Rafalimanana"
        ]
    )
    fun `bills a concert's act from a tour, a quoted work in the subtitle or a closing mit`(
        title: String,
        subtitle: String?,
        act: String
    ) {
        card(title, subtitle, types = "konzert").artists.map { it.name } shouldContainExactly listOf(act)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Yannicks Salon | konzert",
            "Die schönsten Lieder der Zwanziger und Dreißiger Jahre - Tour | konzert",
            "Tanztee im PETER EDEL - \"Die goldenen Zwanziger\" | tanz"
        ]
    )
    fun `bills no act for a format title or a party`(
        title: String,
        types: String
    ) {
        card(title, types = types).artists.shouldBeEmpty()
    }

    @Test
    fun `returns no events for a page without cards`() {
        scraper.scrape(Jsoup.parse("<html><body><main></main></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }
}
