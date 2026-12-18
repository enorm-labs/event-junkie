package de.norm.events.scraper.showfenster

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.isForChildren
import de.norm.events.scraper.wixFitted
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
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
        // 56 in the payload: 3 swing course nights are out of scope, and 7 children's shows are marked.
        events shouldHaveSize 53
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
            genre shouldBe "Jazz, Blues"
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
    fun `marks children's shows and drops the swing course`() {
        val titles = events.map { it.title }
        assertSoftly {
            events.filter { it.isForChildren }.map { it.title }.shouldContainAll("Der Grüne Georg", "Ute Kahrmann - Rapunzel")
            titles shouldNotContain "Lette ´t Swing"
            events.none { it.title.startsWith("Lette") } shouldBe true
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

    private fun scrapeTitles(vararg titles: String): List<ScrapedEvent> {
        val events =
            titles.mapIndexed { index, title ->
                """{"id":"e$index","slug":"e$index","title":"$title",""" +
                    """"scheduling":{"config":{"startDate":"2026-12-10T18:00:00.000Z","timeZoneId":"Europe/Berlin"}}}"""
            }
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

    @Test
    fun `bills no act for the house's own formats or a title without a dash`() {
        assertSoftly {
            on("2026-10-04", "Die Gold und Tier Show").artists.shouldBeEmpty()
            on("2026-10-30", "Wunschkonzert").artists.shouldBeEmpty()
            on("2026-10-22", "Die Showfenster").artists.shouldBeEmpty()
            on("2026-10-03", "Gerd Normann").artists.map { it.name } shouldBe listOf("Gerd Normann", "Lina Lärche")
        }
    }

    private companion object {
        const val BASE_URL = "https://www.showfenster-show.de/%C3%BCbersichtskalender"
        const val NADIA_LAFI_ID = "67909bde-802b-47f7-90c3-68e433d073ab"
    }
}
