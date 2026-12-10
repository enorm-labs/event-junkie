package de.norm.events.scraper.roadrunner

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.AcceptedLimitations
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LimitedAspect
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * Unit tests for [RoadrunnerOverviewPageScraper].
 *
 * Uses a fixed clock (2026-05-01) so weekday-based year inference is deterministic, and
 * parses the real retro `programm.html` snapshot plus a synthetic multi-event fragment to
 * exercise the dotted-separator splitting. The scraper returns every dated block as-is;
 * dropping past-dated events is the persistence layer's concern (`EventUpsertService`).
 */
class RoadrunnerOverviewPageScraperTest {
    private val baseUrl = "http://www.roadrunners-paradise.de/programm.html"

    // Pin the clock before every fixture date so the year inferred from "Freitag, 29. Mai"
    // is deterministic (29 May 2026 = Friday) and the event counts as upcoming, not dropped.
    private val clock: Clock = Clock.fixed(Instant.parse("2026-05-01T10:00:00Z"), ZoneOffset.UTC)
    private val scraper = RoadrunnerOverviewPageScraper(clock)

    private fun programme() = fixtureDocument("roadrunner/roadrunner-programm.html", baseUrl)

    @Test
    fun `stores every night Rock, the venue's sound, since it names no style`() {
        AcceptedLimitations.withHouseGenre(EventSource.ROADRUNNER, scraper.scrape(programme(), baseUrl)).map { it.genre }.distinct() shouldBe listOf("Rock")
    }

    @Test
    fun `parses the single dated event from the retro programme page`() {
        val events = scraper.scrape(programme(), baseUrl)
        events shouldHaveSize 1

        val event = events.single()
        event.title shouldBe "BERLIN FREAK BURLESQUE CIRCUS"
        // "Freitag, 29. Mai" with no year → 2026 (the year 29 May falls on a Friday nearest today).
        event.eventDate shouldBe LocalDate.of(2026, 5, 29)
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.ticketUrl.shouldNotBeNull()
        event.ticketUrl shouldStartWith "https://www.eventbrite.de/e/berlin-freak-burlesque-circus"
        event.imageUrl shouldBe
            "http://www.roadrunners-paradise.de/Images/Programm/651910588_2774061836264243_4989135014726224547_n.jpg"
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "roadrunner:2026-05-29-berlin-freak-burlesque-circus"
        event.description.shouldNotBeNull()
        event.description shouldContain "LINE-UP"
        // Header intro and the flyer/ticket lines must not leak into the description.
        event.description shouldContain "Supported by MARIA"
    }

    @Test
    fun `reads date lines typed without the comma or the day's dot`() {
        // The autumn 2026 page writes "Samstag 05 September:" and "Samstag 31 Oktober:" beside the
        // canonical "Mittwoch, 11. November:"; the strict pattern found none of them (#1130).
        val autumnClock = Clock.fixed(Instant.parse("2026-09-05T10:00:00Z"), ZoneOffset.UTC)
        val events =
            RoadrunnerOverviewPageScraper(autumnClock).scrape(fixtureDocument("roadrunner/roadrunner-programm-autumn.html", baseUrl), baseUrl)

        events.map { it.eventDate } shouldBe
            listOf(
                LocalDate.of(2026, 9, 5),
                LocalDate.of(2026, 9, 12),
                LocalDate.of(2026, 9, 13),
                LocalDate.of(2026, 10, 3),
                LocalDate.of(2026, 10, 9),
                LocalDate.of(2026, 10, 31),
                LocalDate.of(2026, 11, 11)
            )
        val blutUndEisen = events.first()
        blutUndEisen.title shouldBe "BLUT & EISEN 30 JAHRE"
        blutUndEisen.doorsTime shouldBe LocalTime.of(20, 0)
        events.last().title shouldBe "PHIL CAMPELL'S BASTARD SONS The Phil Forever Tour"
    }

    private fun october(): List<ScrapedEvent> =
        RoadrunnerOverviewPageScraper(Clock.fixed(Instant.parse("2026-10-02T10:00:00Z"), ZoneOffset.UTC))
            .scrape(fixtureDocument("roadrunner/roadrunner-programm-october.html", baseUrl), baseUrl)

    private fun ScrapedEvent.billing() = artists.map { it.name to it.role }

    @Test
    fun `bills a named night's Live acts and its Record Hop DJ, under the night's name`() {
        val night = october().first()

        night.title shouldBe "40 Jahre Louisiana Rebs Berlin"
        night.billing() shouldBe
            listOf("THE JETS" to ArtistRole.HEADLINER, "SMOKESTACK LIGHTNIN’" to ArtistRole.HEADLINER, "The Louisiana Wax Team" to ArtistRole.DJ)
        night.description.shouldNotBeNull() shouldStartWith "Qua Alter schon fast"
        night.description shouldNotContain "Live:"
        night.description shouldNotContain "Record Hop:"
    }

    @Test
    fun `bills a Support act under its label and keeps a bracketed note out of the line-up`() {
        val samhain = october().single { it.eventDate == LocalDate.of(2026, 10, 31) }

        samhain.title shouldBe "AT THE NIGHT OF SAMHAIN"
        samhain.billing() shouldBe listOf("THE CLOVERHEARTS" to ArtistRole.HEADLINER, "The STINKY PINKY’S" to ArtistRole.SUPPORT)
        samhain.description shouldNotContain "Support:"
    }

    @Test
    fun `splits acts run together behind origin tags and reads a continued line and a dee-jay prefix`() {
        val jukeJoint = october().single { it.eventDate == LocalDate.of(2026, 10, 16) }

        jukeJoint.title shouldBe "THE JUKE JOINT DANCE PARTY"
        jukeJoint.billing() shouldBe
            listOf(
                "KEITH DUNN" to ArtistRole.HEADLINER,
                "SAUDIA YOUNG" to ArtistRole.HEADLINER,
                "LARS VEGAS" to ArtistRole.HEADLINER,
                "Red Rockin'" to ArtistRole.DJ
            )
    }

    @Test
    fun `bills no act for a block with no line-up label, and declares that as a limitation`() {
        // The title alone is as often a band battle as a misspelled act with its tour run on (#2369).
        val unlabelled = october().single { it.eventDate == LocalDate.of(2026, 11, 11) }

        unlabelled.title shouldBe "PHIL CAMPELL'S BASTARD SONS The Phil Forever Tour"
        unlabelled.artists shouldBe emptyList()
        AcceptedLimitations.forSource(EventSource.ROADRUNNER).map { it.aspect } shouldContain LimitedAspect.ARTISTS
    }

    @Test
    fun `bills a LINEUP list's dashed acts in order and credits the presenter above the title`() {
        val bowie = october().single { it.eventDate == LocalDate.of(2026, 10, 9) }

        bowie.title shouldBe "BOWIE 10"
        bowie.billing() shouldBe
            listOf("The Sprees", "The Bar Sinister", "Pulsar Mod Club", "Garlands", "Sid Vision", "The Barkind Mad").map { it to ArtistRole.HEADLINER }
        bowie.promoters shouldBe listOf("The David Watts Foundation")
        bowie.description.shouldNotBeNull() shouldNotContain "presents"
        // The paragraph's note on past line-ups stays readable.
        bowie.description shouldContain "DIE NERVEN"
    }

    @Test
    fun `reads a LINEUP list over paragraphs, keeps a long band name whole and stops at the first undashed line`() {
        val html =
            """
            <html><body>
              <p class="Stil62">Samstag, 4. Juli:</p>
              <p class="Stil62"><span class="Stil11">GARAGE BATTLE</span></p>
              <p>Line-Up: these bands fight it out<br>– …And You Will Know Us by the Trail of Dead<br>- MORE TBA</p>
              <p>- The Monsters (CH)</p>
              <p>Come early.</p>
              <p>- Not An Act</p>
            </body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.title shouldBe "GARAGE BATTLE"
        event.billing() shouldBe listOf("…And You Will Know Us by the Trail of Dead" to ArtistRole.HEADLINER, "The Monsters" to ArtistRole.HEADLINER)
        event.promoters shouldBe emptyList()
    }

    @Test
    fun `bills nothing from a LINE-UP whose lines carry no dash`() {
        // The May page lists a burlesque cast one name per line under `LINE-UP:`.
        val event = scraper.scrape(programme(), baseUrl).single()

        event.artists shouldBe emptyList()
        event.promoters shouldBe emptyList()
    }

    @Test
    fun `keeps every sourceId it had when the act line was the title, so no row is re-keyed`() {
        october().map { it.sourceId } shouldBe
            listOf(
                "roadrunner:2026-10-03-the-jets-uk-smokestack-lightnin",
                "roadrunner:2026-10-09-bowie-10",
                "roadrunner:2026-10-16-the-juke-joint-dance-party",
                "roadrunner:2026-10-31-the-cloverhearts",
                "roadrunner:2026-11-11-phil-campell-s-bastard-sons-the-phil-forever-tour"
            )
    }

    @Test
    fun `stops a continued Live list at an aftershow line and keeps the doors line out of every act`() {
        // The December page, verbatim but for the ticket link and the prose (#4423).
        val html =
            """
            <html><body>
              <p class="Stil62"><strong>Freitag 18. Dezember: </strong></p>
              <p class="Stil62"><strong>ROCKIN&rsquo; &amp; ROLLIN&rsquo; X-MAS PARTY</strong></p>
              <p class="Stil11"><strong>Live:  </strong></p>
              <p class="Stil11"><strong>BIG SANDY &amp; HIS FLY-RITE BOYS (USA) </strong></p>
              <p><span class="Stil11"><strong>+ THE ROUND UP BOYS (D)</strong></span><br>
              </p>
              <p class="Stil62"><strong>+  Aftershow Party mit Record Hop</strong><br>
                  <strong>Einlass:  20:00 Uhr</strong></p>
              <p>Seit ihrer Gründung im Jahr 1988 in Südkalifornien.</p>
            </body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.title shouldBe "ROCKIN’ & ROLLIN’ X-MAS PARTY"
        event.billing() shouldBe listOf("BIG SANDY & HIS FLY-RITE BOYS" to ArtistRole.HEADLINER, "THE ROUND UP BOYS" to ArtistRole.HEADLINER)
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.description shouldBe "Seit ihrer Gründung im Jahr 1988 in Südkalifornien."
    }

    @Test
    fun `keeps each paragraph and each line break of the prose`() {
        // Event 17481: a bio paragraph opens with the band's name and a break, and each band has its own paragraph.
        val html =
            """
            <html><body>
              <p class="Stil62"><strong>Samstag,  9. Januar: </strong></p>
              <p class="Stil11"><strong>15. THE MEMPHIS FLASH B-DAY BASH</strong></p>
              <p class="Stil62"><strong>Einlass: 20:00 Uhr</strong></p>
              <p>The Explosion Rockets (NL)<br>
                Die Anfänge reichen bis ins Jahr 1959 zurück.</p>
              <p>Obwohl The Explosion Rockets nie eine Mainstream-Popgruppe waren.</p>
            </body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.description shouldBe
            "The Explosion Rockets (NL)\nDie Anfänge reichen bis ins Jahr 1959 zurück.\n\nObwohl The Explosion Rockets nie eine Mainstream-Popgruppe waren."
    }

    @Test
    fun `bills an act that shares its paragraph with the doors line, after a label and after a plus`() {
        val html =
            """
            <html><body>
              <p class="Stil62">Samstag, 4. Juli:</p>
              <p class="Stil62">SUMMER STOMP</p>
              <p class="Stil11">Live:</p>
              <p class="Stil11">THE MIGHTY LONG-NAMED ROCKABILLY ORCHESTRA OF SOUTH NEUKÖLLN (D)<br>Einlass: 19:30 Uhr</p>
              <p class="Stil11">Support:</p>
              <p class="Stil11">THE OPENERS (UK)</p>
              <p class="Stil11">+ PARTY HATS<br>Einlass: 19:30 Uhr</p>
              <p class="Stil62">+ Party with DJ Somebody</p>
            </body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        event.billing() shouldBe
            listOf(
                "THE MIGHTY LONG-NAMED ROCKABILLY ORCHESTRA OF SOUTH NEUKÖLLN" to ArtistRole.HEADLINER,
                "THE OPENERS" to ArtistRole.SUPPORT,
                "PARTY HATS" to ArtistRole.SUPPORT
            )
        event.doorsTime shouldBe LocalTime.of(19, 30)
    }

    @Test
    fun `reads an inline Live list, and a Support line as confirming the title is the act`() {
        val autumnClock = Clock.fixed(Instant.parse("2026-09-05T10:00:00Z"), ZoneOffset.UTC)
        val events =
            RoadrunnerOverviewPageScraper(autumnClock).scrape(fixtureDocument("roadrunner/roadrunner-programm-autumn.html", baseUrl), baseUrl)

        events[0].billing() shouldBe listOf("UNSTRUT" to ArtistRole.HEADLINER, "BOXI BARRÉ" to ArtistRole.HEADLINER, "NERVE CENTER" to ArtistRole.HEADLINER)
        events[1].billing() shouldBe listOf("HERBST IN PEKING" to ArtistRole.HEADLINER, "TARWATER" to ArtistRole.HEADLINER)
        val lazys = events[2]
        lazys.billing() shouldBe listOf("THE LAZYS" to ArtistRole.HEADLINER, "SWEET ELECTRIC" to ArtistRole.SUPPORT)
        lazys.artists.first().titleDerived shouldBe true
    }

    @Test
    fun `splits multiple dot-separated blocks and infers each year from its weekday`() {
        val html =
            """
            <html><body>
              <p class="Stil62">Kartenreservierungen — header, no date, must be ignored.</p>
              <p class="Stil62">. . . . . . . . . . . . . . . . . . . .</p>
              <p class="Stil62">Samstag, 4. Juli:</p>
              <p class="Stil62"><span class="Stil11">THE ROCKABILLY KINGS</span></p>
              <p class="Stil62">Einlass: 21:00 Uhr</p>
              <p class="Stil65">A rowdy night of roots rock.</p>
              <p class="Stil62">. . . . . . . . . . . . . . . . . . . .</p>
              <p class="Stil62">Freitag, 14. August:</p>
              <p class="Stil62"><span class="Stil11">BLUES EXPLOSION</span></p>
              <p class="Stil62">Einlass: 20:00 Uhr</p>
              <p class="Stil62">. . . . . . . . . . . . . . . . . . . .</p>
              <p class="Stil62">Roadrunners Rock Motor Club — footer, no date.</p>
            </body></html>
            """.trimIndent()

        val events = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)
        events shouldHaveSize 2

        events[0].title shouldBe "THE ROCKABILLY KINGS"
        events[0].eventDate shouldBe LocalDate.of(2026, 7, 4) // Saturday
        events[0].doorsTime shouldBe LocalTime.of(21, 0)
        events[0].description shouldBe "A rowdy night of roots rock."

        events[1].title shouldBe "BLUES EXPLOSION"
        events[1].eventDate shouldBe LocalDate.of(2026, 8, 14) // Friday
        events[1].description shouldBe null
    }

    @Test
    fun `reads a title styled on its strong, not the Eintritt frei line below it`() {
        val html =
            """
            <html><body>
              <p class="Stil62"><strong>Freitag 6. November: </strong></p>
              <p class="Stil62"><strong class="Stil11">SCIENCE SLAM</strong><br></p>
              <p class="Stil62"><strong>Einlass: 19:00 Uhr </strong></p>
              <p class="Stil11"><strong>Eintritt Frei</strong></p>
              <p>Im Rahmen der Berlin Science Week nimmt Science of Intelligence am Science Slam teil.</p>
            </body></html>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        event.title shouldBe "SCIENCE SLAM"
        event.eventType shouldBe EventType.READING.name
        event.priceNote shouldBe "Eintritt Frei"
        event.description shouldBe "Im Rahmen der Berlin Science Week nimmt Science of Intelligence am Science Slam teil."
    }

    @Test
    fun `returns no events when the page has no dated blocks`() {
        val html =
            """
            <html><body>
              <p>Welcome to Roadrunner's Paradise</p>
              <p>. . . . . . . . . .</p>
              <p>Kartenreservierungen: i-masked@example.de</p>
            </body></html>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl) shouldHaveSize 0
    }
}
