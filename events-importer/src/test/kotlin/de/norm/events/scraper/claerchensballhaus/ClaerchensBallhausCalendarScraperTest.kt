package de.norm.events.scraper.claerchensballhaus

import de.norm.events.event.EventType
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.isForChildren
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

private const val BASE_URL = "https://claerchensball.haus/programm/"

/** The `/programm/` page saved on 2026-10-23. */
fun claerchensCalendar(): Document = fixtureDocument("claerchensballhaus/claerchensballhaus-overview.html", BASE_URL)

class ClaerchensBallhausCalendarScraperTest {
    private val events = ClaerchensBallhausCalendarScraper().scrape(claerchensCalendar(), BASE_URL)

    private fun event(sourceId: String) = events.single { it.sourceId == "claerchens_ballhaus:$sourceId" }

    @Test
    fun `keeps every in-scope occurrence, each under its own key`() {
        events shouldHaveSize 99
        events.map { it.sourceId }.toSet() shouldHaveSize 99
        events.filterNot { it.isForChildren } shouldHaveSize 97
    }

    @Test
    fun `reads a guest concert fully`() {
        val concert = event("2026-12-06-2000-musik-der-welt-tango-tenors")

        concert.title shouldBe "Tango Tenors"
        concert.eventType shouldBe EventType.CONCERT.name
        concert.eventDate shouldBe LocalDate.of(2026, 12, 6)
        concert.startTime shouldBe LocalTime.of(20, 0)
        concert.sourceUrl shouldBe "https://claerchensball.haus/musik-der-welt-tango-tenors/"
        concert.ticketUrl shouldBe "https://www.yesticket.org/event/en/tango-tenors-06-12-26/"
        concert.imageUrl!! shouldEndWith "tango-tenors-duo-clean-819x1024.jpg"
        concert.artists.map { it.name } shouldContainExactly listOf("Tango Tenors")
    }

    @Test
    fun `bills a concert's act without the Konzert suffix or a voice type`() {
        event("2026-11-12-1900-donata-konzert").artists.map { it.name } shouldContainExactly listOf("Donata")
        event("2027-02-10-1939-susanna-hurrell-soprano-songs-by-candlelight").artists.map { it.name } shouldContainExactly listOf("Susanna Hurrell")
        event("2026-11-08-1700-sonntagskonzert-im-spiegelsaal-10").artists.shouldBeEmpty()
    }

    @Test
    fun `bills no act for the children's and family concerts, and still bills a guest whose title says Konzert`() {
        event("2026-11-08-1200-sonntagskonzert-im-spiegelsaal-9").artists.shouldBeEmpty()
        event("2026-12-06-1400-familienkonzert-im-spiegelsaal").artists.shouldBeEmpty()
        event("2026-05-07-2000-berlin-session-strings-konzert-2").artists.map { it.name } shouldContainExactly listOf("Berlin Session Strings")
        event("2026-06-25-1900-reflections-viva-la-musica-konzert").artists.shouldNotBeEmpty()
    }

    // Event 21365: `Open Sunday` is the house's open mic, not an act.
    @Test
    fun `bills no act for the Open Sunday open mic`() {
        val page =
            """<script>var c = { eventSources: [[{"title":"Open Sunday","start":"2027-01-17T20:00:00",""" +
                """"details":"<p>Konzert + Open Mic im Spiegelsaal</p>","permalink":"https://claerchensball.haus/open-sunday/"}]] };</script>"""

        val night = ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse(page, BASE_URL), BASE_URL).single()

        night.eventType shouldBe EventType.CONCERT.name
        night.artists.shouldBeEmpty()
    }

    @Test
    fun `types a class followed by a dance night as a party, and keeps the schedule as its text`() {
        val salsa = event("2026-11-02-1900-salsa")

        salsa.eventType shouldBe EventType.PARTY.name
        salsa.description shouldBe "Tanzkurs: 19:00 - 20:15\nTanzabend: 20:15 - 0:00"
        salsa.artists.shouldBeEmpty()
        event("2026-11-04-1830-tango").eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `gives a tango night the genre Tango, and no other night a genre`() {
        // Event 14872, a Tango night on 2027-01-27, had no genre.
        val tango = event("2026-11-04-1830-tango")

        tango.description shouldBe "18:30 Uhr - Anfängerkurs\n19:30 Uhr - Alle Niveaus\n20:30 Uhr - Milonga"
        normalizeGenre(tango.storedGenre()) shouldContainExactly listOf("Tango")
        tango.eventType shouldBe EventType.PARTY.name
        events.filter { it.genre != null }.map { it.title }.distinct() shouldContainExactly listOf("Tango")
    }

    @Test
    fun `types a slam or a salon as a reading, and a night with no cue as other`() {
        event("2026-11-01-2000-kiezpoeten-clarchens-crime-slam").eventType shouldBe EventType.READING.name
        event("2026-10-23-1930-salon-fahig-teamspirit-oder-eusozialitat-bei-insekten").eventType shouldBe EventType.READING.name
        val maBaker = event("2026-10-31-2000-ma-baker-2")
        maBaker.eventType shouldBe EventType.OTHER.name
        maBaker.typeIsFallback shouldBe true
    }

    @Test
    fun `takes a ticket link only from a ticket shop`() {
        event("2026-11-03-1915-swing").ticketUrl.shouldBeNull()
        event("2026-11-08-1700-sonntagskonzert-im-spiegelsaal-10").ticketUrl.shouldBeNull()
    }

    @Test
    fun `drops the history talk, workshops, the wine dinner and the sing-along, and marks the children's concerts`() {
        val titles = events.map { it.title }

        titles shouldNotContain "Vortrag über Clärchens Geschichte im Spiegelsaal"
        titles shouldNotContain "Swing Workshop im Spiegelsaal"
        titles shouldNotContain "Weinmahleins"
        titles shouldNotContain "YesChoir!"
        events.filter { it.isForChildren }.map { it.title }.shouldContainExactlyInAnyOrder("Kinderkonzert im Spiegelsaal", "Familienkonzert im Spiegelsaal")
    }

    // The entries for 2026-11-15 and 2026-12-13 carry no text, and both were stored as concerts.
    @Test
    fun `drops a YesChoir entry that carries no text`() {
        val page =
            """<script>var c = { eventSources: [[{"title":"YesChoir!","start":"2026-11-15T16:30:00","details":"","permalink":"https://claerchensball.haus/yeschoir-2/"}]] };</script>"""

        ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse(page, BASE_URL), BASE_URL).shouldBeEmpty()
    }

    @Test
    fun `drops the reading meet-up and keeps a reading`() {
        val page =
            """<script>var c = { eventSources: [[""" +
                """{"title":"Meet &amp; Read – Lesetreffen","start":"2026-11-15T15:00:00","details":"<p>Gemeinsames Lesen</p>",""" +
                """"permalink":"https://claerchensball.haus/meet-read-lesetreffen/"},""" +
                """{"title":"Lesung im Spiegelsaal","start":"2026-11-16T20:00:00","details":"","permalink":"https://claerchensball.haus/lesung/"}""" +
                """]] };</script>"""

        val reading = ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse(page, BASE_URL), BASE_URL).single()

        reading.title shouldBe "Lesung im Spiegelsaal"
        reading.eventType shouldBe EventType.READING.name
    }

    // The Filmvorführung of 2027-01-25 was dropped as a guided tour (#7595).
    @Test
    fun `drops a title that starts a word with an out-of-scope keyword, and keeps one that ends a word with it`() {
        fun entry(
            index: Int,
            title: String
        ) = """{"title":"$title","start":"2027-01-25T20:00:00","details":"","permalink":"https://claerchensball.haus/entry-$index/"}"""
        val page =
            """<script>var c = { eventSources: [[""" +
                listOf(
                    "Filmvorführung – Berlin: Die Sinfonie der Großstadt (1927)",
                    "Aufführung im Spiegelsaal",
                    "Weißführung",
                    "Führung durch das Haus",
                    "Führungen im Ballhaus",
                    "Tango Workshops"
                ).mapIndexed(::entry).joinToString(",") +
                """]] };</script>"""

        val titles = ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse(page, BASE_URL), BASE_URL).map { it.title }

        titles shouldContainExactly listOf("Filmvorführung – Berlin: Die Sinfonie der Großstadt (1927)", "Aufführung im Spiegelsaal", "Weißführung")
    }

    // Event 21896 was OTHER.
    @Test
    fun `types a Filmvorführung as a screening, also with a concert word, and not a word that only contains Film`() {
        val page =
            """<script>var c = { eventSources: [[""" +
                """{"title":"Filmvorführung – Berlin: Die Sinfonie der Großstadt (1927)","start":"2027-01-25T20:00:00",""" +
                """"details":"<p>Mit Live-Begleitung am Flügel, ein Konzert zum Stummfilm</p>","permalink":"https://claerchensball.haus/film/"},""" +
                """{"title":"Filmmusik – Konzert","start":"2027-01-26T20:00:00","details":"","permalink":"https://claerchensball.haus/filmmusik/"},""" +
                """{"title":"Kurzfilmabend","start":"2027-01-27T20:00:00","details":"","permalink":"https://claerchensball.haus/kurzfilm/"}""" +
                """]] };</script>"""

        val types = ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse(page, BASE_URL), BASE_URL).associate { it.title to it.eventType }

        types shouldBe
            mapOf(
                "Filmvorführung – Berlin: Die Sinfonie der Großstadt (1927)" to EventType.SCREENING.name,
                "Filmmusik" to EventType.CONCERT.name,
                "Kurzfilmabend" to EventType.OTHER.name
            )
    }

    @Test
    fun `keeps a concert the audience sings along to`() {
        val page =
            """<script>var c = { eventSources: [[{"title":"SingAlong – Das große Mitsing-Konzert","start":"2026-11-20T20:00:00","details":"<p>Ein Sing-along mit Band</p>","permalink":"https://claerchensball.haus/singalong/"}]] };</script>"""

        ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse(page, BASE_URL), BASE_URL).single().eventType shouldBe EventType.CONCERT.name
    }

    // Event 16995 was OTHER and event 16991 COMEDY: a talk's text is only its two speakers. Event 21366 adds a language note.
    @Test
    fun `types a text of two speakers as a reading, also under a Kabarett title, and keeps a concert or a dance night with mit`() {
        val page =
            """<script>var c = { eventSources: [[""" +
                """{"title":"Mythen der Stadtgeschichte","start":"2027-01-20T19:30:00","details":"<p>mit Erika Beispiel &amp; Max von Muster</p>",""" +
                """"permalink":"https://claerchensball.haus/mythen/"},""" +
                """{"title":"Das echte Berliner Kabarett enthüllt","start":"2027-02-25T19:30:00","details":"<p>Mit Anna Probe &amp; Otto Test</p>",""" +
                """"permalink":"https://claerchensball.haus/kabarett-talk/"},""" +
                """{"title":"Duo Beispiel – Konzert","start":"2027-03-01T20:00:00","details":"<p>mit Erika Beispiel &amp; Max Muster</p>",""" +
                """"permalink":"https://claerchensball.haus/duo-konzert/"},""" +
                """{"title":"Swing","start":"2027-03-02T19:00:00","details":"<p>mit Anna Probe &amp; Otto Test</p><p>Tanzabend: 20:15 - 0:00</p>",""" +
                """"permalink":"https://claerchensball.haus/swing-mit/"},""" +
                """{"title":"Abend im Spiegelsaal","start":"2027-03-03T20:00:00","details":"<p>Ein Abend mit Musik &amp; Tanz für alle</p>",""" +
                """"permalink":"https://claerchensball.haus/abend/"},""" +
                """{"title":"WARS ON DRUGS: Eine Geschichte","start":"2027-02-23T19:30:00",""" +
                """"details":"<p>mit Erika Beispiel &amp; Max Muster</p><p>(Veranstaltung auf Englisch)</p>",""" +
                """"permalink":"https://claerchensball.haus/wars-on-drugs/"}""" +
                """]] };</script>"""

        val types = ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse(page, BASE_URL), BASE_URL).associate { it.title to it.eventType }

        types shouldBe
            mapOf(
                "Mythen der Stadtgeschichte" to EventType.READING.name,
                "Das echte Berliner Kabarett enthüllt" to EventType.READING.name,
                "Duo Beispiel" to EventType.CONCERT.name,
                "Swing" to EventType.PARTY.name,
                "Abend im Spiegelsaal" to EventType.OTHER.name,
                "WARS ON DRUGS: Eine Geschichte" to EventType.READING.name
            )
    }

    // Events 15485–15487 were OTHER with no ticket link, and the Dinnershow of 2027-03-25 was dropped as a dinner.
    @Test
    fun `types a Komödie as comedy, reads an Eventim Light link and keeps a Dinnershow`() {
        val page =
            """<script>var c = { eventSources: [[""" +
                """{"title":"ABBA &#8211; Musical Kom&ouml;die","start":"2026-12-10T19:30:00","details":"<p>Ein Abend voller Hits</p>",""" +
                """"permalink":"https://claerchensball.haus/abba-musical-komodie/","customLink":"https://www.eventim-light.com/de/a/123/e/456"},""" +
                """{"title":"Dinnershow &#8211; Kom&ouml;die","start":"2027-03-25T19:00:00","details":"",""" +
                """"permalink":"https://claerchensball.haus/dinnershow-komodie/"},""" +
                """{"title":"Candlelight Dinner im Spiegelsaal","start":"2027-03-26T19:00:00","details":"",""" +
                """"permalink":"https://claerchensball.haus/candlelight-dinner/"}""" +
                """]] };</script>"""

        val nights = ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse(page, BASE_URL), BASE_URL)

        nights.map { it.title } shouldContainExactly listOf("ABBA – Musical Komödie", "Dinnershow – Komödie")
        nights.map { it.eventType }.distinct() shouldContainExactly listOf(EventType.COMEDY.name)
        nights.none { it.typeIsFallback } shouldBe true
        nights.flatMap { it.artists }.shouldBeEmpty()
        nights.first().ticketUrl shouldBe "https://www.eventim-light.com/de/a/123/e/456"
    }

    // Events 20161 and its series: `Einlass 16:30 Uhr` is the whole text.
    @Test
    fun `reads the doors a concert's text states before its start`() {
        fun concert(text: String) =
            ClaerchensBallhausCalendarScraper()
                .scrape(
                    Jsoup.parse(
                        """<script>var c = { eventSources: [[{"title":"Sonntagskonzert im Spiegelsaal","start":"2027-02-21T17:00:00",""" +
                            """"details":"<p>$text</p>","permalink":"https://claerchensball.haus/sonntagskonzert-im-spiegelsaal/"}]] };</script>""",
                        BASE_URL
                    ),
                    BASE_URL
                ).single()

        concert("Einlass 16:30 Uhr").doorsTime shouldBe LocalTime.of(16, 30)
        concert("Einlass: 16:30 Uhr").doorsTime shouldBe LocalTime.of(16, 30)
        concert("Einlass 17:00 Uhr").doorsTime shouldBe null
        concert("Ein Abend").doorsTime shouldBe null
    }

    @Test
    fun `returns nothing for a page without the calendar`() {
        ClaerchensBallhausCalendarScraper().scrape(Jsoup.parse("<script>let x = 1;</script>", BASE_URL), BASE_URL).shouldBeEmpty()
    }
}
