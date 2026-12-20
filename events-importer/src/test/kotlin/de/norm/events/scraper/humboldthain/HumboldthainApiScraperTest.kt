package de.norm.events.scraper.humboldthain

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventEntity
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [HumboldthainApiScraper], parsing the saved Elfsight widget boot response.
 *
 * The scraper derives its recurrence horizon from "today", so every test runs against a fixed
 * clock pinned to the day the fixture was captured (2026-08-01) to stay deterministic.
 */
class HumboldthainApiScraperTest {
    private val clock: Clock = Clock.fixed(LocalDate.of(2026, 8, 1).atStartOfDay(BERLIN).toInstant(), BERLIN)
    private val scraper = HumboldthainApiScraper(clock)

    private val events: List<ScrapedEvent> by lazy { scraper.scrape(fixtureText("humboldthain/humboldthain-api.json")) }

    private fun eventTitled(title: String): ScrapedEvent = events.first { it.title == title }

    private fun single(entry: String): ScrapedEvent = scraper.scrape("""{"data":{"widgets":{"w1":{"data":{"settings":{"events":[$entry]}}}}}}""").single()

    /** The row the importer stores, where the description is cut in two (#2986). */
    private fun stored(sourceId: String): EventEntity =
        events.single { it.sourceId == sourceId }.toEventEntity(venueId = 1L, venueSlug = "humboldthain-club", eventSourceId = 1L)

    @Test
    fun `scrape returns every calendar entry plus the resident night's occurrences`() {
        // 77 calendar entries: 76 one-off nights, plus the weekly resident night expanded into
        // its 4 remaining Tuesdays (2026-08-04 … 2026-08-25, the rule ending 2026-08-27).
        events shouldHaveSize 80
    }

    @Test
    fun `scrape extracts every field of a fully populated party`() {
        val event = eventTitled("WÜSTuWILD X NICE TRIES BERLIN")

        event.eventDate shouldBe LocalDate.of(2026, 8, 21)
        event.startTime shouldBe LocalTime.of(23, 0)
        event.eventType shouldBe EventType.PARTY.name
        event.sourceId shouldBe "humboldthain:d1d36feb-ce08-48c8-9b93-5623834d630a-2026-08-21"
        event.sourceUrl shouldBe "https://www.humbikult.com/"
        event.imageUrl.shouldNotBeNull() shouldStartWith "https://files.elfsightcdn.com/"
        event.description.shouldNotBeNull() shouldContain "LINEUP: TBA"
        event.description shouldContain "\n\n" // a gap between the paragraphs (events 13944, 13946)
        event.status shouldBe "SCHEDULED"
        event.soldOut shouldBe false
    }

    @Test
    fun `scrape reads the DJ lineup from the description's Resident Advisor artist links`() {
        val event = eventTitled("ELYSION - Vinyl only")

        event.artists.map { it.name } shouldContainExactly
            listOf(
                "Florelle",
                "get no",
                "Nein oh Nein",
                "HiHat",
                "1luu",
                "YOVA",
                "Nanno",
                "daschka",
                "Makinarium",
                "DJ Henk",
                "Krash Cora",
                "LŸBRA",
                "TINOU",
                "Moritz Biebl"
            )
        event.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.DJ)
    }

    @Test
    fun `scrape derives no artists from a night whose lineup is only prose`() {
        // "LINEUP: TBA" and the free-text rosters other nights use are not marked up as links.
        eventTitled("WÜSTuWILD X NICE TRIES BERLIN").artists shouldHaveSize 0
        eventTitled("HUMBI SOMMERFEST").artists shouldHaveSize 0
    }

    @Test
    fun `scrape types a KONZERT-prefixed title as a concert and bills its act`() {
        val event = eventTitled("Heiße Assis")

        event.eventType shouldBe EventType.CONCERT.name
        event.eventDate shouldBe LocalDate.of(2026, 3, 20)
        event.artists.map { it.name } shouldContainExactly listOf("Heiße Assis")
        event.artists.single().role shouldBe ArtistRole.HEADLINER
    }

    @Test
    fun `scrape reads the English CONCERT marker too, as event 14743`() {
        val event = single("""{"id":"c","name":"CONCERT: Mutamapago & Ledlights","start":{"date":"2026-11-18","time":"19:30"}}""")

        event.eventType shouldBe EventType.CONCERT.name
        event.title shouldBe "Mutamapago & Ledlights"
        event.artists.map { it.name } shouldContainExactly listOf("Mutamapago", "Ledlights")
    }

    @Test
    fun `scrape types a night the prose calls a Gameshow as a quiz, as event 14744`() {
        val event =
            single(
                """{"id":"g","name":"LAGUNA FORTUNA","start":{"date":"2026-11-27","time":"18:00"},
                   "description":"<p>Denn: Nur Laguna Fortuna als wahre Gameshow der Herrin kann Dir helfen.</p>"}"""
            )

        event.eventType shouldBe EventType.QUIZ.name
        event.artists shouldHaveSize 0
    }

    @Test
    fun `scrape keeps a night with no marker and no game show a party`() {
        single("""{"id":"p","name":"Groove District","start":{"date":"2026-11-28","time":"23:00"},"description":"<p>House all night.</p>"}""")
            .eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `scrape expands the weekly resident night into one event per remaining occurrence`() {
        val residency = events.filter { it.title == "OPEN DECKS & TISCHTENNIS" }

        residency.map { it.eventDate } shouldContainExactly
            listOf(
                LocalDate.of(2026, 8, 4),
                LocalDate.of(2026, 8, 11),
                LocalDate.of(2026, 8, 18),
                LocalDate.of(2026, 8, 25)
            )
        // Each occurrence is its own upsert key: the widget id plus the date it falls on.
        residency.map { it.sourceId } shouldContainExactly
            residency.map { "humboldthain:c4f8439d-da21-4984-8d24-2c93a1ef71f6-${it.eventDate}" }
        residency.map { it.startTime }.toSet() shouldBe setOf(LocalTime.of(18, 0))
    }

    @Test
    fun `scrape takes the ticket link from the widget's own action button`() {
        val event = eventTitled("Anechoic Frühlingsauftakt invites Licious")

        event.ticketUrl shouldBe "https://ra.co/events/2213418"
    }

    @Test
    fun `scrape falls back to a ticket-shop link the venue wrote into the description`() {
        // The widget action is empty; the only shop link is an <a> inside the prose.
        eventTitled("Candyrecords - Bunny Bites Release Party").ticketUrl shouldBe "https://de.ra.co/events/2493487"
        eventTitled("Heiße Assis").ticketUrl.shouldNotBeNull() shouldContain "eventim-light.com"
    }

    @Test
    fun `scrape ignores a Resident Advisor artist profile when looking for a ticket link`() {
        eventTitled("ELYSION - Vinyl only").ticketUrl.shouldBeNull()
    }

    @Test
    fun `scrape publishes no prices, genre or sold-out state as the venue states none`() {
        val event = eventTitled("BSM - Farbwechsel")

        // "--- 13€ Tickets available at the box office ---" is prose, not a structured field.
        event.pricePresale.shouldBeNull()
        event.priceBoxOffice.shouldBeNull()
        event.priceNote.shouldBeNull()
        event.genre.shouldBeNull()
        event.soldOut shouldBe false
    }

    @Test
    fun `scrape returns nothing for a payload with no widgets`() {
        scraper.scrape("""{"status":1,"data":{"widgets":{}}}""") shouldHaveSize 0
    }

    @Test
    fun `scrape returns nothing for an unparseable payload`() {
        scraper.scrape("not json at all") shouldHaveSize 0
    }

    @Test
    fun `scrape skips entries missing an id, a name or a date`() {
        val json =
            """
            {"data":{"widgets":{"w1":{"data":{"settings":{"events":[
              {"name":"No id","start":{"date":"2026-09-01"}},
              {"id":"a","start":{"date":"2026-09-01"}},
              {"id":"b","name":"No date"},
              {"id":"c","name":"Keeper","start":{"date":"2026-09-01","time":"22:00"}}
            ]}}}}}}
            """.trimIndent()

        val parsed = scraper.scrape(json)

        parsed shouldHaveSize 1
        parsed.single().title shouldBe "Keeper"
        parsed.single().sourceId shouldBe "humboldthain:c-2026-09-01"
    }

    @Test
    fun `scrape keeps only the start date of a recurrence rule it cannot expand`() {
        // Guessing at a yearly rule no venue publishes would invent dates, so it contributes its start date alone.
        val json =
            """
            {"data":{"widgets":{"w1":{"data":{"settings":{"events":[
              {"id":"m","name":"Yearly","start":{"date":"2026-09-02","time":"20:30"},
               "repeatPeriod":"custom","repeatFrequency":"yearly","repeatInterval":1,
               "repeatWeeklyOnDays":["we"],"repeatEnds":"never"}
            ]}}}}}}
            """.trimIndent()

        val parsed = scraper.scrape(json)

        parsed shouldHaveSize 1
        parsed.single().eventDate shouldBe LocalDate.of(2026, 9, 2)
    }

    @Test
    fun `scrape bounds an open-ended weekly rule by the rolling horizon`() {
        val json =
            """
            {"data":{"widgets":{"w1":{"data":{"settings":{"events":[
              {"id":"r","name":"Forever","start":{"date":"2026-07-06","time":"20:00"},
               "repeatPeriod":"custom","repeatFrequency":"weekly","repeatInterval":1,
               "repeatWeeklyOnDays":["mo"],"repeatEnds":"never"}
            ]}}}}}}
            """.trimIndent()

        val parsed = scraper.scrape(json)

        // Mondays from today (2026-08-01) to today + 26 weeks (2027-01-30) — the past ones dropped.
        parsed.first().eventDate shouldBe LocalDate.of(2026, 8, 3)
        parsed.last().eventDate shouldBe LocalDate.of(2027, 1, 25)
        parsed shouldHaveSize 26
    }

    @Test
    fun `scrape honours a fortnightly interval, an occurrence cap and skipped dates`() {
        val json =
            """
            {"data":{"widgets":{"w1":{"data":{"settings":{"events":[
              {"id":"f","name":"Fortnightly","start":{"date":"2026-08-04","time":"20:00"},
               "repeatPeriod":"custom","repeatFrequency":"weekly","repeatInterval":2,
               "repeatWeeklyOnDays":["tu"],"repeatEnds":"afterOccurrences","repeatEndsOccurrences":4,
               "exceptions":[{"date":"2026-09-01"}]}
            ]}}}}}}
            """.trimIndent()

        val parsed = scraper.scrape(json)

        // Every second Tuesday, capped at 4 occurrences from the series start, minus the exception.
        parsed.map { it.eventDate } shouldContainExactly
            listOf(
                LocalDate.of(2026, 8, 4),
                LocalDate.of(2026, 8, 18),
                LocalDate.of(2026, 9, 15)
            )
    }

    // "EN" opens the English half, and the line-up after it belongs to both (#330).
    @Test
    fun `cuts a description at its EN line and gives the line-up to both halves`() {
        val night = stored("humboldthain:a1e3cc34-5a94-416a-910d-802c0a4dd5ac-2026-04-24")

        val german = night.description.shouldNotBeNull()
        val english = night.descriptionAlt.shouldNotBeNull()
        german shouldStartWith "19:00 Uhr - Open Air"
        english shouldStartWith "We’ve taken the Humbi concept to its logical conclusion."
        german shouldEndWith "Moritz Biebl"
        english shouldEndWith "Moritz Biebl"
        german shouldNotContain "\nEN\n"
        german shouldNotContain "Open-air after-hours"
    }

    @Test
    fun `cuts a description at its version-above separator and drops both pointers`() {
        val night = stored("humboldthain:7bfd1477-34f3-49b9-894d-6c262303b0fa-2026-02-20")

        val english = night.description.shouldNotBeNull()
        val german = night.descriptionAlt.shouldNotBeNull()
        english shouldStartWith "The hardest days of this winter are gone"
        german shouldStartWith "Die härtesten Tage dieses Winters liegen hinter uns"
        english shouldNotContain "version"
        german shouldNotContain "version"
    }

    @Test
    fun `scrape bills the blocks headed LIVE ACTS and DJS in mathematical letters, as event 15415`() {
        val night =
            single(
                """{"id":"w","name":"WARM UP","start":{"date":"2026-12-11","time":"23:00"},
                   "description":"<div>Ein Line-up aus Liveacts und DJs.</div><br><div>𝓛𝓘𝓥𝓔 𝓐𝓒𝓣𝓢<br>FARCE <br>JUNO030 <br>SECRET ACT 👀</div><br><div>𝓓𝓙𝓢<br>SHAMZY <br>DJ LUISER B2B S00DY</div><br><div>Einlass: Ab 20 Uhr</div>"}"""
            )

        night.artists.map { it.name to it.role } shouldContainExactly
            listOf("FARCE" to ArtistRole.LIVE, "JUNO030" to ArtistRole.LIVE, "SHAMZY" to ArtistRole.DJ, "DJ LUISER B2B S00DY" to ArtistRole.DJ)
        night.eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `scrape reads the doors the prose states before the calendar's start, as event 15415`() {
        fun night(time: String) =
            single("""{"id":"w","name":"WARM UP","start":{"date":"2026-12-11","time":"$time"},"description":"<div>Einlass: Ab 20 Uhr</div>"}""")

        night("23:00").doorsTime shouldBe LocalTime.of(20, 0)
        night("23:00").startTime shouldBe LocalTime.of(23, 0)
        night("18:00").doorsTime.shouldBeNull()
    }

    @Test
    fun `scrape bills a linked act LIVE when only a live mark stands behind its link`() {
        val live = events.flatMap { it.artists }.filter { it.role == ArtistRole.LIVE }.map { it.name }

        live shouldContainAll listOf("RENT (DE)", "Yowlandi", "DJ SKAIN")
        // `Biemsix presents The Electrician (live)`: the mark belongs to the other name.
        live shouldNotContain "Biemsix"
    }

    @Test
    fun `scrape types a workshop other, so it takes no house genre, as event 15414`() {
        single("""{"id":"v","name":"VINYL WORKSHOP","start":{"date":"2026-12-01","time":"20:00"},"description":"<p>Open Decks hinterher.</p>"}""")
            .eventType shouldBe EventType.OTHER.name
    }

    @Test
    fun `scrape takes the styles a party's text lists, so it takes no house genre`() {
        // Events 20179 and 20176, then a lone style, a list with a word that is no style, and prose about a floor.
        humboldthainGenre("Tickets: 10€\n\nTrance, House, Bounce and Pop") shouldBe "Trance, House, Bounce, Pop"
        humboldthainGenre("Ob Techno, Drum and Bass, Disco oder Mamas Schlagersammlung – jeder Stil ist willkommen") shouldBe "Techno, Drum & Bass, Disco"
        humboldthainGenre("House all night long.\nA night of techno.").shouldBeNull()
        humboldthainGenre("Bingo, Karaoke und Kneipenquiz").shouldBeNull()
        humboldthainGenre("✦ Floor 02 - House to Bounce | 125–160 BPM").shouldBeNull()
        humboldthainGenre(null).shouldBeNull()
    }

    @Test
    fun `scrape reads no genre on a night that is no party`() {
        single(
            """{"id":"c","name":"CONCERT: Mutamapago","start":{"date":"2026-11-18","time":"19:30"},"description":"<p>Hiphop, Jazz, Folk, Funk</p>"}"""
        ).genre.shouldBeNull()
    }

    @Test
    fun `scrape ends a night on the range its text prints, as events 20182 and 20179`() {
        fun night(
            time: String,
            range: String
        ) = single("""{"id":"e","name":"Silvester","start":{"date":"2026-12-31","time":"$time"},"description":"<p>Hard Facts</p><p>$range</p>"}""")

        night("22:00", "22-10 Uhr").endDate shouldBe LocalDate.of(2027, 1, 1)
        night("22:00", "22-10 Uhr").endTime shouldBe LocalTime.of(10, 0)
        night("23:00", "Time: 23:00-06:00").endTime shouldBe LocalTime.of(6, 0)
        night("14:00", "14-22 Uhr").endDate shouldBe LocalDate.of(2026, 12, 31)
        // Another range than the night's own, and a range with words behind it.
        night("23:00", "18-22 Uhr").endTime.shouldBeNull()
        night("18:00", "18-22 Uhr Biergarten mit Musik und Pizza").endTime.shouldBeNull()
    }
}
