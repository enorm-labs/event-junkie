package de.norm.events.scraper.pastiche

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class PasticheScrapersTest {
    private val sourceUrl = "https://pasticheinternational.com/programme-december"
    private val ramziUrl = "https://pasticheinternational.com/ramzi-i-live-i-22-10"

    private val events by lazy { scrape(fixtureText("pastiche/pastiche-programme.html")) }

    @Test
    fun `reads the month's nights and drops the workshop and the record fair`() {
        events.map { it.title } shouldContainExactly listOf("RAMZi", "megiapa")
        events.map { it.eventDate } shouldContainExactly listOf(LocalDate.of(2026, 10, 22), LocalDate.of(2026, 10, 27))
    }

    @Test
    fun `maps a live set fully`() {
        val ramzi = events.first()

        ramzi.subtitle shouldBe "Live Set"
        ramzi.eventType shouldBe "CONCERT"
        ramzi.typeIsFallback shouldBe false
        ramzi.startTime shouldBe LocalTime.of(21, 0)
        ramzi.endDate shouldBe LocalDate.of(2026, 10, 22)
        ramzi.endTime shouldBe LocalTime.of(23, 0)
        ramzi.sourceUrl shouldBe ramziUrl
        ramzi.ticketUrl shouldBe ramziUrl
        ramzi.sourceId shouldBe "pastiche:ramzi-i-live-i-22-10"
        ramzi.description shouldBe "Hyped to host Montreal based mind-boggling all -genre-of-electronica producer Ramzi for a special live set."
        ramzi.artists shouldContainExactly listOf(ScrapedArtist("RAMZi", ArtistRole.HEADLINER))
        ramzi.free shouldBe false
    }

    @Test
    fun `keeps the paragraphs of a row's text`() {
        events[1].description shouldBe "International Anthem presents Megiapa with her new album.\nOne-off Berlin live performance"
    }

    @Test
    fun `reads the month's page named after the month, as in December 2026`() {
        val december = scrape(fixtureText("pastiche/pastiche-programme-december.html"), at = "2026-12-03T10:00:00Z")

        december.map { it.title } shouldContainAll listOf("Gavsborg", "K Wata", "Mehmet Aslan & Hogir", "Ambient Jam Night", "Elena Colombi", "NYE")
        december.map { it.title } shouldNotContain "Record Fair"
        val gavsborg = december.first()
        gavsborg.eventDate shouldBe LocalDate.of(2026, 12, 5)
        gavsborg.sourceUrl shouldBe "https://pasticheinternational.com/gavsborg-i-05-12"
    }

    @Test
    fun `reads next year's month from a December run, as January 2027`() {
        val january = scrape(fixtureText("pastiche/pastiche-programme-january.html"), at = "2026-12-28T10:00:00Z")

        val jam = january.single { it.title == "Ambient Jam Night" }
        jam.eventDate shouldBe LocalDate.of(2027, 1, 28)
        jam.startTime shouldBe LocalTime.of(19, 30)
        january.map { it.eventDate }.forEach { it.year shouldBe 2027 }
    }

    // The Ableton course bolds only `for Beginners`, so that is the title the row reads.
    @Test
    fun `drops a beginners' course, as the Ableton course of January 2027`() {
        val january = scrape(fixtureText("pastiche/pastiche-programme-january.html"), at = "2026-12-28T10:00:00Z")

        january.map { it.title } shouldContainExactly listOf("Quiz Night", "Ambient Jam Night")
        PasticheProgrammePageScraper.isOutOfScope("Live Set", null, "Learn the basics of music production.") shouldBe true
    }

    // #7581: the January 2027 course printed `Music Production<br><b>for Beginners</b>`.
    @Test
    fun `reads a heading bold only in part as one title`() {
        val html =
            """
            <div class="pages"><div class="page"><bodycopy><column-set>
            <column-unit slot="0" span="3"><span>Sat, 5th Dec</span><br><br><span>20:00</span></column-unit>
            <column-unit slot="1" span="5"><span>Gavsborg<br><b>live at dusk</b></span><i><br><span>Live*</span></i></column-unit>
            <column-unit slot="2" span="4"><span>Text.</span></column-unit>
            </column-set></bodycopy></div></div>
            """

        val night = scrape(html, at = "2026-12-03T10:00:00Z").single()

        night.title shouldBe "Gavsborg live at dusk"
        night.artists.map { it.name } shouldNotContain "live at dusk"
    }

    @Test
    fun `keeps a night whose printed weekday is wrong on its coming date, as Elena Colombi in December 2026`() {
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val scraperLogger = LoggerFactory.getLogger(PasticheProgrammePageScraper::class.java) as Logger
        scraperLogger.addAppender(appender)
        val colombi =
            try {
                december().single { it.title == "Elena Colombi" }
            } finally {
                scraperLogger.detachAppender(appender)
                appender.stop()
            }

        colombi.eventDate shouldBe LocalDate.of(2026, 12, 20)
        colombi.endDate shouldBe LocalDate.of(2026, 12, 20)
        val warning = appender.list.single { it.level == Level.WARN }
        warning.formattedMessage shouldBe "Pastiche 'Elena Colombi' prints 'Sat, 20th December', whose weekday falls on 2025-12-20; keeping 2026-12-20"
    }

    @Test
    fun `moves a mistyped weekday into the next year when this year's date has passed`() {
        scrape(row("Mon, 2nd Jan", "Someone", "Live"), at = "2026-03-10T10:00:00Z").single().eventDate shouldBe LocalDate.of(2027, 1, 2)
    }

    @Test
    fun `keeps a past night within a month on its printed weekday`() {
        scrape(row("Thurs, 22nd Oct", "Someone", "Live"), at = "2026-11-20T10:00:00Z").single().eventDate shouldBe LocalDate.of(2026, 10, 22)
    }

    @Test
    fun `drops the Christmas fair as a market, as on the December 2026 page`() {
        december().map { it.sourceUrl } shouldNotContain "https://pasticheinternational.com/christmas-fair-i-13-12"
        PasticheProgrammePageScraper.isOutOfScope("Pastiche Christmas Fair", null) shouldBe true
        PasticheProgrammePageScraper.isOutOfScope("Fairground Attraction", null) shouldBe false
    }

    // Event 17516: the venue renamed the fair `Pastiche Christmas Hang + Records`, and its page kept the name.
    @Test
    fun `drops a row whose own page names a fair, whatever the title says`() {
        val hang =
            row(
                "Sun, 13th Dec",
                "Pastiche Christmas Hang<br> + </b>Records<b>",
                null,
                button = """<a href="christmas-fair-i-13-12"><b>FREE ENTRY</b></a>""",
                blurb = "Our very own little christmas market with lots of goodies, mulled wine and DJ sets all day."
            )

        scrape(hang, at = "2026-12-10T10:00:00Z").shouldBeEmpty()
        scrape(row("Sun, 13th Dec", "Someone", "Live", button = """<a href="someone-i-13-12">TICKETS</a>"""), at = "2026-12-10T10:00:00Z")
            .single()
            .title shouldBe "Someone"
    }

    @Test
    fun `drops the venue's name from the first title line, as Pastiche NYE`() {
        val nye = december().single { it.eventDate == LocalDate.of(2026, 12, 31) }

        nye.title shouldBe "NYE"
        nye.artists.shouldBeEmpty()
        scrape(row("Sat, 24th Oct", "Pastiche", "Live")).single().title shouldBe "Pastiche"
    }

    @Test
    fun `bills nobody for a jam night, as Ambient Jam Night`() {
        val jam = december().single { it.title == "Ambient Jam Night" }

        jam.subtitle shouldBe "Live"
        jam.eventType shouldBe "CONCERT"
        jam.artists.shouldBeEmpty()
        scrape(row("Sat, 24th Oct", "Tuesday Jam Session", "Live")).single().artists.shouldBeEmpty()
        scrape(row("Sat, 24th Oct", "Pearl Jam", "Live")).single().artists.map { it.name } shouldContainExactly listOf("Pearl Jam")
    }

    @Test
    fun `bills the title as DJ for a hybrid or vinyl night, as Gavsborg and Elena Colombi`() {
        val december = december()

        december.single { it.title == "Gavsborg" }.artists shouldContainExactly listOf(ScrapedArtist("Gavsborg", ArtistRole.DJ))
        december.single { it.title == "Elena Colombi" }.artists shouldContainExactly listOf(ScrapedArtist("Elena Colombi", ArtistRole.DJ))
        scrape(row("Sat, 24th Oct", "Someone", "Vinyl")).single().artists shouldContainExactly listOf(ScrapedArtist("Someone", ArtistRole.DJ))
        scrape(row("Sat, 24th Oct", "Someone", "Hybridity")).single().artists.shouldBeEmpty()
    }

    @Test
    fun `bills nobody for a hybrid jam night`() {
        scrape(row("Sat, 24th Oct", "Ambient Jam Night", "Hybrid")).single().artists.shouldBeEmpty()
    }

    @Test
    fun `splits a one-line duo the event page names apart, live over hybrid, as event 16827`() {
        val night = december().single { it.title == "Mehmet Aslan & Hogir" }
        val text =
            "Mehmet Aslan &amp; Hogir Göregen<br><br>Developed alongside Hogir, the project explores heritage." +
                "<br><br>Hogir Göregen is a Berlin-based percussionist.<br><br>Mehmet Aslan is a Swiss-Turkish musician, DJ, producer."
        val enriched = PasticheEventPageScraper().enrich(night, eventPage("<h1>Sat, 12th December</h1>", text)) ?: error("no enrichment")

        night.subtitle shouldBe "Hybrid/Live"
        night.artists shouldContainExactly listOf(ScrapedArtist("Mehmet Aslan & Hogir", ArtistRole.HEADLINER))
        enriched.artists shouldContainExactly listOf(ScrapedArtist("Mehmet Aslan", ArtistRole.HEADLINER), ScrapedArtist("Hogir", ArtistRole.HEADLINER))
    }

    @Test
    fun `keeps a one-line duo whole when its blurb does not name the parts apart`() {
        val named = scrape(row("Sat, 24th Oct", "Salt &amp; Pepper", "Live", blurb = "Salt &amp; Pepper return with a new album.")).single()
        val half = scrape(row("Sat, 24th Oct", "Salt &amp; Pepper", "Live", blurb = "Pepper wrote the songs.")).single()

        named.artists.map { it.name } shouldContainExactly listOf("Salt & Pepper")
        half.artists.map { it.name } shouldContainExactly listOf("Salt & Pepper")
    }

    @Test
    fun `keeps a one-line duo whole when its blurb names the parts only joined`() {
        val joined = listOf("Salt and Pepper", "Salt und Pepper", "Salt + Pepper", "Salt, Pepper", "Pepper and Salt")

        joined.forEach { blurb ->
            scrape(row("Sat, 24th Oct", "Salt &amp; Pepper", "Live", blurb = "$blurb bring their set.")).single().artists.map { it.name } shouldContainExactly
                listOf("Salt & Pepper")
        }
    }

    @Test
    fun `keeps a one-line duo whole when its blurb names one part alone and the other only joined`() {
        val night = scrape(row("Sat, 24th Oct", "Salt &amp; Pepper", "Live", blurb = "Salt and Pepper bring their set. Pepper wrote the songs.")).single()

        night.artists.map { it.name } shouldContainExactly listOf("Salt & Pepper")
    }

    @Test
    fun `splits a one-line duo whose blurb names each part alone`() {
        val night = scrape(row("Sat, 24th Oct", "Salt &amp; Pepper", "Live", blurb = "Salt and Pepper meet. Salt sings, and Pepper plays.")).single()

        night.artists.map { it.name } shouldContainExactly listOf("Salt", "Pepper")
    }

    @Test
    fun `types a night without a format as a party when the event page calls it a dance event, as event 16830`() {
        val nye = december().single { it.title == "NYE" }
        val text = "This year we have decided to welcome you for our first ever dance event.<br><br>Join us for our first ever dance party at Pastiche!"
        val enriched = PasticheEventPageScraper().enrich(nye, eventPage("<h1>Thu, 31st December<br>20:00 - 04:00</h1>", text)) ?: error("no enrichment")

        nye.eventType shouldBe "CONCERT"
        enriched.eventType shouldBe "PARTY"
        enriched.typeIsFallback shouldBe false
        enriched.artists.shouldBeEmpty()
    }

    @Test
    fun `types a night as a party only when its format line names no format`() {
        val party = scrape(row("Sat, 24th Oct", "Someone", null, blurb = "Our first dance party.")).single()
        val hybrid = scrape(row("Sat, 24th Oct", "Someone", "Hybrid", blurb = "An album listening party.")).single()

        party.eventType shouldBe "PARTY"
        party.typeIsFallback shouldBe false
        party.artists.shouldBeEmpty()
        hybrid.eventType shouldBe "CONCERT"
        hybrid.typeIsFallback shouldBe true
        scrape(row("Sat, 24th Oct", "Someone", null, blurb = "Bring a partygoer.")).single().eventType shouldBe "CONCERT"
    }

    @Test
    fun `infers the year from the printed weekday across the turn of the year`() {
        val scraped = scrape(row("Fri, 1st Jan", "Someone", "Live"), at = "2026-12-20T10:00:00Z").single()

        scraped.eventDate shouldBe LocalDate.of(2027, 1, 1)
        scraped.endDate.shouldBeNull()
        scraped.sourceUrl shouldBe sourceUrl
        scraped.sourceId shouldBe "pastiche:2027-01-01-someone"
    }

    @Test
    fun `skips a row whose date cannot be read`() {
        scrape(row("Soon", "Someone", "Live")).shouldBeEmpty()
        scrape(row("Fri, 31st Feb", "Someone", "Live")).shouldBeEmpty()
    }

    @Test
    fun `types a night by its format line and falls back to a concert`() {
        scrape(row("Sat, 24th Oct", "Pub Quiz", "with prizes")).single().eventType shouldBe "QUIZ"
        scrape(row("Sat, 24th Oct", "Back to Mine", "Book Talk")).single().eventType shouldBe "READING"
        val untyped = scrape(row("Sat, 24th Oct", "Ambient Sunday", null)).single()
        untyped.eventType shouldBe "CONCERT"
        untyped.typeIsFallback shouldBe true
        untyped.artists.shouldBeEmpty()
        scrape(row("Sat, 24th Oct", "Someone", "DJ Set")).single().artists shouldContainExactly listOf(ScrapedArtist("Someone", ArtistRole.DJ))
    }

    @Test
    fun `bills each act of a shared night by its title line, as event 13056`() {
        val night = scrape(row("Thurs, 12th Nov", "Rikuto Fujimoto<br />\nJongho &#x26; Fe<br />\n", "Hybrid / Live")).single()

        night.title shouldBe "Rikuto Fujimoto, Jongho & Fe"
        night.subtitle shouldBe "Hybrid / Live"
        night.artists.map { it.name } shouldContainExactly listOf("Rikuto Fujimoto", "Jongho", "Fe")
    }

    @Test
    fun `marks the later DJ of a one-line b2b`() {
        // #5753: the pair shows on one line-up row.
        scrape(row("Sat, 24th Oct", "Rikuto Fujimoto b2b Jongho", "Live")).single().artists.map { it.name to it.b2bWithPrevious } shouldContainExactly
            listOf("Rikuto Fujimoto" to false, "Jongho" to true)
    }

    @Test
    fun `keeps an ampersand in a one-line act`() {
        scrape(row("Sat, 24th Oct", "Salt &amp; Pepper", "Live")).single().artists.map { it.name } shouldContainExactly listOf("Salt & Pepper")
    }

    @Test
    fun `drops a row whose blurb names a workshop, as event 13057`() {
        val html =
            row("Tues, 17th Nov", "Taiwanese Bubble Tea &#x26; DIY Instrument Making", null, blurb = "Fun and open workshop for participants of all ages.")

        scrape(html).shouldBeEmpty()
    }

    @Test
    fun `keeps a row whose blurb names the record fair`() {
        scrape(row("Sat, 24th Oct", "Someone", "Live", blurb = "Stay after our record fair.")).single().title shouldBe "Someone"
    }

    @Test
    fun `bills a listening session's host when the blurb calls the host a DJ, as event 13059`() {
        val html = row("Sun, 22nd Nov", "Lovie", "Listening Session", blurb = "The NYC based DJ hosts a themed listening session.")

        scrape(html).single().artists shouldContainExactly listOf(ScrapedArtist("Lovie", ArtistRole.DJ))
    }

    @Test
    fun `bills nobody for a listening session whose blurb names no DJ, as event 13060`() {
        val html = row("Fri, 27th Nov", "Palestinian Sound Archive", "Listening Session", blurb = "We host the archival platform and label.")

        scrape(html).single().artists.shouldBeEmpty()
    }

    @Test
    fun `reads a free entry button`() {
        val html = row("Sat, 24th Oct", "Someone", "Live", button = """<a href="someone-i-24-10" rel="history"><b>FREE</b></a>""")
        val scraped = scrape(html).single()

        scraped.free shouldBe true
        scraped.ticketUrl.shouldBeNull()
        scraped.sourceUrl shouldBe "https://pasticheinternational.com/someone-i-24-10"
    }

    @Test
    fun `adds the poster and the full text from the event page`() {
        val enriched =
            PasticheEventPageScraper().enrich(listing(), fixtureDocument("pastiche/pastiche-ramzi.html", ramziUrl)) ?: error("no enrichment")

        enriched.imageUrl shouldBe "https://freight.cargo.site/w/1200/i/M3166503320842509328530710884728/RAMZi-digi-3.jpeg"
        val description = enriched.description ?: error("no description")
        description shouldStartWith "RAMZi is the solo project of musician, DJ, and multidisciplinary artist Phoebé Guillemot from Montreal/ Tiohtià:ke."
        description shouldEndWith "Stasis, Mood Hut, RVNG Intl., 12th Isle, and Music From Memory."
        description.lines().size shouldBe 2
    }

    // The venue bolds a word in the prose and puts a player's instruments in italic (#6023).
    @Test
    fun `keeps the bold and italic of the event page's text`() {
        val url = "https://pasticheinternational.com/ambient-jam-night-i-15-12"
        val enriched =
            PasticheEventPageScraper().enrich(listing(), fixtureDocument("pastiche/pastiche-ambient-jam-night.html", url)) ?: error("no enrichment")

        val description = enriched.description ?: error("no description")
        description shouldContain "a free-form jam made for **anyone** interested"
        description shouldContain "_Flute_"
    }

    // Every event page strips to the text stored before #6023, whitespace aside.
    @Test
    fun `strips the markup to the plain text stored before`() {
        listOf("pastiche-ramzi.html", "pastiche-ambient-jam-night.html").forEach { fixture ->
            val content = fixtureDocument("pastiche/$fixture", ramziUrl).selectFirst("div.pages bodycopy") ?: error("no content")
            val column = content.selectFirst("column-set > column-unit[slot=1]") ?: error("no text")
            stripMarkupOrNull(column.paragraphText(keepMarkup = true))?.collapsed() shouldBe column.paragraphText()?.collapsed()
        }
    }

    private fun String.collapsed() = replace(Regex("""\s+"""), " ").trim()

    @Test
    fun `takes the start and end from the event page's heading, as event 13056`() {
        val enriched = PasticheEventPageScraper().enrich(listing(), eventPage("<h1>Thurs, 12th November &nbsp; &nbsp;<br />\n20:00 - 23:00<br />\n</h1>"))

        enriched?.startTime shouldBe LocalTime.of(20, 0)
        enriched?.endTime shouldBe LocalTime.of(23, 0)
        enriched?.endDate shouldBe listing().eventDate
    }

    @Test
    fun `clears the programme's end when the event page states a start alone`() {
        val enriched = PasticheEventPageScraper().enrich(listing(), eventPage("<h1>Thurs, 12th November<br />20:00</h1>"))

        enriched?.startTime shouldBe LocalTime.of(20, 0)
        enriched?.endTime.shouldBeNull()
        enriched?.endDate.shouldBeNull()
    }

    @Test
    fun `reads past an empty heading to the one with the times, as event 13059`() {
        val enriched = PasticheEventPageScraper().enrich(listing(), eventPage("<h1><br /></h1><h1>Sun, 22th November<br />20:00 - 22:30</h1>"))

        enriched?.endTime shouldBe LocalTime.of(22, 30)
    }

    @Test
    fun `keeps the programme's times when the event page states none`() {
        val enriched = PasticheEventPageScraper().enrich(listing(), eventPage("<h1>Thurs, 12th November</h1>"))

        enriched?.startTime shouldBe listing().startTime
        enriched?.endTime shouldBe listing().endTime
    }

    @Test
    fun `reads a free RSVP below the columns as free entry, as event 15456`() {
        val page =
            Jsoup.parse(
                """<div class="pages"><bodycopy><h1>Sat, 28th November<br />16:30</h1>""" +
                    """<column-set><column-unit slot="1">Instore set.</column-unit></column-set><hr />""" +
                    """FREE RSVP!<br /><shop-product product-id="1"></shop-product><br />Event starts at 16:30</bodycopy></div>""",
                ramziUrl
            )

        PasticheEventPageScraper().enrich(listing(), page)?.free shouldBe true
    }

    @Test
    fun `keeps a night without a free-entry phrase paid`() {
        val enriched = PasticheEventPageScraper().enrich(listing(), eventPage("<h1>Thurs, 12th November</h1>"))

        enriched?.free shouldBe false
    }

    @Test
    fun `keeps a free entry button the event page does not repeat`() {
        val enriched = PasticheEventPageScraper().enrich(listing().copy(free = true), eventPage("<h1>Thurs, 12th November</h1>"))

        enriched?.free shouldBe true
    }

    @Test
    fun `returns nothing for an event page without content`() {
        PasticheEventPageScraper().enrich(listing(), Jsoup.parse("<html><body></body></html>", ramziUrl)).shouldBeNull()
    }

    // #6312: a SOLD OUT button still links the shop page, FREE ENTRY marks the night free, and RSVP! sells nothing.
    @Test
    fun `keeps a sold-out night's shop link, and reads RSVP as no ticket`() {
        val nights = scrape(fixtureText("pastiche/pastiche-programme-december-2026-12-10.html"), at = "2026-12-10T10:00:00Z")

        val kWata = nights.single { it.eventDate == LocalDate.of(2026, 12, 10) }
        kWata.ticketUrl shouldBe "https://pasticheinternational.com/k-wata-i-10-12"
        kWata.soldOut shouldBe true
        kWata.free shouldBe false
        nights.single { it.eventDate == LocalDate.of(2026, 12, 12) }.soldOut shouldBe false
        nights.single { it.eventDate == LocalDate.of(2026, 12, 15) }.ticketUrl.shouldBeNull()
    }

    // #6526: on the December 2026 page the jam night's button opened Elena Colombi's page, and the two rows were one event.
    @Test
    fun `keys two rows that share one page link apart, and gives the page to the night it names`() {
        val nights = scrape(fixtureText("pastiche/pastiche-programme-december-2026-12-14.html"), at = "2026-12-14T10:00:00Z")
        val colombiUrl = "https://pasticheinternational.com/elena-colombi-i-20-12"

        val jam = nights.single { it.eventDate == LocalDate.of(2026, 12, 15) }
        jam.title shouldBe "Ambient Jam Night"
        jam.sourceId shouldBe "pastiche:2026-12-15-ambient-jam-night"
        jam.sourceUrl shouldBe sourceUrl
        jam.ticketUrl.shouldBeNull()
        jam.description shouldStartWith "Our very first Ambient Jam Night!"
        val colombi = nights.single { it.eventDate == LocalDate.of(2026, 12, 20) }
        colombi.title shouldBe "Elena Colombi"
        colombi.sourceId shouldBe "pastiche:2026-12-20-elena-colombi"
        colombi.sourceUrl shouldBe colombiUrl
        colombi.ticketUrl shouldBe colombiUrl
        nights.map { it.sourceId }.toSet().size shouldBe nights.size
    }

    @Test
    fun `keys a row by date and title when its page names another night, and keeps the programme as its link`() {
        val moved = scrape(row("Sat, 24th Oct", "Someone", "Live", button = """<a href="someone-else-i-20-12">TICKETS</a>""")).single()

        moved.sourceId shouldBe "pastiche:2026-10-24-someone"
        moved.sourceUrl shouldBe sourceUrl
        moved.ticketUrl.shouldBeNull()
        scrape(row("Sat, 24th Oct", "Someone", "Live", button = """<a href="someone-i-24-10">TICKETS</a>""")).single().sourceId shouldBe
            "pastiche:someone-i-24-10"
        events[1].sourceId shouldBe "pastiche:megiapa-i-live-i-27-10-1"
    }

    @Test
    fun `gives a shared page without a date to neither row`() {
        val button = """<a href="our-nights">TICKETS</a>"""
        val nights = scrape(row("Sat, 24th Oct", "One", "Live", button = button) + row("Sun, 25th Oct", "Two", "Live", button = button))

        nights.map { it.sourceId } shouldContainExactly listOf("pastiche:2026-10-24-one", "pastiche:2026-10-25-two")
        nights.map { it.sourceUrl }.distinct() shouldContainExactly listOf(sourceUrl)
        scrape(row("Sat, 24th Oct", "One", "Live", button = button)).single().sourceId shouldBe "pastiche:our-nights"
    }

    @Test
    fun `marks a night free by its FREE ENTRY button`() {
        val html =
            fixtureText("pastiche/pastiche-programme-december-2026-12-10.html")
                .replace(">SOLD OUT<", ">FREE ENTRY<")
        val kWata = scrape(html, at = "2026-12-10T10:00:00Z").single { it.eventDate == LocalDate.of(2026, 12, 10) }

        kWata.free shouldBe true
        kWata.ticketUrl.shouldBeNull()
    }

    private fun december() = scrape(fixtureText("pastiche/pastiche-programme-december.html"), at = "2026-12-03T10:00:00Z")

    private fun listing() = events.first().copy(description = "short")

    private fun eventPage(
        heading: String,
        text: String = "Text."
    ) = Jsoup.parse(
        """<div class="pages"><bodycopy>$heading<column-set><column-unit slot="1">$text</column-unit></column-set></bodycopy></div>""",
        ramziUrl
    )

    private fun row(
        date: String,
        title: String,
        format: String?,
        button: String = "",
        blurb: String = "Text."
    ) = """
        <div class="pages"><div class="page"><bodycopy><column-set>
        <column-unit slot="0" span="3"><span>$date</span><br><br><span>20:00</span></column-unit>
        <column-unit slot="1" span="5"><span><b>$title</b><i><br><span>${format.orEmpty()}*</span></i></span></column-unit>
        <column-unit slot="2" span="4"><span>$blurb</span><br>$button</column-unit>
        </column-set></bodycopy></div></div>
    """

    private fun scrape(
        html: String,
        at: String = "2026-10-17T10:00:00Z"
    ): List<ScrapedEvent> =
        PasticheProgrammePageScraper(Clock.fixed(Instant.parse(at), ZoneId.of("Europe/Berlin"))).scrape(Jsoup.parse(html, sourceUrl), sourceUrl)
}
