package de.norm.events.scraper.kuehlspot

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.event.EventStatus
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.withWeekdayWarnings
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [KuehlspotOverviewPageScraper], against a saved copy of the real home page. */
class KuehlspotOverviewPageScraperTest {
    private val scraper = KuehlspotOverviewPageScraper()
    private val baseUrl = "https://kuehlspot.com/"

    private val events: List<ScrapedEvent> by lazy { scraper.scrape(fixtureDocument("kuehlspot/kuehlspot-overview.html", baseUrl), baseUrl) }

    private val november: List<ScrapedEvent> by lazy { scraper.scrape(fixtureDocument("kuehlspot/kuehlspot-overview-2026-11.html", baseUrl), baseUrl) }

    private fun night(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    private fun acts(date: String) = night(date).artists.map { it.name }

    @Test
    fun `scrape reads every dated night and skips the series announcements`() {
        events shouldHaveSize 13
        events.map { it.eventDate.dayOfMonth } shouldContainExactly listOf(5, 7, 8, 9, 10, 12, 14, 15, 16, 19, 20, 21, 30)
        events.map { it.title }.none { it == "TRADITIONAL WEEK #1" } shouldBe true
    }

    @Test
    fun `scrape maps a night with the house times, the admission note and every musician`() {
        val event = night("2026-10-07")

        event.title shouldBe "WEBSTER / LISLE / GRIGG / BANNER"
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(20, 30)
        event.priceNote shouldBe "10 – 20 EUR donation / sliding scale"
        event.eventType shouldBe "CONCERT"
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "kuehlspot:2026-10-07-webster-lisle-grigg-banner"
        event.description.shouldBeNull()
        acts("2026-10-07") shouldContainExactly listOf("Colin Webster", "Matthew Grigg", "James Banner", "Andrew Lisle")
    }

    @Test
    fun `a night's heading overrides the house doors and start`() {
        val event = night("2026-10-08")

        event.doorsTime shouldBe LocalTime.of(19, 30)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.title shouldBe "TAG DER CLUBKULTUR Festival Week – Day 1"
    }

    @Test
    fun `the set headings stay in the description and the musicians of both sets are billed`() {
        val event = night("2026-10-05")

        event.description shouldBe "Set 1: THE CLIFFHANGER TRIO\n\nSet 2: KERBAJ / MAYAS / CORSANO"
        acts("2026-10-05") shouldContainExactly
            listOf("Ignaz Schick", "Ingebrigt Håker Flaten", "Oliver Steidle", "Mazen Kerbaj", "Magda Mayas", "Chris Corsano")
    }

    @Test
    fun `a hyphenated name and a dash without a space after it still split name from instrument`() {
        acts("2026-10-10") shouldContainExactly listOf("Simon Rose", "Viola Yip", "Nicola Hein", "Andrew Wass", "Kriton Beyer")
        acts("2026-10-30").first() shouldBe "Hui-Chun Lin"
    }

    @Test
    fun `the reading text is the description and holds no musician line`() {
        val description = night("2026-10-09").description!!

        description shouldContain "Touching Sound"
        description shouldNotContain "viola"
        description shouldNotContain "Set 2:"
    }

    @Test
    fun `a night another association runs credits it as promoter`() {
        val event = night("2026-10-19")

        event.promoters shouldContainExactly listOf("Jazzkeller 69")
        event.description.shouldBeNull()
        acts("2026-10-19") shouldContainExactly listOf("Ulrich Gumpert", "Chris Pitsiokos", "Jan Roder", "Willi Kellers")
    }

    // Events 13818, 13820, 13822 and 13824: the show's own credit line names one of its two acts.
    @Test
    fun `an organized-and-produced-by credit to a billed act is no promoter and leaves the description`() {
        val shows = november.filter { it.title == "DIE COOLEN 20 ER" }

        shows.map { it.eventDate.toString() } shouldContainExactly listOf("2026-11-14", "2026-11-15", "2026-11-20", "2026-11-22")
        shows.forEach { show ->
            show.promoters.shouldBeEmpty()
            show.description shouldBe "Includes live music, storytelling, live collage, spoken word, and dance"
            show.artists.map { it.name } shouldContainExactly listOf("Rachel D Clarke", "Christoph Kühl")
        }
    }

    @Test
    fun `an organized-and-produced-by credit to someone off the bill is the promoter`() {
        val event = scraper.scrape(Jsoup.parse(organisedNight("Event organized and produced by Jazzkeller 69 e.V."), baseUrl), baseUrl).single()

        event.promoters shouldContainExactly listOf("Jazzkeller 69")
        event.description.shouldBeNull()
    }

    // #7865: the drummer of 9 January 2027 runs the night.
    @Test
    fun `an organiser who is billed is an act and no promoter`() {
        listOf("Event organized by Dejan Terzic", "Event organized by DEJAN TERZIC").forEach { credit ->
            val event = scraper.scrape(Jsoup.parse(organisedNight(credit), baseUrl), baseUrl).single()

            event.promoters.shouldBeEmpty()
            event.artists.map { it.name } shouldContainExactly listOf("Chris Speed", "Dejan Terzic")
            event.description.shouldBeNull()
        }
    }

    @Test
    fun `an organiser who is not billed stays the promoter`() {
        val event = scraper.scrape(Jsoup.parse(organisedNight("Event organized by Jazzkeller 69 e.V."), baseUrl), baseUrl).single()

        event.promoters shouldContainExactly listOf("Jazzkeller 69")
        event.artists.map { it.name } shouldContainExactly listOf("Chris Speed", "Dejan Terzic")
    }

    // Event 13823: the `+TBA` under the line-up was its whole description.
    @Test
    fun `a TBA placeholder under the line-up is no description`() {
        val event = november.single { it.title == "CONCORS + TBA" }

        event.description.shouldBeNull()
        event.artists.map { it.name } shouldContainExactly listOf("Rob Burke", "Dag Magnus Narvesen")
    }

    // Event 17531, from the home page on 2026-12-10.
    @Test
    fun `each paragraph of the text stays a paragraph of the description`() {
        val page =
            """
            <div id="events">
              <div class="e-con e-child">
                <h2 class="elementor-heading-title">Monday, 28 December 2026</h2>
                <h2 class="elementor-heading-title">IMPROVISATION AND THE REIMAGINING OF CLASSICAL TRADITIONS</h2>
                <div class="elementor-widget-text-editor">
                  <div><p>Set 1: Isabel Anders &#8211; Piano Solo: „24 IMPROVISED PRÉLUDES&#8220;<br />Inspired by the music of Alexander Scriabin</p><p>Set 2: Julia Biłat &#8211; Cello Solo: Absolutely disgraceful, XXX <br />Inspired by the music of Benjamin Britten</p><p>This concert is kindly supported by the GEMA Stiftung</p></div>
                </div>
              </div>
            </div>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl).single()

        event.description shouldBe
            "Set 1: Isabel Anders – Piano Solo: „24 IMPROVISED PRÉLUDES“\nInspired by the music of Alexander Scriabin\n\n" +
            "Set 2: Julia Biłat – Cello Solo: Absolutely disgraceful, XXX\nInspired by the music of Benjamin Britten\n\n" +
            "This concert is kindly supported by the GEMA Stiftung"
        event.artists.map { it.name } shouldContainExactly listOf("Isabel Anders", "Julia Biłat")
    }

    @Test
    fun `a TBA line inside prose stays in the description`() {
        val page =
            """
            <div id="events">
              <div class="e-con e-child">
                <h2 class="elementor-heading-title">Saturday, 21 November 2026</h2>
                <h2 class="elementor-heading-title">CONCORS</h2>
                <div class="elementor-widget-text-editor">
                  <p>Rob Burke – tenor saxophone<br>+TBA<br>The second set is TBA.</p>
                </div>
              </div>
            </div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl).single().description shouldBe "The second set is TBA."
    }

    @Test
    fun `a night with no line-up bills the title`() {
        val event = night("2026-10-15")

        event.promoters shouldContainExactly listOf("Jazzkeller 69")
        acts("2026-10-15") shouldContainExactly listOf("BERLIN JAZZ COMPOSERS ORCHESTRA JAYJAYBECE")
    }

    @Test
    fun `a band label before its line-up is neither an act nor description`() {
        val event = night("2026-10-21")

        event.description.shouldBeNull()
        acts("2026-10-21") shouldContainExactly listOf("Eutália de Carvalho", "Katrin Wahl", "Matthias Haffner", "Horst Nonnenmacher")
    }

    @Test
    fun `a matinee and an evening show on one date are two nights with their own ids`() {
        val nights = scraper.scrape(Jsoup.parse(twoNightsOnOneDate, baseUrl), baseUrl)

        nights.map { it.title } shouldContainExactly listOf("DIE COOLEN 20 ER", "THEBOWIESTORIES")
        nights.map { it.sourceId } shouldContainExactly
            listOf("kuehlspot:2026-11-14-die-coolen-20-er", "kuehlspot:2026-11-14-thebowiestories")
    }

    @Test
    fun `a bare clock in the date line is the start and the house doors do not apply`() {
        val (matinee, evening) = scraper.scrape(Jsoup.parse(twoNightsOnOneDate, baseUrl), baseUrl)

        matinee.startTime shouldBe LocalTime.of(14, 30)
        matinee.doorsTime.shouldBeNull()
        evening.doorsTime shouldBe LocalTime.of(20, 0)
        evening.startTime shouldBe LocalTime.of(20, 30)
    }

    @Test
    fun `a date line naming the wrong weekday keeps its date and logs the mismatch`() {
        // 15 November 2026 is a Sunday.
        val (nights, warnings) = withWeekdayWarnings { scraper.scrape(Jsoup.parse(oneNight("Saturday, 15 November 2026 (14:30)"), baseUrl), baseUrl) }

        nights.single().eventDate shouldBe LocalDate.of(2026, 11, 15)
        nights.single().startTime shouldBe LocalTime.of(14, 30)
        warnings.single().formattedMessage shouldStartWith "Heading 'Saturday, 15 November 2026 (14:30)' names a SATURDAY but 2026-11-15 is a SUNDAY"
    }

    @Test
    fun `a date line naming the right weekday logs nothing`() {
        val (nights, warnings) = withWeekdayWarnings { scraper.scrape(Jsoup.parse(oneNight("Sunday, 15 November 2026"), baseUrl), baseUrl) }

        nights.single().eventDate shouldBe LocalDate.of(2026, 11, 15)
        warnings.shouldBeEmpty()
    }

    // Events 13821 and 13822: the page nests the second night's container inside the first one's.
    @Test
    fun `a night nested in another keeps its own text, and a featuring line bills its acts`() {
        val (nights, logs) = withScraperLogs { scraper.scrape(Jsoup.parse(nestedNights, baseUrl), baseUrl) }

        logs.filter { it.level == Level.WARN }.shouldBeEmpty()

        nights.map { it.title } shouldContainExactly listOf("BERLIN JAZZ COMPOSERS ORCHESTRA", "DIE COOLEN 20 ER")
        val (orchestra, show) = nights
        orchestra.description.shouldBeNull()
        orchestra.promoters shouldContainExactly listOf("Jazzkeller 69")
        orchestra.artists.map { it.name } shouldContainExactly listOf("BERLIN JAZZ COMPOSERS ORCHESTRA")
        show.artists.map { it.name } shouldContainExactly listOf("Rachel D Clarke", "Christoph Kühl")
        show.description shouldBe "Includes live music, storytelling, live collage, spoken word, and dance"
    }

    // Event 13818: the link's address is lost, so the words that point at it are dropped.
    @Test
    fun `a further-information line that only points at a link is not description`() {
        val page =
            """
            <div id="events">
              <div class="e-con e-child">
                <h2 class="elementor-heading-title">Saturday, 14 November 2026 (14:30)</h2>
                <h2 class="elementor-heading-title">DIE COOLEN 20 ER</h2>
                <div class="elementor-widget-text-editor">
                  <p>Event organized and produced by Rachel D Clarke</p>
                  <p>Further information &gt;&gt; <a href="https://tickets.example.de/"><strong>here</strong></a> &lt;&lt;</p>
                  <p>Further information on the dance workshop follows soon.</p>
                </div>
              </div>
            </div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl).single().description shouldBe "Further information on the dance workshop follows soon."
    }

    // Event 15520: German instruments are capitalised, and a home town follows the name.
    @Test
    fun `a capitalised instrument line bills the musician without the home town`() {
        val page =
            """
            <div id="events">
              <div class="e-con e-child">
                <h2 class="elementor-heading-title">Sunday, 29 November 2026</h2>
                <h2 class="elementor-heading-title">SUNSWEPT SUNDAY "CRYSTAL BALLROOM STORIES"</h2>
                <div class="elementor-widget-text-editor">
                  <p>Daniel Kartmann (Stuttgart) &#8211; Hackbrett, Schlagzeug, Zink<br />Torsten Papenheim (Berlin) &#8211; Gitarre, Perkussion, Melodica</p>
                  <p>Ein Abend mit Geschichten &#8211; Musik und Bilder</p>
                </div>
              </div>
            </div>
            """.trimIndent()

        val night = scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl).single()

        night.artists.map { it.name } shouldContainExactly listOf("Daniel Kartmann", "Torsten Papenheim")
        night.description shouldBe "Ein Abend mit Geschichten – Musik und Bilder"
    }

    // Event 15521: each set names its player before the piece.
    @Test
    fun `a set line naming a player bills the player and stays in the description`() {
        val page =
            """
            <div id="events">
              <div class="e-con e-child">
                <h2 class="elementor-heading-title">Friday, 4 December 2026</h2>
                <h2 class="elementor-heading-title">IMPROVISATION AND THE REIMAGINING OF CLASSICAL TRADITIONS</h2>
                <div class="elementor-widget-text-editor">
                  <p>Set 1: Isabel Anders &#8211; Piano Solo: &#8222;24 IMPROVISED PRÉLUDES&#8220;<br />Inspired by the music of Alexander Scriabin</p>
                  <p>Set 2: Julia Biłat &#8211; Cello Solo: Absolutely disgraceful, XXX</p>
                  <p>Set 3: 20:00 &#8211; Reading</p>
                </div>
              </div>
            </div>
            """.trimIndent()

        val night = scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl).single()

        night.artists.map { it.name } shouldContainExactly listOf("Isabel Anders", "Julia Biłat")
        night.description shouldContain "Set 1: Isabel Anders – Piano Solo"
        night.description shouldContain "Set 2: Julia Biłat – Cello Solo"
    }

    // #4932: the outer container holds two nights and no heading of its own.
    @Test
    fun `a wrapper holding only nested nights gives no event of its own and logs no warning`() {
        val (nights, logs) = withScraperLogs { scraper.scrape(Jsoup.parse(wrapperOfNights, baseUrl), baseUrl) }

        nights.map { it.title } shouldContainExactly listOf("KAFFEE UND KUCHEN", "THEBOWIESTORIES")
        logs.filter { it.level == Level.WARN }.shouldBeEmpty()
        logs.map { it.formattedMessage } shouldContainExactly listOf("Kühlspot block holds only nested nights, skipping")
    }

    @Test
    fun `an empty container is not a night`() {
        val page =
            """
            <div id="events">
              <div class="e-con e-child"></div>
              <div class="e-con e-child">
                <h2 class="elementor-heading-title">Sunday, 15 November 2026</h2>
                <h2 class="elementor-heading-title">KAFFEE UND KUCHEN</h2>
              </div>
            </div>
            """.trimIndent()
        val (nights, logs) = withScraperLogs { scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl) }

        nights.map { it.title } shouldContainExactly listOf("KAFFEE UND KUCHEN")
        logs.filter { it.level == Level.WARN }.shouldBeEmpty()
    }

    // Event 15521: the date heading marks the night postponed, and a notice heading stands before the title.
    @Test
    fun `a status word in the date heading sets the status and the notice heading is neither title nor description`() {
        val (postponed, moved) = scraper.scrape(Jsoup.parse(postponedNight, baseUrl), baseUrl)

        postponed.eventDate shouldBe LocalDate.of(2026, 12, 10)
        postponed.status shouldBe EventStatus.POSTPONED.name
        postponed.title shouldBe "IMPROVISATION AND THE REIMAGINING OF CLASSICAL TRADITIONS"
        postponed.sourceId shouldBe "kuehlspot:2026-12-10-improvisation-and-the-reimagining-of-classical-traditions"
        postponed.description.orEmpty() shouldNotContain "NOTICE"
        postponed.artists.map { it.name } shouldContainExactly listOf("Isabel Anders", "Julia Biłat")

        moved.eventDate shouldBe LocalDate.of(2026, 12, 28)
        moved.status shouldBe EventStatus.SCHEDULED.name
        moved.title shouldBe postponed.title
    }

    @Test
    fun `a cancelled night is read from its date heading`() {
        val night = scraper.scrape(Jsoup.parse(oneNight("Sunday, 15 November 2026 – CANCELLED"), baseUrl), baseUrl).single()

        night.status shouldBe EventStatus.CANCELLED.name
        night.title shouldBe "KAFFEE UND KUCHEN"
    }

    @Test
    fun `a date heading with no status word leaves the night scheduled and titled from the second heading`() {
        val night = scraper.scrape(Jsoup.parse(oneNight("Sunday, 15 November 2026"), baseUrl), baseUrl).single()

        night.status shouldBe EventStatus.SCHEDULED.name
        night.title shouldBe "KAFFEE UND KUCHEN"
    }

    @Test
    fun `a title that is itself a status notice is still the title when no other heading follows`() {
        val page =
            """
            <div id="events">
              <div class="e-con e-child">
                <h2 class="elementor-heading-title">Sunday, 15 November 2026</h2>
                <h2 class="elementor-heading-title">KAFFEE UND KUCHEN – ABGESAGT</h2>
              </div>
            </div>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl).single().title shouldBe "KAFFEE UND KUCHEN – ABGESAGT"
    }

    @Test
    fun `a page without an events section yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Closed</p></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    private fun organisedNight(credit: String) =
        """
        <div id="events">
          <div class="e-con e-child">
            <h2 class="elementor-heading-title">Saturday, 9 January 2027</h2>
            <h2 class="elementor-heading-title">ADEJAN TERZIC AXIOM</h2>
            <div class="elementor-widget-text-editor">
              <p>Chris Speed &#8211; saxophone<br />Dejan Terzic &#8211; drums, compositions</p><p>$credit</p>
            </div>
          </div>
        </div>
        """.trimIndent()

    private fun oneNight(dateLine: String) =
        """
        <div id="events">
          <div class="e-con e-child">
            <h2 class="elementor-heading-title">$dateLine</h2>
            <h2 class="elementor-heading-title">KAFFEE UND KUCHEN</h2>
          </div>
        </div>
        """.trimIndent()

    private val nestedNights =
        """
        <div id="events">
          <div class="e-con e-child">
            <div class="e-con-inner">
              <h2 class="elementor-heading-title">Thursday, 19 November 2026</h2>
              <h2 class="elementor-heading-title">BERLIN JAZZ COMPOSERS ORCHESTRA </h2>
              <div class="elementor-widget-text-editor"><p>Event organized by Jazzkeller 69 e.V.</p></div>
              <div class="e-con e-child">
                <h2 class="elementor-heading-title">Friday, 20 November 2026 (19:30)</h2>
                <h2 class="elementor-heading-title">DIE COOLEN 20 ER </h2>
                <div class="elementor-widget-text-editor">
                  <p>Featuring artist Rachel D Clarke &amp; artist Christoph Kühl<br>Includes live music, storytelling, live collage, spoken word, and dance</p>
                </div>
              </div>
            </div>
          </div>
        </div>
        """.trimIndent()

    /** The 10 December 2026 container and its new date (#6250), as the page published them. */
    private val postponedNight =
        """
        <div id="events">
          <div class="e-con e-child">
            <div class="e-con-inner">
              <h2 class="elementor-heading-title">Thursday, 10 December 2026 : CONCERT POSTPONED</h2>
              <h2 class="elementor-heading-title">IMPORTANT NOTICE – CONCERT POSTPONED: The concert originally scheduled for Thursday, 10 December 2026, has been postponed to Monday, 28 December 2026. The programme remains unchanged.</h2>
              <h2 class="elementor-heading-title">IMPROVISATION AND THE REIMAGINING OF CLASSICAL TRADITIONS</h2>
              <div class="elementor-widget-text-editor"><p>Set 1: Isabel Anders – Piano Solo: „24 IMPROVISED PRÉLUDES“<br>Inspired by the music of Alexander Scriabin</p><p>Set 2: Julia Biłat – Cello Solo: Absolutely disgraceful, XXX<br>Inspired by the music of Benjamin Britten, Krzysztof Penderecki and Kaija Saariaho</p></div>
            </div>
          </div>
          <div class="e-con e-child">
            <div class="e-con-inner">
              <h2 class="elementor-heading-title">Monday, 28 December 2026</h2>
              <h2 class="elementor-heading-title">IMPROVISATION AND THE REIMAGINING OF CLASSICAL TRADITIONS</h2>
              <div class="elementor-widget-text-editor"><p>Set 1: Isabel Anders – Piano Solo: „24 IMPROVISED PRÉLUDES“</p></div>
            </div>
          </div>
        </div>
        """.trimIndent()

    private val wrapperOfNights =
        """
        <div id="events">
          <div class="e-con e-child">
            <div class="e-con e-child">
              <h2 class="elementor-heading-title">Sunday, 15 November 2026</h2>
              <h2 class="elementor-heading-title">KAFFEE UND KUCHEN</h2>
            </div>
            <div class="e-con e-child">
              <h2 class="elementor-heading-title">Monday, 16 November 2026</h2>
              <h2 class="elementor-heading-title">THEBOWIESTORIES</h2>
            </div>
          </div>
        </div>
        """.trimIndent()

    /** What the scraper's own logger writes during [block], from DEBUG up. */
    private fun <T> withScraperLogs(block: () -> T): Pair<T, List<ILoggingEvent>> {
        val logger = LoggerFactory.getLogger(KuehlspotOverviewPageScraper::class.java) as Logger
        val level = logger.level
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.level = Level.DEBUG
        logger.addAppender(appender)
        return try {
            block() to appender.list.filter { it.level != Level.INFO }
        } finally {
            logger.detachAppender(appender)
            logger.level = level
            appender.stop()
        }
    }

    /** The shape of the 14 November 2026 page: a matinée with a bare clock, then an evening show on the same date. */
    private val twoNightsOnOneDate =
        """
        <div id="events">
          <div class="elementor-widget-text-editor"><p>Doors open at 20:00, music starts at 20:30.</p></div>
          <div class="e-con e-child">
            <h2 class="elementor-heading-title">Saturday, 14 November 2026 (14:30)</h2>
            <h2 class="elementor-heading-title">DIE COOLEN 20 ER </h2>
            <div class="elementor-widget-text-editor"><p>Featuring artist Rachel D Clarke &amp; artist Christoph Kühl</p></div>
          </div>
          <div class="e-con e-child">
            <h2 class="elementor-heading-title">Saturday, 14 November 2026</h2>
            <h2 class="elementor-heading-title">THEBOWIESTORIES </h2>
            <div class="elementor-widget-text-editor"><p>Benjamin Kraatz – singing, narration<br>Samuel Jakubec – drums</p></div>
          </div>
        </div>
        """.trimIndent()
}
