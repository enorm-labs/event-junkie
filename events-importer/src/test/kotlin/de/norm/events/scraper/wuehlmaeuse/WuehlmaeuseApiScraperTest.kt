package de.norm.events.scraper.wuehlmaeuse

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.forChildrenPhrase
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class WuehlmaeuseApiScraperTest {
    private val scraper = WuehlmaeuseApiScraper()

    private fun ticket(
        act: String,
        programme: String
    ) = WuehlmaeuseTicket(
        act = act,
        programme = programme,
        date = LocalDate.of(2026, 12, 22),
        start = LocalTime.of(14, 0),
        doors = null,
        price = BigDecimal("18.00"),
        eventUrl = "https://wuehlmaeuse.de/veranstaltung/${act.lowercase().replace(' ', '-')}",
        ticketUrl = "https://wuehlmaeuse.de/shop/",
        imageUrl = null,
        cancelled = false
    )

    private val pageOne by lazy { scraper.scrapePage(fixtureText("wuehlmaeuse/wuehlmaeuse-shop-page1.json")) }
    private val picked by lazy { scraper.toEvents(scraper.scrapePage(fixtureText("wuehlmaeuse/wuehlmaeuse-shop-last.json")).tickets) }

    @Test
    fun `reads a full page of tickets and says another may follow`() {
        pageOne.tickets shouldHaveSize 100
        pageOne.full shouldBe true
        scraper.scrapePage(fixtureText("wuehlmaeuse/wuehlmaeuse-shop-last.json")).full shouldBe false
    }

    @Test
    fun `folds the price categories of one performance into one event at the lowest price`() {
        val events = scraper.toEvents(pageOne.tickets)
        val show = events.first { it.title == "Florian Schroeder" && it.eventDate == LocalDate.of(2027, 10, 3) }

        events.size shouldBe events.map { it.sourceId }.distinct().size
        show.subtitle shouldBe "Endlich glücklich"
        show.eventType shouldBe "COMEDY"
        show.startTime shouldBe LocalTime.of(20, 0)
        show.doorsTime shouldBe LocalTime.of(19, 0)
        show.sourceUrl shouldBe "https://wuehlmaeuse.de/veranstaltung/florian-schroeder-endlich"
        show.sourceId shouldBe "wuehlmaeuse:florian-schroeder-endlich-2027-10-03-2000"
        show.pricePresale.shouldNotBeNull() shouldBe
            pageOne.tickets
                .filter { it.eventUrl == show.sourceUrl && it.date == show.eventDate }
                .mapNotNull { it.price }
                .min()
        show.imageUrl.shouldNotBeNull()
        show.artists.map { it.name } shouldContainExactly listOf("Florian Schroeder")
    }

    @Test
    fun `reads the price in euros from the minor units`() {
        pageOne.tickets.first().price shouldBe BigDecimal("40.30")
    }

    @Test
    fun `marks a cancelled show and strips the marker from its title and programme`() {
        val cancelled = picked.first { it.title == "Voices of Cinema" }

        cancelled.status shouldBe "CANCELLED"
        cancelled.subtitle.shouldNotBeNull() shouldNotContain "ABGESAGT"
        picked.first { it.title == "Florian Schroeder" }.status shouldBe "SCHEDULED"
    }

    @Test
    fun `strips the punctuation after a cancel marker, not a name's own (#7738)`() {
        fun parsed(
            act: String,
            programme: String
        ) = scraper
            .toEvents(
                scraper
                    .scrapePage(
                        """[{"name": "$act &#8211; Reihe 1-10<br />$programme<br />Berlin Die Wühlmäuse<br />Dienstag, 09.03.2027 um 20:00 Uhr<br />",""" +
                            """"permalink": "https://wuehlmaeuse.de/veranstaltung/show/ticket/1", "prices": {"price": "2500"}}]"""
                    ).tickets
            ).single()

        assertSoftly {
            parsed("Lilo Wanders", "Ein Abend mit Lilo Wanders &#8211; Abgesagt!").let {
                it.subtitle shouldBe "Ein Abend mit Lilo Wanders"
                it.status shouldBe "CANCELLED"
            }
            parsed("Lilo Wanders &#8211; KANN LEIDER NICHT STATTFINDEN!", "Ein Abend mit Lilo Wanders").let {
                it.title shouldBe "Lilo Wanders"
                it.status shouldBe "CANCELLED"
            }
            parsed("Lilo Wanders", "Der Wille war da &#8211; nur ich nicht! &#8211; abgesagt.").let {
                it.subtitle shouldBe "Der Wille war da – nur ich nicht!"
                it.status shouldBe "CANCELLED"
            }
        }
    }

    @Test
    fun `bills a series' host and no act for a singalong`() {
        picked.first { it.title.startsWith("Lach-Stoff") }.artists.map { it.name } shouldContainExactly listOf("Tan Caglar")
        picked.first { it.title == "Rudelsingen 2027" }.artists.shouldBeEmpty()
    }

    @Test
    fun `bills the act line the shop files a show under, and no production`() {
        // Events 6263-6265 and the other act lines the person-shaped rule left unbilled on 2026-11-01.
        fun billed(act: String) =
            scraper
                .toEvents(listOf(ticket(act, "Neues Programm")))
                .single()
                .artists
                .map { it.name }

        assertSoftly {
            billed("Tiere streicheln Menschen") shouldContainExactly listOf("Tiere streicheln Menschen")
            billed("Alfons") shouldContainExactly listOf("Alfons")
            billed("Dennis aus Hürth") shouldContainExactly listOf("Dennis aus Hürth")
            billed("Stephan Graf von Bothmer") shouldContainExactly listOf("Stephan Graf von Bothmer")
            billed("Heißmann & Rassau") shouldContainExactly listOf("Heißmann & Rassau")
            billed("Manuel Rubey & Simon Schwarz") shouldContainExactly listOf("Manuel Rubey", "Simon Schwarz")
            // A couple who share the surname (event 6469, #4375).
            billed("Sabine & Dirk Steffens") shouldContainExactly listOf("Sabine Steffens", "Dirk Steffens")
            billed("Ingmar Stadelmann trifft Ricarda Lang") shouldContainExactly listOf("Ingmar Stadelmann", "Ricarda Lang")
            billed("Marc Weide präsentiert: Talents of Magic") shouldContainExactly listOf("Marc Weide")
            billed("Frank-Markus Barwasser als Erwin Pelzig") shouldContainExactly listOf("Frank-Markus Barwasser")
            billed("LaLeLu – a cappella comedy") shouldContainExactly listOf("LaLeLu")
            billed("Rosemie…Clownin…Komikerin…oder Verzauberin…?") shouldContainExactly listOf("Rosemie")
            billed("Die Pubertätsdocs (Dr. Jan-Uwe Rogge & Matthias Jung)") shouldContainExactly listOf("Jan-Uwe Rogge", "Matthias Jung")
            listOf("Caveman", "Nightwash", "Candlelight – Die Musik von Abba", "Schlachtplatte", "ALLE KASSEN, AUCH PRIVAT", "10 Jahre Mad Monkey Room")
                .forEach { withClue(it) { billed(it).shouldBeEmpty() } }
        }
    }

    @Test
    fun `bills no act for a podcast's live show (#5452)`() {
        scraper
            .toEvents(listOf(ticket("Stimmen im Kopf", "Abgründe der Psyche")))
            .single()
            .artists
            .shouldBeEmpty()
    }

    @Test
    fun `bills no act for a play its programme line names a staging format (#6208)`() {
        val product =
            """[{"name": "Eine Weihnachtsgeschichte nach Charles Dickens &#8211; Reihe 1-10<br />Ein interaktives Theaterstück für die ganze Familie<br />""" +
                """Berlin Die Wühlmäuse<br />Freitag, 25.12.2026 um 11:00 Uhr<br />",""" +
                """"permalink": "https://wuehlmaeuse.de/veranstaltung/weihnachtsgeschichte/ticket/1", "prices": {"price": "1800"}}]"""
        val play = scraper.toEvents(scraper.scrapePage(product).tickets).single()

        play.title shouldBe "Eine Weihnachtsgeschichte nach Charles Dickens"
        play.artists.shouldBeEmpty()
    }

    @Test
    fun `reads a staging format only as a whole word in the programme line`() {
        fun billed(programme: String) =
            scraper
                .toEvents(listOf(ticket("Florian Schroeder", programme)))
                .single()
                .artists
                .map { it.name }

        assertSoftly {
            listOf("Das Musical", "Ein Märchen für Erwachsene", "Theater zum Mitmachen", "Ein Theaterstück")
                .forEach { withClue(it) { billed(it).shouldBeEmpty() } }
            listOf("Solo-Theater-Comedy mit Nebenwirkungen", "Die größten Musicalhits", "Märchenhaft", "Endlich glücklich")
                .forEach { withClue(it) { billed(it) shouldContainExactly listOf("Florian Schroeder") } }
        }
    }

    @Test
    fun `degrades a body that is not JSON to an empty last page`() {
        val broken = scraper.scrapePage("not json")

        broken.tickets.shouldBeEmpty()
        broken.full shouldBe false
    }

    @Test
    fun `marks a family show for small children and types it a show (#3874)`() {
        scraper
            .toEvents(
                listOf(
                    ticket("Linus Faber", "Die große Familien-Zaubershow für Kinder ab 4 Jahre"),
                    ticket("Florian Schroeder", "Endlich glücklich")
                )
            ).map { Triple(it.title, it.forChildrenPhrase, it.eventType) } shouldContainExactly
            listOf(
                Triple("Linus Faber", "Familien-Zaubershow", EventType.SHOW.name),
                Triple("Florian Schroeder", null, EventType.COMEDY.name)
            )
    }

    @Test
    fun `types an interview night a talk and bills both guests (event 18983)`() {
        val talk = scraper.toEvents(listOf(ticket("Ingmar Stadelmann trifft Roger G.", "Ich hab‘ da mal ’ne Frage"))).single()
        talk.eventType shouldBe EventType.READING.name
        talk.artists.map { it.name } shouldContainExactly listOf("Ingmar Stadelmann", "Roger G.")
    }

    @Test
    fun `keeps the show's name as the subtitle and the move note as the status note (#7697)`() {
        fun split(programme: String) = scraper.toEvents(listOf(ticket("Ingo Appelt", programme))).single().let { it.subtitle to it.statusNote }

        assertSoftly {
            split("MÄNNER NERVEN STARK – Dezember 2026 – VERLEGT auf 2027 (diverse Termine)") shouldBe
                ("MÄNNER NERVEN STARK" to "Dezember 2026 – VERLEGT auf 2027 (diverse Termine)")
            split("Solo-Theater-Comedy mit Nebenwirkungen – VERLEGT auf den 30.10.2027") shouldBe
                ("Solo-Theater-Comedy mit Nebenwirkungen" to "VERLEGT auf den 30.10.2027")
            split("Das Berliner Rudelsingen – 2027 – VERLEGT auf 06.10.2027") shouldBe
                ("Das Berliner Rudelsingen" to "2027 – VERLEGT auf 06.10.2027")
            split("wahlweise – VERLEGT!") shouldBe ("wahlweise" to "VERLEGT!")
            split("Der Wille war da – nur ich nicht! – VERLEGT!") shouldBe ("Der Wille war da – nur ich nicht!" to "VERLEGT!")
            split("Neues Programm - verschoben auf den 04.11.2027") shouldBe ("Neues Programm" to "verschoben auf den 04.11.2027")
            split("Endlich glücklich – Vorstellung fällt leider aus") shouldBe ("Endlich glücklich" to "Vorstellung fällt leider aus")
            withClue("the name is never the note") {
                split("Fällt aus dem Rahmen – Neues Programm") shouldBe ("Fällt aus dem Rahmen – Neues Programm" to null)
                split("2027 – VERLEGT!") shouldBe ("2027" to "VERLEGT!")
            }
            withClue("a word inside another is no move") { split("Die Verlegten – Live 2027") shouldBe ("Die Verlegten – Live 2027" to null) }
        }
    }

    @Test
    fun `still stores the status the move note gives (#7697)`() {
        fun stored(
            programme: String,
            cancelled: Boolean,
            date: LocalDate,
            description: String? = null
        ) = scraper
            .toEvents(listOf(ticket("Ingo Appelt", programme).copy(date = date, cancelled = cancelled)))
            .single()
            .copy(description = description)
            .toEventEntity(venueId = 1, venueSlug = "die-wuhlmause", eventSourceId = 1)

        assertSoftly {
            stored("Solo-Theater-Comedy mit Nebenwirkungen – VERLEGT auf den 30.10.2027", true, LocalDate.of(2026, 12, 19)).let {
                it.status shouldBe EventStatus.POSTPONED.name
                it.relocatedOn shouldBe LocalDate.of(2027, 10, 30)
                it.subtitle shouldBe "Solo-Theater-Comedy mit Nebenwirkungen"
            }
            stored(
                "MÄNNER NERVEN STARK – Dezember 2026 – VERLEGT auf 2027 (diverse Termine)",
                true,
                LocalDate.of(2026, 12, 30),
                "Der 30.12.2026 um 20:00 Uhr verschiebt sich auf den 15.02.2027 um 20:00 Uhr."
            ).let {
                it.status shouldBe EventStatus.POSTPONED.name
                it.subtitle shouldBe "MÄNNER NERVEN STARK"
            }
            withClue("a bare VERLEGT! names no date, so the show stays cancelled") {
                stored("wahlweise – VERLEGT!", true, LocalDate.of(2027, 6, 15)).let {
                    it.status shouldBe EventStatus.CANCELLED.name
                    it.subtitle shouldBe "wahlweise"
                }
            }
            stored("Das Berliner Rudelsingen – 2027 – VERLEGT auf 06.10.2027", true, LocalDate.of(2027, 8, 15)).let {
                it.status shouldBe EventStatus.POSTPONED.name
                it.relocatedOn shouldBe LocalDate.of(2027, 10, 6)
                it.subtitle shouldBe "Das Berliner Rudelsingen"
            }
            withClue("a line without a note is stored whole") {
                stored("Endlich glücklich", false, LocalDate.of(2027, 3, 1)).let {
                    it.status shouldBe EventStatus.SCHEDULED.name
                    it.subtitle shouldBe "Endlich glücklich"
                }
            }
        }
    }

    @Test
    fun `stores the show's name under every status (#7697)`() {
        val event = scraper.toEvents(listOf(ticket("William Wahl", "wahlweise – VERLEGT!"))).single()
        EventStatus.entries.forEach { status ->
            withClue(status) {
                event
                    .copy(status = status.name, statusStated = true)
                    .toEventEntity(venueId = 1, venueSlug = "die-wuhlmause", eventSourceId = 1)
                    .subtitle shouldBe "wahlweise"
            }
        }
    }
}
