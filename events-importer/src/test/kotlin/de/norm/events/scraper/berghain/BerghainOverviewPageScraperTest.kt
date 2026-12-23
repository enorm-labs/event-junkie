package de.norm.events.scraper.berghain

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stripArtistSuffix
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * Unit tests for [BerghainOverviewPageScraper], parsing saved snapshots of both
 * source pages that share the template: the main `/de/program/` page (Berghain
 * building floors → parties) and the `/de/program/kantine-am-berghain/`
 * concert-hall page. The clock is pinned before every fixture event so the
 * past-event cutoff keeps them all.
 */
class BerghainOverviewPageScraperTest {
    private val clock: Clock = Clock.fixed(Instant.parse("2026-07-01T00:00:00Z"), ZoneOffset.UTC)
    private val scraper = BerghainOverviewPageScraper(clock)

    private val berghainUrl = "https://www.berghain.berlin/de/program/"
    private val kantineUrl = "https://www.berghain.berlin/de/program/kantine-am-berghain/"

    @Test
    fun `parses every event block on the main program page`() {
        val events = scraper.scrape(fixtureDocument("berghain/berghain-overview.html", berghainUrl), berghainUrl)
        events shouldHaveSize 21
    }

    @Test
    fun `parses a fully-populated club-floor event as a DJ party`() {
        val events = scraper.scrape(fixtureDocument("berghain/berghain-overview.html", berghainUrl), berghainUrl)
        val event = events.first { it.title == "BUTOH Batorū" }

        event.eventDate shouldBe LocalDate.of(2026, 7, 16)
        event.doorsTime.shouldBeNull()
        event.startTime shouldBe LocalTime.of(21, 0)
        event.eventType shouldBe EventType.PARTY.name
        event.genre shouldBe "Techno"
        event.sourceUrl shouldBe "https://www.berghain.berlin/de/event/80835/"
        event.sourceId shouldBe "berghain:80835"
        // Each act is tagged with the floor (stage) it plays, and the one billed `Live` performs.
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("Hurricane Alexander", ArtistRole.LIVE, "Berghain"),
                ScrapedArtist("Amanda Mussi", ArtistRole.DJ, "Berghain"),
                ScrapedArtist("Magna Pia", ArtistRole.DJ, "Berghain"),
                ScrapedArtist("X TiN", ArtistRole.DJ, "Berghain")
            )
    }

    @Test
    fun `parses every event block on the Kantine page as concerts with doors and start times`() {
        val events = scraper.scrape(fixtureDocument("berghain/kantine-overview.html", kantineUrl), kantineUrl)
        events shouldHaveSize 46

        val event = events.first { it.sourceId == "kantine_am_berghain:82242" }
        event.title shouldBe "Lenge"
        event.eventDate shouldBe LocalDate.of(2026, 7, 17)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.eventType shouldBe EventType.CONCERT.name
        // The Kantine concert hall hosts varied bills, so its floor yields no genre default.
        event.genre.shouldBeNull()
        event.artists shouldContainExactly listOf(ScrapedArtist("Lenge", ArtistRole.HEADLINER, "Kantine am Berghain"))
    }

    @Test
    fun `tags each act with the floor it plays across a multi-floor event`() {
        val html =
            """
            <html><body>
              <a href="/de/event/9/">
                <p>Samstag <span class="font-bold">25.07.2026</span> beginn 23:59</p>
                <h2>Klubnacht</h2>
                <h3>Berghain</h3>
                <h4><span class="font-bold"><span>Marcel Dettmann</span></span></h4>
                <h3>Panorama Bar</h3>
                <h4><span class="font-bold"><span>Ryan Elliott</span> <span class="uppercase">b2b</span> <span>Tama Sumo</span></span></h4>
              </a>
            </body></html>
            """.trimIndent()
        val events = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl)

        events shouldHaveSize 1
        // A multi-floor night joins its distinct floor genres in listing order.
        events.first().genre shouldBe "Techno, House"
        // Each act carries its own floor as stage; the Panorama Bar b2b splits into two DJs.
        events.first().artists shouldContainExactly
            listOf(
                ScrapedArtist("Marcel Dettmann", ArtistRole.DJ, "Berghain"),
                ScrapedArtist("Ryan Elliott", ArtistRole.DJ, "Panorama Bar"),
                ScrapedArtist("Tama Sumo", ArtistRole.DJ, "Panorama Bar")
            )
    }

    // The venue also writes the join inside the name span, where no marker class reaches it (#1759).
    @Test
    fun `splits a back-to-back slot the venue wrote inside one name span`() {
        val html =
            """
            <html><body>
              <a href="/de/event/80845/">
                <p>Donnerstag <span class="font-bold">24.09.2026</span> beginn 22:00</p>
                <h2>Terenor</h2>
                <h3>Säule</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">KĀ</span>
                    <span class="text-sm font-bold uppercase">Live</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Agata B2B Cunt Remember</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Egregore B2B Jolly</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        // Five performers on one floor, not three. The prose names all five, KĀ is billed `Live`, and each `B2B` is a pair (#5753).
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("KĀ", ArtistRole.LIVE, "Säule"),
                ScrapedArtist("Agata", ArtistRole.DJ, "Säule"),
                ScrapedArtist("Cunt Remember", ArtistRole.DJ, "Säule", b2bWithPrevious = true),
                ScrapedArtist("Egregore", ArtistRole.DJ, "Säule"),
                ScrapedArtist("Jolly", ArtistRole.DJ, "Säule", b2bWithPrevious = true)
            )
    }

    // Kantine am Berghain joins two acts in one name span with a padded `+` (#1844).
    @Test
    fun `splits two acts the venue joined with a plus inside one name span`() {
        val html =
            """
            <html><body>
              <a href="/de/event/80900/">
                <p>Sonntag <span class="font-bold">27.09.2026</span> beginn 20:00</p>
                <h2>Caramelo</h2>
                <h3>Kantine am Berghain</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Dicken45 + Benito</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, kantineUrl), kantineUrl).single()

        event.artists.map { it.name } shouldContainExactly listOf("Dicken45", "Benito")
    }

    // The duo `@` with its origin and label: the comma split once stored `4AD)` as an act (#3793).
    @Test
    fun `a comma inside brackets bills no second act`() {
        val html =
            """
            <html><body>
              <a href="/de/event/81917/">
                <p>Montag <span class="font-bold">23.11.2026</span> tür 19:00 beginn 20:00</p>
                <h2>@ (US, 4AD)</h2>
                <h3>Kantine am Berghain</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">@ (US, 4AD)</span>
                    <span class="text-sm md:text-md font-bold uppercase">Live</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, kantineUrl), kantineUrl).single()

        event.artists.map { it.name } shouldContainExactly listOf("@")
        event.artists.map { stripArtistSuffix(it.name) } shouldContainExactly listOf("@")
    }

    // The four slots of event 81811, verbatim: a fashion market and a talk were billed as headliners (#4506).
    @Test
    fun `a quoted programme item bills no act and leaves the live acts their role`() {
        val html =
            """
            <html><body>
              <a href="/de/event/81811/">
                <p>Mittwoch <span class="font-bold">18.11.2026</span> tür 19:00 beginn 20:00</p>
                <h2>Thérèse</h2>
                <h3>Kantine am Berghain</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Another Nguyen</span>
                    <span class="text-sm md:text-md  font-bold uppercase">Live</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Thérèse</span>
                    <span class="text-sm md:text-md  font-bold uppercase">Live</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">"The sense of fashion"</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">"Where are the asiandescent artists in the western music industry?"</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, kantineUrl), kantineUrl).single()

        event.artists.map { it.name } shouldContainExactly listOf("Another Nguyen", "Thérèse")
        event.artists.map { it.role } shouldContainExactly listOf(ArtistRole.HEADLINER, ArtistRole.HEADLINER)
    }

    // Production stored `Booty Carrell DJ (Vinyl) Warm-up + Party` as one act (#1843).
    @Test
    fun `drops Kantine's slot description after a name`() {
        val html =
            """
            <html><body>
              <a href="/de/event/80901/">
                <p>Freitag <span class="font-bold">02.10.2026</span> beginn 20:00</p>
                <h2>Soul Night</h2>
                <h3>Kantine am Berghain</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Booty Carrell DJ (Vinyl) Warm-up + Party</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, kantineUrl), kantineUrl).single()

        event.artists.map { it.name } shouldContainExactly listOf("Booty Carrell")
    }

    // The marker is the venue saying the act performs, and it sits inside that act's wrapper (#1787).
    @Test
    fun `bills an act marked Live as live and leaves the rest of the floor DJs`() {
        val html =
            """
            <html><body>
              <a href="/de/event/82270/">
                <p>Dienstag <span class="font-bold">13.10.2026</span> beginn 20:00</p>
                <h2>Krallice</h2>
                <h3>Berghain</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Krallice</span>
                    <span class="text-sm font-bold uppercase">Live</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Marcel Dettmann</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        // A band and a DJ on one bill, told apart by the only place the venue publishes it.
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("Krallice", ArtistRole.LIVE, "Berghain"),
                ScrapedArtist("Marcel Dettmann", ArtistRole.DJ, "Berghain")
            )
        // One DJ keeps it a club night, with the floor's genre.
        event.eventType shouldBe EventType.PARTY.name
        event.genre shouldBe "Techno"
    }

    // Every act billed `Live` is a concert on a club floor: a band's debut, not a Techno party (#3151).
    @Test
    fun `types a night of only live acts a concert with headliners and no floor genre`() {
        val html =
            """
            <html><body>
              <a href="/de/event/82270/">
                <p>Dienstag <span class="font-bold">13.10.2026</span> tür 19:00 beginn 20:00</p>
                <h2>Krallice</h2>
                <h3>Berghain</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Krallice</span>
                    <span class="text-sm font-bold uppercase">Live</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Rashad Becker</span>
                    <span class="text-sm font-bold uppercase">Live</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        event.eventType shouldBe EventType.CONCERT.name
        event.genre.shouldBeNull()
        event.sourceId shouldBe "berghain:82270"
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("Krallice", ArtistRole.HEADLINER, "Berghain"),
                ScrapedArtist("Rashad Becker", ArtistRole.HEADLINER, "Berghain")
            )
    }

    // Event 83200 bills four DJs with no `Live` label, where every other Kantine night labels its acts.
    @Test
    fun `types a Kantine night with no act billed Live a party with DJs`() {
        val html =
            """
            <html><body>
              <a href="/de/event/83200/">
                <p>Samstag <span class="font-bold">23.01.2027</span> tür 19:30 beginn 19:30</p>
                <h2>Berlin Club Animalz</h2>
                <h3>Kantine am Berghain</h3>
                <h4>
                  <span class="font-bold"><span class="xs:whitespace-no-wrap">Buday</span>, </span>
                  <span class="font-bold"><span class="xs:whitespace-no-wrap">Cheetah</span>, </span>
                  <span class="font-bold"><span class="xs:whitespace-no-wrap">Joey</span>, </span>
                  <span class="font-bold"><span class="xs:whitespace-no-wrap">Novex</span></span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, kantineUrl), kantineUrl).single()

        event.eventType shouldBe EventType.PARTY.name
        event.genre.shouldBeNull()
        event.sourceId shouldBe "kantine_am_berghain:83200"
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Buday", "Cheetah", "Joey", "Novex").map { it to ArtistRole.DJ }
    }

    // One `Live` act keeps a Kantine night a concert, and its support acts stay headliners.
    @Test
    fun `keeps a Kantine night with one act billed Live a concert`() {
        val html =
            """
            <html><body>
              <a href="/de/event/82079/">
                <p>Sonntag <span class="font-bold">01.11.2026</span> tür 19:00 beginn 20:00</p>
                <h2>Flowgeist</h2>
                <h3>Kantine am Berghain</h3>
                <h4>
                  <span class="font-bold"><span>Flowgeist</span><span class="uppercase">Live</span>,</span>
                  <span class="font-bold"><span>Pareal</span></span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, kantineUrl), kantineUrl).single()

        event.eventType shouldBe EventType.CONCERT.name
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Flowgeist" to ArtistRole.HEADLINER, "Pareal" to ArtistRole.HEADLINER)
    }

    // The Kantine listing on 2026-11-12 named Ciarán's concert (event 13777) only in its heading.
    @Test
    fun `bills a Kantine concert without a lineup its title's act`() {
        val html =
            """
            <html><body>
              <a href="/de/event/83041/">
                <p>Mittwoch <span class="font-bold">03.03.2027</span> tür 19:00 beginn 20:00</p>
                <h2>Ciarán (Bearface)</h2>
                <h3>Kantine am Berghain</h3>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, kantineUrl), kantineUrl).single()

        event.title shouldBe "Ciarán (Bearface)"
        event.eventType shouldBe EventType.CONCERT.name
        event.artists.map { it.name to it.role } shouldContainExactly listOf("Ciarán" to ArtistRole.HEADLINER)
        event.artists.single().stage shouldBe "Kantine am Berghain"
    }

    // A night with no lineup has no act to type it by, so the floor decides.
    @Test
    fun `keeps a club night without a lineup a party`() {
        val html =
            """
            <html><body>
              <a href="/de/event/94003/">
                <p>Samstag <span class="font-bold">25.07.2026</span> beginn 23:59</p>
                <h2>Klubnacht</h2>
                <h3>Panorama Bar</h3>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        event.eventType shouldBe EventType.PARTY.name
        event.genre shouldBe "House"
        event.artists.shouldBeEmpty()
    }

    // The venue wrote five DJs of one night into a single name span; the span was stored as one act.
    @Test
    fun `a comma inside a name span separates the performers of one slot`() {
        val html =
            """
            <html><body>
              <a href="/de/event/94001/">
                <p>Freitag <span class="font-bold">25.09.2026</span> beginn 23:59</p>
                <h2>wsnwg</h2>
                <h3>Berghain</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Rødhåd, Dasha Rush, Megan Leber, Speedy J, UFO95</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("R\u00f8dh\u00e5d", ArtistRole.DJ, "Berghain"),
                ScrapedArtist("Dasha Rush", ArtistRole.DJ, "Berghain"),
                ScrapedArtist("Megan Leber", ArtistRole.DJ, "Berghain"),
                ScrapedArtist("Speedy J", ArtistRole.DJ, "Berghain"),
                ScrapedArtist("UFO95", ArtistRole.DJ, "Berghain")
            )
    }

    // A `Live` marker after a comma list bills every performer in it, the way it does after a b2b.
    @Test
    fun `a Live marker after a comma list bills every act in it`() {
        val html =
            """
            <html><body>
              <a href="/de/event/94002/">
                <p>Freitag <span class="font-bold">25.09.2026</span> beginn 23:59</p>
                <h2>wsnwg</h2>
                <h3>Berghain</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Nonn, Ruhig</span>
                    <span class="text-sm font-bold uppercase">Live</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Sedef Adası</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("Nonn", ArtistRole.LIVE, "Berghain"),
                ScrapedArtist("Ruhig", ArtistRole.LIVE, "Berghain"),
                ScrapedArtist("Sedef Adas\u0131", ArtistRole.DJ, "Berghain")
            )
    }

    // `b2b` is an `uppercase` span too, and it joins two DJ sets rather than announcing a live act.
    @Test
    fun `leaves a back-to-back slot marked by its own span as two DJs`() {
        val html =
            """
            <html><body>
              <a href="/de/event/11/">
                <p>Samstag <span class="font-bold">25.07.2026</span> beginn 23:59</p>
                <h2>Klubnacht</h2>
                <h3>Panorama Bar</h3>
                <h4><span class="font-bold"><span>Ryan Elliott</span> <span class="uppercase">b2b</span> <span>Tama Sumo</span></span></h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("Ryan Elliott", ArtistRole.DJ, "Panorama Bar"),
                ScrapedArtist("Tama Sumo", ArtistRole.DJ, "Panorama Bar")
            )
    }

    // A marker after a span the b2b split marks both halves, not the second one alone.
    @Test
    fun `bills both halves of a split slot live when the marker follows it`() {
        val html =
            """
            <html><body>
              <a href="/de/event/12/">
                <p>Samstag <span class="font-bold">25.07.2026</span> beginn 23:59</p>
                <h2>Klubnacht</h2>
                <h3>Säule</h3>
                <h4>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Agata B2B Cunt Remember</span>
                    <span class="text-sm font-bold uppercase">Live</span>,
                  </span>
                  <span class="font-bold">
                    <span class="xs:whitespace-no-wrap">Tama Sumo</span>
                  </span>
                </h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        event.artists shouldContainExactly
            listOf(
                ScrapedArtist("Agata", ArtistRole.LIVE, "Säule"),
                ScrapedArtist("Cunt Remember", ArtistRole.LIVE, "Säule", b2bWithPrevious = true),
                ScrapedArtist("Tama Sumo", ArtistRole.DJ, "Säule")
            )
    }

    // Back-to-back is two DJs; a conjunction is not, and the venue bills both in the same shape.
    @Test
    fun `keeps a duo whose name carries a conjunction whole`() {
        val html =
            """
            <html><body>
              <a href="/de/event/10/">
                <p>Samstag <span class="font-bold">25.07.2026</span> beginn 23:59</p>
                <h2>Klubnacht</h2>
                <h3>Panorama Bar</h3>
                <h4><span class="font-bold"><span>Blasha &amp; Allatt</span></span></h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl).single()

        event.artists.map { it.name } shouldBe listOf("Blasha & Allatt")
    }

    @Test
    fun `drops events dated before today`() {
        val lateClock = Clock.fixed(Instant.parse("2027-01-01T00:00:00Z"), ZoneOffset.UTC)
        val events =
            BerghainOverviewPageScraper(lateClock)
                .scrape(fixtureDocument("berghain/berghain-overview.html", berghainUrl), berghainUrl)
        events.shouldBeEmpty()
    }

    // The Kantine writes a cancellation into the heading; the persistence boundary reads it (#1493).
    @Test
    fun `stores a heading that ends in Abgesagt as a cancelled concert under the bare name`() {
        val html =
            """
            <html><body>
              <a href="/de/event/82554/">
                <p>Mittwoch <span class="font-bold">16.09.2026</span> tür 19:00 beginn 20:00</p>
                <h2>Olga Myko - Abgesagt</h2>
                <h3>Kantine am Berghain</h3>
                <h4><span class="font-bold"><span>Olga Myko</span> <span class="uppercase">Live</span></span></h4>
              </a>
            </body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, kantineUrl), kantineUrl).single()

        event.title shouldBe "Olga Myko - Abgesagt"
        event.artists.map { it.name } shouldBe listOf("Olga Myko")
        val entity = event.toEventEntity(venueId = 1, venueSlug = "kantine-am-berghain", eventSourceId = 1)
        entity.status shouldBe "CANCELLED"
        entity.title shouldBe "Olga Myko"
    }

    @Test
    fun `skips a block with no title or unparseable date without aborting the import`() {
        val html =
            """
            <html><body>
              <a href="/de/event/1/"><p>Montag <span class="font-bold">not a date</span> beginn 20:00</p><h2>Bad Date</h2></a>
              <a href="/de/event/2/"><p>Montag <span class="font-bold">20.07.2026</span> beginn 20:00</p></a>
              <a href="/de/event/3/"><p>Montag <span class="font-bold">21.07.2026</span> beginn 22:00</p><h2>Good</h2><h3>Säule</h3></a>
            </body></html>
            """.trimIndent()
        val events = scraper.scrape(Jsoup.parse(html, berghainUrl), berghainUrl)

        events shouldHaveSize 1
        events.first().title shouldBe "Good"
        events.first().eventType shouldBe EventType.PARTY.name
        events.first().genre shouldBe "Experimental"
    }
}
