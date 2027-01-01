package de.norm.events.scraper.showfenster

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.isForChildren
import de.norm.events.scraper.wixFitted
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class ShowfensterOverviewPageScraperTest {
    private val events: List<ScrapedEvent> by lazy {
        ShowfensterOverviewPageScraper().scrape(fixtureDocument("showfenster/showfenster-overview.html", BASE_URL), BASE_URL)
    }

    private fun on(
        date: String,
        titleStart: String
    ): ScrapedEvent = events.single { it.eventDate == LocalDate.parse(date) && it.title.startsWith(titleStart) }

    @Test
    fun `reads every event in scope, with past nights the upsert drops`() {
        // 56 in the payload, and 7 children's shows are marked.
        events shouldHaveSize 56
        events.count { it.isForChildren } shouldBe 7
    }

    // Event 15724: a show filed as `buehnenveranstaltung` names its performer before the dash, as comedy does.
    @Test
    fun `bills a show's performer from the title, but not a format`() {
        assertSoftly {
            events.first { it.title == "Bridge Markland - Faust in the Box" }.artists.map { it.name } shouldBe listOf("Bridge Markland")
            events.first { it.title == "Improtheater - Klubbekanntschaften" }.artists.shouldBeEmpty()
        }
    }

    @Test
    fun `reads a concert in full`() {
        val event = on("2026-10-17", "Nadia Lafi")
        assertSoftly(event) {
            title shouldBe "Nadia Lafi - Konzert"
            eventType shouldBe "CONCERT"
            startTime shouldBe LocalTime.of(19, 30)
            endDate shouldBe LocalDate.of(2026, 10, 17)
            endTime shouldBe LocalTime.of(22, 0)
            description shouldBe "Jazz, Swing, Chanson"
            genre shouldBe "Jazz, Swing"
            artists.map { artist -> artist.name } shouldBe listOf("Nadia Lafi")
            sourceUrl shouldBe "https://www.showfenster-show.de/event-details/nadia-lafi-konzert"
            sourceId shouldBe "showfenster:$NADIA_LAFI_ID"
            ticketUrl shouldBe "https://eventfrog.de/de/p/konzerte/jazz-blues/nadia-lafi-konzert-7480216959897868472.html"
            imageUrl shouldBe wixFitted("e0ac65_3f2ab75f2ed74ce29a52ddca9cf67d8e~mv2.jpg")
            status shouldBe "SCHEDULED"
            soldOut shouldBe false
            free shouldBe false
        }
    }

    @Test
    fun `types each event from its Eventfrog category`() {
        assertSoftly {
            on("2026-10-10", "Max Olbrich").eventType shouldBe "COMEDY"
            on("2026-10-09", "Winterfeld & Lang").eventType shouldBe "READING"
            on("2026-10-18", "Die Showfenster").eventType shouldBe "SHOW"
            on("2026-09-23", "Lina").eventType shouldBe "EXHIBITION"
            on("2026-10-08", "Das Kneipenquiz").eventType shouldBe "QUIZ"
            on("2026-11-01", "Appetithäppchen").eventType shouldBe "SHOW"
        }
    }

    @Test
    fun `marks children's shows`() {
        events.filter { it.isForChildren }.map { it.title }.shouldContainAll("Der Grüne Georg", "Ute Kahrmann - Rapunzel")
    }

    // Event 16300 (#7888): the same night links yesticket.org on one date and Eventfrog's course category on the next.
    @Test
    fun `keeps a swing night as a party whatever shop sells it, and drops a course without a dance`() {
        val fixture = fixtureText("showfenster/showfenster-overview.html")
        val swing = { html: String ->
            ShowfensterOverviewPageScraper().scrape(Jsoup.parse(html, BASE_URL), BASE_URL).filter { it.title.startsWith("Lette") }
        }
        assertSoftly {
            swing(fixture).map { it.eventType } shouldBe List(3) { "PARTY" }
            swing(fixture).first().startTime shouldBe LocalTime.of(19, 30)
            swing(fixture.replace(EVENTFROG_COURSE, "https://www.yesticket.org/event/de/")).map { it.eventType } shouldBe List(3) { "PARTY" }
            swing(fixture.replace("tanzen für alle", "Fortgeschrittene")).shouldBeEmpty()
        }
    }

    @Test
    fun `drops a private party for the theatre's patrons`() {
        // Event 12300: the payload lists the patrons' party beside the public programme.
        val html =
            """
            <script type="application/json" id="wix-warmup-data">{"appsWarmupData":{"140603ad-af8d-84a5-2c80-a0f60cb47351":{"widget":
            {"events":{"events":[{"id":"a","slug":"gonnerparty","title":"Gönnerparty (geschlossene Gesellschaft)",
            "scheduling":{"config":{"startDate":"2026-11-21T17:30:00.000Z","timeZoneId":"Europe/Berlin"}}},
            {"id":"b","slug":"wunschkonzert","title":"Wunschkonzert mit Rian Es",
            "scheduling":{"config":{"startDate":"2026-11-22T17:30:00.000Z","timeZoneId":"Europe/Berlin"}}}]}}}}}</script>
            """.trimIndent()

        ShowfensterOverviewPageScraper().scrape(Jsoup.parse(html, BASE_URL), BASE_URL).map { it.title } shouldBe
            listOf("Wunschkonzert mit Rian Es")
    }

    @Test
    fun `reads a cancellation note in the title, then cuts it`() {
        val cancelled = on("2026-09-20", "Lina Lärche")
        val ill = on("2026-10-07", "Melanie Haupt")
        assertSoftly {
            cancelled.title shouldBe "Lina Lärche - Witz & Donner"
            cancelled.status shouldBe "CANCELLED"
            cancelled.statusNote shouldBe "fällt aus, nächster Termin am 23.10."
            on("2026-09-27", "Die Showfenster").title shouldBe "Die Showfenster - Varieté - Show"
            ill.title shouldBe "Melanie Haupt"
            ill.status shouldBe "CANCELLED"
        }
    }

    @Test
    fun `keys an event on its Wix id, because the slug follows the title`() {
        // The slug of the cancelled date is `lina-larche-witz-donner-fallt-aus-nachster-termin-am-23-10`.
        on("2026-09-20", "Lina Lärche").sourceId shouldBe "showfenster:a8763309-d11f-4b5f-ab81-1ca15ac53961"
    }

    @Test
    fun `reads a sold-out note and cuts it`() {
        val event = on("2026-10-28", "Ludger K.")
        assertSoftly(event) {
            title shouldBe "Ludger K. - Verstehen Sie DOITSCH?"
            soldOut shouldBe true
            artists.map { artist -> artist.name } shouldBe listOf("Ludger K.")
        }
    }

    @Test
    fun `cuts a sold-out marker with the note after it, and marks the night sold out`() {
        // Event 12315 (#5933): the note points at the next quiz, an event of its own.
        val events =
            scrapeTitles(
                "Das Kneipenquiz AUSVERKAUFT - nächstes Quiz am 14.1.",
                "Das Kneipenquiz ausverkauft – nächstes Quiz am 11.2.",
                "Lina Lärche - Witz & Donner AUSVERKAUFT",
                "Das Kneipenquiz"
            )
        assertSoftly {
            events.map { it.title } shouldBe
                listOf("Das Kneipenquiz", "Das Kneipenquiz", "Lina Lärche - Witz & Donner", "Das Kneipenquiz")
            events.map { it.soldOut } shouldBe listOf(true, true, true, false)
            events[0].eventType shouldBe "QUIZ"
        }
    }

    @Test
    fun `types a party night from its title, after the quiz and show words`() {
        // Events 16293 and 16298 (#6853): neither links an Eventfrog page.
        val events =
            scrapeTitles(
                "Weihnachtsparty im Showfenster",
                "Silvesterparty",
                "Silvesterparty (fällt leider aus)",
                "Gönnerparty (geschlossene Gesellschaft)",
                "Die große Kneipenquiz-Party",
                "Die Krist-Nix-Show mit Party",
                "Partyschiff nach Spandau"
            )
        assertSoftly {
            events.map { it.title } shouldBe
                listOf(
                    "Weihnachtsparty im Showfenster",
                    "Silvesterparty",
                    "Silvesterparty",
                    "Die große Kneipenquiz-Party",
                    "Die Krist-Nix-Show mit Party",
                    "Partyschiff nach Spandau"
                )
            events.map { it.eventType } shouldBe listOf("PARTY", "PARTY", "PARTY", "QUIZ", "SHOW", "OTHER")
            events[2].status shouldBe "CANCELLED"
            events[0].artists.shouldBeEmpty()
        }
    }

    @Test
    fun `keeps a long title whole when its sold-out note follows it`() {
        val head = "Das große Weihnachts-Kneipenquiz mit Glühwein, Wichteln und einer Extrarunde zur Geschichte des Theaters"
        scrapeTitles("$head AUSVERKAUFT - nächstes Quiz am 14.1.").single().title shouldBe head
    }

    private fun scrapeTitles(vararg titles: String): List<ScrapedEvent> =
        scrapeEvents(
            titles.mapIndexed { index, title ->
                """{"id":"e$index","slug":"e$index","title":"$title",""" +
                    """"scheduling":{"config":{"startDate":"2026-12-10T18:00:00.000Z","timeZoneId":"Europe/Berlin"}}}"""
            }
        )

    private fun scrapeDescription(description: String): ScrapedEvent =
        scrapeEvents(
            listOf(
                """{"id":"e","slug":"e","title":"Silvesterparty","description":"$description",""" +
                    """"scheduling":{"config":{"startDate":"2026-12-10T18:00:00.000Z","timeZoneId":"Europe/Berlin"}}}"""
            )
        ).single()

    private fun scrapeEvents(events: List<String>): List<ScrapedEvent> {
        val html =
            """<script type="application/json" id="wix-warmup-data">{"appsWarmupData":{"140603ad-af8d-84a5-2c80-a0f60cb47351":""" +
                """{"widget":{"events":{"events":[${events.joinToString(",")}]}}}}}</script>"""
        return ShowfensterOverviewPageScraper().scrape(Jsoup.parse(html, BASE_URL), BASE_URL)
    }

    @Test
    fun `marks free entry from the description, but not a fairy tale told freely`() {
        val openStage = on("2026-10-15", "Offene Bühne")
        assertSoftly {
            openStage.free shouldBe true
            openStage.ticketUrl shouldBe null
            openStage.eventType shouldBe "CONCERT"
            openStage.artists.shouldBeEmpty()
            // "Frei nach dem Märchen …"
            on("2026-11-04", "Puppentheater Don Oswaldo").free shouldBe false
        }
    }

    // Events 16300 and 16301 (#7860).
    @Test
    fun `reads the price a calendar text names`() {
        val quiz = on("2026-10-08", "Das Kneipenquiz")
        val improv = on("2026-09-17", "Improtheater")
        val krug = on("2026-11-12", "Bridge Markland - Krug")
        assertSoftly {
            quiz.priceBoxOffice shouldBe BigDecimal("5")
            quiz.pricePresale shouldBe null
            quiz.priceNote shouldBe null
            improv.priceBoxOffice shouldBe BigDecimal("18")
            improv.priceNote shouldBe "Eintritt 18 €, ermäßigt 15 €"
            krug.priceBoxOffice shouldBe BigDecimal("15")
            krug.priceNote shouldBe "Sonderpreise: Normal 15 €, ermäßigt 9 € nur für Schüler bis 18 Jahre"
        }
    }

    @Test
    fun `stores the lower of a swing night's two prices, and both lines as the note`() {
        val swing = events.filter { it.title.startsWith("Lette") }.associateBy { it.eventDate }
        val plain = swing.getValue(LocalDate.of(2026, 10, 12))
        val withBand = swing.getValue(LocalDate.of(2026, 11, 9))
        assertSoftly {
            plain.priceBoxOffice shouldBe BigDecimal("5")
            plain.priceNote shouldBe "Ab 18.30 Uhr mit Anleitung (10€); Ab 19.30 Uhr tanzen für alle (5€)"
            withBand.priceBoxOffice shouldBe BigDecimal("10")
            withBand.priceNote shouldBe
                "Ab 18.30 Uhr mit Anleitung (15€ - Kurs & Tanzen & Band); Ab 19.30 Uhr tanzen für alle (10€ - Tanzen & Band)"
        }
    }

    @Test
    fun `stores no price for a text without an amount, a concession alone or a free night`() {
        assertSoftly {
            on("2026-10-17", "Nadia Lafi").priceBoxOffice shouldBe null
            on("2026-10-17", "Nadia Lafi").priceNote shouldBe null
            on("2026-10-15", "Offene Bühne").priceBoxOffice shouldBe null
            scrapeDescription("Schüler 9 €").priceBoxOffice shouldBe null
            scrapeDescription("Eintritt frei, Buffet 12 €").priceBoxOffice shouldBe null
        }
    }

    @Test
    fun `reads a full price on either side of the concession`() {
        val concessionFirst = scrapeDescription("Ermäßigt (bis 18 Jahre) 9 €, normal 15 €")
        val party = scrapeDescription("Silvesterparty mit Buffet. Unkostenbeitrag 69 € für Buffet, Sekt und Kultur")
        assertSoftly {
            concessionFirst.priceBoxOffice shouldBe BigDecimal("15")
            concessionFirst.priceNote shouldBe "Ermäßigt (bis 18 Jahre) 9 €, normal 15 €"
            party.priceBoxOffice shouldBe BigDecimal("69")
            party.priceNote shouldBe null
        }
    }

    @Test
    fun `bills both acts of a duo's title`() {
        on("2026-10-03", "Gerd Normann").artists.map { it.name } shouldBe listOf("Gerd Normann", "Lina Lärche")
    }

    // Events 22619, 22640, 22651 and their like: Eventfrog has a main category `comedy` beside `theater-buehne/comedy-kabarett`.
    @Test
    fun `types a night filed under Eventfrog's comedy category, and keeps the variety show a show`() {
        assertSoftly {
            filed("Hardy Kistner - Graf Dracula", COMEDY).eventType shouldBe "COMEDY"
            filed("Die Gold und Tier Show - mit Johanna Zeul, und Gästen", COMEDY).eventType shouldBe "COMEDY"
            filed("Die Showfenster - Varieté Show", COMEDY).eventType shouldBe "SHOW"
        }
    }

    @Test
    fun `bills the act a title names before the dash, after mit, or alone`() {
        assertSoftly {
            filed("Ludger K. - Sondervermögen", COMEDY).acts() shouldBe listOf("Ludger K.")
            filed("Lina Lärche & Gerd Normann - Herzrasen", COMEDY).acts() shouldBe listOf("Lina Lärche", "Gerd Normann")
            filed("Jan Forster - Geistesblitze & andere Höchstleistungen (Mentalist & Gedankenleser)", COMEDY).acts() shouldBe listOf("Jan Forster")
            filed("Die Gold und Tier Show - mit Johanna Zeul, und Gästen", COMEDY).acts() shouldBe listOf("Johanna Zeul")
            filed("Magic - Mix - mit Max Olbrich und Gästen", STAGE).acts() shouldBe listOf("Max Olbrich")
            filed("Ein Abend mit Gerd Normann", COMEDY).acts() shouldBe listOf("Gerd Normann")
            filed("Wunschkonzert mit Rian Es", "konzerte/pop-rock").acts() shouldBe listOf("Rian Es")
            filed("Die Brauseboys", COMEDY).acts() shouldBe listOf("Die Brauseboys")
            filed("Luca Burgio e Maison Pigalle", "konzerte/jazz-blues").acts() shouldBe listOf("Luca Burgio", "Maison Pigalle")
            filed("Die Lärche und ihre Freundinnen feiern Frauentag", VARIETY).acts().shouldBeEmpty()
            filed("Appetithäppchen (Show mit Imbiss)", VARIETY, "Die Appetithäppchen-Show vereint Showhäppchen").acts().shouldBeEmpty()
        }
    }

    // Events 22615 and 22617.
    @Test
    fun `bills a house format from the names in its text`() {
        val variety =
            filed(
                "Die Showfenster - Varieté Show",
                COMEDY,
                "Die Showfenster - Varietéshow -  mit den Harald Hertels Jam Swingers, sowie Heiko Werning und Frank Sorge von den Brauseboys. " +
                    "Moderation Gerd Normann"
            )
        val anniversary =
            filed(
                "Zwei Jahre Showfenster - Jubiläumsshow & Party",
                VARIETY,
                "Jubiläumsshow mit Lina Lärche & Gerd Normann, Boris Steinberg (Chanson), Mira (Bauchtanz) " +
                    "und Volker Surmann und Thilo Bock von den Brauseboys."
            )
        assertSoftly {
            variety.artists.map { it.name to it.role.name } shouldBe
                listOf(
                    "Harald Hertels Jam Swingers" to "HEADLINER",
                    "Heiko Werning" to "HEADLINER",
                    "Frank Sorge" to "HEADLINER",
                    "Gerd Normann" to "GUEST"
                )
            anniversary.acts() shouldBe listOf("Lina Lärche", "Gerd Normann", "Boris Steinberg", "Mira", "Volker Surmann", "Thilo Bock")
            filed("Die Showfenster - Varieté Show", COMEDY, "Die Showfenster - Varietéshow -  mit Andi Steil, Lina Lärche u.a.").acts() shouldBe
                listOf("Andi Steil", "Lina Lärche")
            filed("Die Showfenster - Varieté Show", COMEDY, "Die Showfenster - Varietéshow - Künstler werden noch bekannt gegeben").acts().shouldBeEmpty()
            filed(
                "Die Krist-Nix-Show mit Geschenktauschbörse",
                VARIETY,
                "Show mit Geschenktauschbörse. Bringt eure Geschenke mit und tauscht sie. Mit Lina Lärche, Gerd Normann & Dirk Pursche vom Musikkabarett"
            ).acts() shouldBe listOf("Lina Lärche", "Gerd Normann", "Dirk Pursche")
        }
    }

    // Event 22610: filed under folk, and the text says swing.
    @Test
    fun `takes a concert's genre from its text before its category`() {
        assertSoftly {
            filed("Kein Ding Swing", "konzerte/folk", "American Swing & Italienische Klassiker").genre shouldBe "Swing"
            filed("Rian Es - Konzert", "konzerte/pop-rock", "Rian Es spielt alles. Von Blues, Soul, Pop, Gospel bis Schlager.").genre shouldBe
                "Blues, Soul, Pop"
            filed("Sleepwalkers Station - Konzert", "konzerte/folk", "Lieder in 5 Sprachen und Dialekten").genre shouldBe "Folk"
            filed("Hardy Kistner - Graf Dracula", COMEDY, "Jazz und Grusel").genre shouldBe null
        }
    }

    private fun ScrapedEvent.acts() = artists.map { it.name }

    private fun filed(
        title: String,
        category: String,
        description: String = ""
    ): ScrapedEvent =
        scrapeEvents(
            listOf(
                """{"id":"e","slug":"e","title":"$title","description":"$description",""" +
                    """"registration":{"external":{"registration":"https://eventfrog.de/de/p/$category/e-1.html"}},""" +
                    """"scheduling":{"config":{"startDate":"2026-12-10T18:00:00.000Z","timeZoneId":"Europe/Berlin"}}}"""
            )
        ).single()

    private companion object {
        const val COMEDY = "comedy/comedy-kabarett"
        const val STAGE = "theater-buehne/buehnenveranstaltung"
        const val VARIETY = "musicals-shows/variete"
        const val EVENTFROG_COURSE = "https://eventfrog.de/de/p/kurse-seminare/musik-tanz/"
        const val BASE_URL = "https://www.showfenster-show.de/%C3%BCbersichtskalender"
        const val NADIA_LAFI_ID = "67909bde-802b-47f7-90c3-68e433d073ab"
    }
}
