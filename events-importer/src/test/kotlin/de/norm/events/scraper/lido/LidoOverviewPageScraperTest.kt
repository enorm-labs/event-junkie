package de.norm.events.scraper.lido

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Uses a static HTML fixture with a representative mix of `article.event-ticket`
 * blocks: a concert with a support act, a party, a cancelled concert whose
 * subtitle appends a note after the support line, a "Public Viewing" with no
 * mappable type, and a sold-out concert.
 */
class LidoOverviewPageScraperTest {
    private val scraper = LidoOverviewPageScraper()
    private val baseUrl = "https://www.lido-berlin.de/"
    private lateinit var events: List<ScrapedEvent>

    @BeforeEach
    fun setUp() {
        events = scraper.scrape(fixtureDocument("lido/lido-overview.html", baseUrl), baseUrl)
    }

    private fun event(titleFragment: String): ScrapedEvent = events.first { it.title.contains(titleFragment, ignoreCase = true) }

    @Test
    fun `extracts all articles from the fixture`() {
        events shouldHaveSize 5
    }

    @Test
    fun `parses date, times, type and resolves the detail URL for a concert`() {
        val sorry = event("Sorry")
        sorry.eventType shouldBe "CONCERT"
        sorry.eventDate shouldBe LocalDate.of(2026, 6, 15)
        sorry.doorsTime shouldBe LocalTime.of(19, 0)
        sorry.startTime shouldBe LocalTime.of(20, 0)
        sorry.sourceUrl shouldBe "https://www.lido-berlin.de/events/2026-06-15-sorry"
        sorry.sourceId shouldBe "lido:2026-06-15-sorry"
    }

    // The site answers the same request in English about one time in three; production lost 103 of 104 door times to it (#2030).
    @Test
    fun `reads the door time from the English rendering`() {
        val html =
            """
            <html><body><article class="event-ticket" data-realdate="2026-09-30 18:30:00 +0200">
              <div class="event-ticket__meta__times">
                <div class="event-ticket__meta__times__time"><div class="event-ticket__meta__times__time__value">18:30</div><div class="event-ticket__meta__times__time__label">Doors</div></div>
                <div class="event-ticket__meta__times__time"><div class="event-ticket__meta__times__time__value">19:00</div><div class="event-ticket__meta__times__time__label">Start</div></div>
              </div>
              <div class="event-ticket__content__title"><a href="/events/2026-09-30-sorry">SORRY</a></div>
            </article></body></html>
            """.trimIndent()
        val scraped = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        scraped.doorsTime shouldBe LocalTime.of(18, 30)
        scraped.startTime shouldBe LocalTime.of(19, 0)
    }

    @Test
    fun `extracts the headliner and support act for a concert`() {
        event("Sorry").artists shouldContainExactly
            listOf(
                ScrapedArtist("SORRY", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("SNAKE ORANGE CAKE", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `parses the presenter as a promoter`() {
        event("Sorry").promoters shouldContainExactly listOf("Puschen")
        event("Sorry").promoterWebsites shouldBe mapOf("Puschen" to "http://www.puschen.net")
    }

    @Test
    fun `does not extract artists for a party`() {
        val party = event("Dynamit")
        party.eventType shouldBe "PARTY"
        party.artists.shouldBeEmpty()
    }

    @Test
    fun `flags a cancelled event and excludes the appended note from the support act`() {
        // The subtitle is "+ Support: JEFF CLARKE <br><br> ABGESAGT. …note…".
        // Only the support line must feed artist extraction — the note must not become an artist.
        val pangea = event("Together Pangea")
        pangea.status shouldBe "CANCELLED"
        pangea.artists shouldContainExactly
            listOf(
                ScrapedArtist("TOGETHER PANGEA", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("JEFF CLARKE", ArtistRole.SUPPORT)
            )
    }

    // The 2026-10-17 heavy-rock disco: a club night named in brackets, not an act.
    @Test
    fun `a club night named in brackets bills no act`() {
        val html =
            """
            <html><body><article class="event-ticket" data-realdate="2026-10-17 23:00:00 +0200">
              <div class="event-ticket__content__title"><a href="/events/2026-10-17-paranoid">P ▲ R ▲ N ● I ► (PARANOID CLUB)</a></div>
            </article></body></html>
            """.trimIndent()
        scraper
            .scrape(Jsoup.parse(html, baseUrl), baseUrl)
            .single()
            .artists
            .shouldBeEmpty()
    }

    // The XANDRIA subtitle on the 2026-10-11 overview (#3104).
    @Test
    fun `reads a support act from each subtitle line`() {
        val html =
            """
            <html><body><article class="event-ticket" data-realdate="2026-10-12 20:00:00 +0200">
              <div class="event-ticket__content__title"><a href="/events/2026-10-12-xandria">XANDRIA</a></div>
              <div class="event-ticket__content__subtitle">+ Special Guest: SEVEN SPIRES<br>+ Support: SECRET RULE</div>
            </article></body></html>
            """.trimIndent()
        val scraped = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        scraped.artists shouldContainExactly
            listOf(
                ScrapedArtist("XANDRIA", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("SEVEN SPIRES", ArtistRole.SUPPORT),
                ScrapedArtist("SECRET RULE", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `types a public-viewing screening as SCREENING and extracts no artists`() {
        val publicViewing = event("WM 2026")
        // Lido's "Public Viewing" category maps to SCREENING, so the football screening
        // is never treated as a concert and no headliner is minted from its title.
        publicViewing.eventType shouldBe "SCREENING"
        publicViewing.artists.shouldBeEmpty()
    }

    @Test
    fun `flags a sold-out event without changing its status`() {
        val soldOut = event("Public Enemy")
        soldOut.soldOut shouldBe true
        soldOut.status shouldBe "SCHEDULED"
    }

    // The 2026-09-16 home page: the teaser named the night's event, the article list began on the 18th (#1530).
    @Test
    fun `reads the teaser's event when the article list does not carry it`() {
        val html =
            """
            <html><body><div class="teaser"><div class="teaser__next-events"><div class="teaser__next-events__wrapper">
              <div class="teaser__next-events__wrapper__event">
                <div class="teaser__next-events__wrapper__event__date">
                  <div class="teaser__next-events__wrapper__event__date__label">Today</div>
                  <div class="teaser__next-events__wrapper__event__date__time">19:00</div>
                </div>
                <div class="teaser__next-events__wrapper__event__title teaser__next-events__wrapper__event__title--no-status">
                  <a href="/events/2026-09-16-vtoroi-ka-"><div class="boad-line board-line--0">VTOROI KA </div></a>
                </div>
              </div>
            </div></div></div>
            <article class="event-ticket" data-realdate="2026-09-18 19:00:00 +0200">
              <div class="event-ticket__content__title"><a href="/events/2026-09-18-perot--ching-">PEROTÁ CHINGÓ</a></div>
            </article>
            </body></html>
            """.trimIndent()
        val scraped = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)

        scraped.map { it.sourceId } shouldContainExactly listOf("lido:2026-09-18-perot--ching-", "lido:2026-09-16-vtoroi-ka-")
        val teased = scraped.last()
        teased.title shouldBe "VTOROI KA"
        teased.eventDate shouldBe LocalDate.of(2026, 9, 16)
        teased.doorsTime shouldBe LocalTime.of(19, 0)
        teased.sourceUrl shouldBe "https://www.lido-berlin.de/events/2026-09-16-vtoroi-ka-"
        teased.artists shouldContainExactly listOf(ScrapedArtist("VTOROI KA", ArtistRole.HEADLINER, titleDerived = true))
    }

    // The 2026-10-20 home page: the teaser's second line is the tour name, which cost Gus G his billing (#3637).
    @Test
    fun `bills a teaser's acts from its first line, not the tour name below it`() {
        val html =
            """
            <html><body>
              <div class="teaser__next-events__wrapper__event">
                <div class="teaser__next-events__wrapper__event__date__time">19:00</div>
                <div class="teaser__next-events__wrapper__event__title"><a href="/events/2026-10-20-ronnie-romero---gus-g"><div class="boad-line board-line--0">RONNIE ROMERO &amp; GUS G </div><div class="boad-line board-line--1">„Convergence Fest 2026" </div></a></div>
              </div>
            </body></html>
            """.trimIndent()

        val romero = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        romero.title shouldBe "RONNIE ROMERO & GUS G „Convergence Fest 2026\""
        romero.artists shouldContainExactly
            listOf(
                ScrapedArtist("RONNIE ROMERO", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("GUS G", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    // #3637: the 2027-02-04 and 2027-01-29 articles, a band with two members, and a name the `&` belongs to. The `+` line bills support.
    @Test
    fun `bills every act of a dashed co-bill and keeps a name with an ampersand whole`() {
        val html =
            """
            <html><body>
            <article class="event-ticket" data-realdate="2027-02-04 19:00:00 +0100">
              <div class="event-ticket__type__label">Konzert</div>
              <div class="event-ticket__content__title"><a href="/events/2027-02-04-bad-company-legacy---dave-colwell---robert-hart">BAD COMPANY LEGACY – Dave Colwell &amp; Robert Hart</a></div>
              <div class="event-ticket__content__subtitle">+ M.O.N.O.K.E.L.</div>
            </article>
            <article class="event-ticket" data-realdate="2027-01-29 19:00:00 +0100">
              <div class="event-ticket__type__label">Konzert</div>
              <div class="event-ticket__content__title"><a href="/events/2027-01-29-reverend-hardy-hardon---the-church-of-elvis">REVEREND HARDY HARDON &amp; THE CHURCH OF ELVIS</a></div>
              <div class="event-ticket__content__subtitle">„Kong of Rock’n'Roll Tour" + Support</div>
            </article>
            </body></html>
            """.trimIndent()

        val (badCompany, reverend) = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)

        badCompany.artists.map { it.name } shouldContainExactly listOf("BAD COMPANY LEGACY", "Dave Colwell", "Robert Hart", "M.O.N.O.K.E.L.")
        reverend.artists.map { it.name } shouldContainExactly listOf("REVEREND HARDY HARDON & THE CHURCH OF ELVIS")
    }

    @Test
    fun `adds nothing for a teaser the article list already carries`() {
        val html =
            """
            <html><body><div class="teaser__next-events__wrapper__event">
              <div class="teaser__next-events__wrapper__event__date__time">19:00</div>
              <div class="teaser__next-events__wrapper__event__title"><a href="/events/2026-09-18-perot--ching-"><div class="boad-line">PEROTÁ CHINGÓ </div><div class="boad-line">+ PAULA PRIETO </div></a></div>
            </div>
            <article class="event-ticket" data-realdate="2026-09-18 19:00:00 +0200">
              <div class="event-ticket__content__title"><a href="/events/2026-09-18-perot--ching-">PEROTÁ CHINGÓ</a></div>
            </article></body></html>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl) shouldHaveSize 1
    }

    @Test
    fun `stores the subtitle without the sold-out banner below it`() {
        val kayla = scraper.scrape(fixtureDocument("lido/lido-overview-sold-out-notice.html", baseUrl), baseUrl).single()

        kayla.subtitle shouldBe "„Sad Girl Summer TOUR 2026\" + Support: DANI LIA"
        kayla.soldOut shouldBe true
        kayla.artists shouldContainExactly
            listOf(
                ScrapedArtist("KAYLA SHYX", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("DANI LIA", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `drops a cancellation banner from the subtitle`() {
        event("Together Pangea").subtitle shouldBe "+ Support: JEFF CLARKE"
    }

    private fun article(
        title: String,
        subtitle: String,
        type: String = "Concert"
    ): ScrapedEvent {
        val html =
            """
            <html><body><article class="event-ticket" data-realdate="2027-09-30 19:00:00 +0200">
              <div class="event-ticket__content__title"><a href="/events/2027-09-30-new-waves-day-club-edition">$title</a></div>
              <div class="event-ticket__content__subtitle">$subtitle</div>
              <div class="event-ticket__type"><div class="event-ticket__type__label">$type</div></div>
            </article></body></html>
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
    }

    // The 2027-09-30 article on the 2026-12-05 home page (#6031).
    @Test
    fun `bills the acts of a Live line as headliners where the title is a night's name`() {
        val newWaves = article("NEW WAVES DAY CLUB EDITION", "Live: MOUTH ULCERS + THEN COMES SILENCE + THE DEPTHS")

        newWaves.eventType shouldBe "CONCERT"
        newWaves.subtitle shouldBe "Live: MOUTH ULCERS + THEN COMES SILENCE + THE DEPTHS"
        newWaves.artists shouldContainExactly
            listOf(
                ScrapedArtist("MOUTH ULCERS", ArtistRole.HEADLINER),
                ScrapedArtist("THEN COMES SILENCE", ArtistRole.HEADLINER),
                ScrapedArtist("THE DEPTHS", ArtistRole.HEADLINER)
            )
    }

    @Test
    fun `bills the Live line's acts before the support line's under a night's name`() {
        article("NEW WAVES DAY CLUB EDITION", "Live: MOUTH ULCERS + THEN COMES SILENCE<br>+ Support: THE DEPTHS").artists shouldContainExactly
            listOf(
                ScrapedArtist("MOUTH ULCERS", ArtistRole.HEADLINER),
                ScrapedArtist("THEN COMES SILENCE", ArtistRole.HEADLINER),
                ScrapedArtist("THE DEPTHS", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `leaves a Live line alone under a title that bills an act`() {
        article("XANDRIA", "Live: MOUTH ULCERS + THEN COMES SILENCE").artists shouldContainExactly
            listOf(ScrapedArtist("XANDRIA", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `leaves a Live line alone under a title that bills an act with support`() {
        article("XANDRIA", "Live: MOUTH ULCERS<br>+ Support: SECRET RULE").artists shouldContainExactly
            listOf(
                ScrapedArtist("XANDRIA", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("SECRET RULE", ArtistRole.SUPPORT)
            )
    }

    @Test
    fun `bills nobody from a Live line at a party`() {
        article("NEW WAVES DAY CLUB EDITION", "Live: MOUTH ULCERS + THEN COMES SILENCE", type = "Party").artists.shouldBeEmpty()
    }

    @Test
    fun `bills nobody from a Live line at a screening`() {
        val viewing = article("WM 2026 PUBLIC VIEWING", "Live: DEUTSCHLAND + CURAÇAO", type = "Public Viewing")

        viewing.eventType shouldBe "SCREENING"
        viewing.artists.shouldBeEmpty()
    }

    @Test
    fun `bills nobody from a Live line that names no act`() {
        article("NEW WAVES DAY CLUB EDITION", "Live:<br>„Convergence Fest 2027\"").artists.shouldBeEmpty()
    }

    @Test
    fun `gives the indie series its genre, which its page does not name (event 22819)`() {
        fun genreOf(title: String) =
            scraper
                .scrape(
                    Jsoup.parse(
                        """<article class="event-ticket" data-realdate="2027-06-04 23:00:00 +0200">
                        <div class="event-ticket__content__title"><a href="/events/2027-06-04-x">$title</a></div></article>""",
                        baseUrl
                    ),
                    baseUrl
                ).single()
                .genre

        genreOf("THE EARLY DAYS • LET'S DANCE TO JOY DIVISION") shouldBe "Indie"
        genreOf("SORRY") shouldBe null
    }
}
