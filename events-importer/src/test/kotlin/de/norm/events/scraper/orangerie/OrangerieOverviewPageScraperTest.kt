package de.norm.events.scraper.orangerie

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.splitBackToBack
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class OrangerieOverviewPageScraperTest {
    private val scraper = OrangerieOverviewPageScraper()
    private val baseUrl = "https://www.orangerie-nk.de/?lang=de"
    private val events = scraper.scrape(fixtureDocument("orangerie/orangerie-home.html", baseUrl), baseUrl)

    @Test
    fun `reads every night in the programme list`() {
        events shouldHaveSize 16
        events.first().eventDate shouldBe LocalDate.of(2026, 10, 8)
        events.last().eventDate shouldBe LocalDate.of(2027, 1, 29)
        events.map { it.sourceId }.toSet() shouldHaveSize 16
    }

    @Test
    fun `reads a free DJ night with its card's cover, tags and ticket link`() {
        val night = events.first { it.title == "Sound Canteen w/ Tobi Fries" }

        night.eventType shouldBe EventType.PARTY.name
        night.eventDate shouldBe LocalDate.of(2026, 10, 9)
        night.startTime shouldBe LocalTime.of(20, 0)
        night.sourceId shouldBe "orangerie_neukoelln:2026-10-09-sound-canteen-w-tobi-fries"
        night.free shouldBe true
        night.priceBoxOffice.shouldBeNull()
        night.genre shouldBe "House / Balearic / Leftfield"
        night.imageUrl shouldBe "https://www.orangerie-nk.de/images/events/sound-canteen-w-tobi-fries.jpg"
        night.ticketUrl shouldBe "https://rausgegangen.de/events/sound-canteen-w-tobi-fries-0/"
        night.description!! shouldStartWith "From 20:00–21:30, dinner is accompanied"
        night.artists shouldContainExactly listOf(ScrapedArtist(name = "Tobi Fries", role = ArtistRole.DJ))
    }

    @Test
    fun `types a Parkside Sessions night as a concert, tagged or not`() {
        val tagged = events.first { it.title == "Parkside Sessions w/ Jacaré" }
        val untagged = events.first { it.title == "Parkside Sessions w/ Caos Sensible" }

        tagged.eventType shouldBe EventType.CONCERT.name
        tagged.genre shouldBe "Samba"
        tagged.priceBoxOffice shouldBe BigDecimal("10")
        tagged.free shouldBe false
        tagged.artists shouldContainExactly listOf(ScrapedArtist(name = "Jacaré", role = ArtistRole.HEADLINER))
        untagged.eventType shouldBe EventType.CONCERT.name
        untagged.free shouldBe false
    }

    @Test
    fun `a b2b bill splits at the import boundary, and an act whose name has 'and' stays whole`() {
        events
            .first { it.title.endsWith("Bomchello b2b Terje") }
            .artists
            .flatMap { splitBackToBack(it) }
            .map { it.name } shouldContainExactly
            listOf("Bomchello", "Terje")
        events.first { it.title.endsWith("juan and only") }.artists.map { it.name } shouldContainExactly listOf("juan and only")
    }

    @Test
    fun `bills each act of a comma list after w-slash with the night's role`() {
        val nights =
            scrapeCards(
                "ÍNTIMO w/ Nadia Wise, Sarah Ninon, Jelle from the Block" to "",
                "Hang Jack w/ CRIES, Kallaloo, Vio PRG" to "",
                "Parkside Sessions w/ Aruto, Os Camarões" to "",
                "Sound Canteen w/ Bomchello b2b Terje, mnm," to ""
            )

        nights[0].artists shouldContainExactly
            listOf("Nadia Wise", "Sarah Ninon", "Jelle from the Block").map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
        nights[1].artists shouldContainExactly listOf("CRIES", "Kallaloo", "Vio PRG").map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
        nights[2].artists shouldContainExactly listOf("Aruto", "Os Camarões").map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
        nights[3].artists.flatMap { splitBackToBack(it) }.map { it.name } shouldContainExactly listOf("Bomchello", "Terje", "mnm")
    }

    @Test
    fun `splits the last two acts of a comma list at their conjunction`() {
        val nights = scrapeCards("ÍNTIMO w/ Sarah Ninon, The Brahma & Jelle from the Block" to "")

        nights.single().artists shouldContainExactly
            listOf("Sarah Ninon", "The Brahma", "Jelle from the Block").map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
    }

    @Test
    fun `splits a cross-billed pair after w-slash and leaves a single act whole`() {
        val nights =
            scrapeCards(
                "Jazzmatazz w/ Aloo from Rome x Skyline Sun" to "",
                "Naked Grapes w/ zodya" to "",
                "Hang Jack w/ CRIES x Kallaloo, Vio PRG" to ""
            )

        nights[0].artists.map { it.name } shouldContainExactly listOf("Aloo from Rome", "Skyline Sun")
        nights[1].artists.map { it.name } shouldContainExactly listOf("zodya")
        nights[2].artists.map { it.name } shouldContainExactly listOf("CRIES", "Kallaloo", "Vio PRG")
    }

    @Test
    fun `drops an and-Friends tail from the last act, and a night without w-slash still bills nobody`() {
        val nights =
            scrapeCards(
                "Behind the Groove w/ Bijon, Saulo & Friends" to "",
                "Behind the Groove w/ Saulo and friends" to "",
                "Nice Tries & Friends Vol. 7" to ""
            )

        nights[0].artists shouldContainExactly listOf("Bijon", "Saulo").map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
        nights[1].artists.map { it.name } shouldContainExactly listOf("Saulo")
        nights[2].artists.shouldBeEmpty()
    }

    @Test
    fun `names nobody for a crew or series night`() {
        events.first { it.title.startsWith("Gardens of Disco") }.artists.shouldBeEmpty()
        events.first { it.title.startsWith("Nice Tries") }.artists.shouldBeEmpty()
    }

    @Test
    fun `types a food pop-up OTHER and keeps its tag out of the genre`() {
        val nights =
            scrapeCards(
                "Boca a Boca Empanada" to """<span class="event-tag tag-food">South-American empanadas with a twist</span>""",
                "Boca a Boca" to """<span class="event-tag tag-food"><span lang="de">Food Pop-up</span><span lang="en">Food pop-up</span></span>""",
                "Empanadas w/ Tobi Fries" to """<span class="event-tag tag-food">Empanadas</span><span class="event-tag tag-music">House</span>"""
            )

        nights.map { it.eventType } shouldContainExactly listOf(EventType.OTHER.name, EventType.OTHER.name, EventType.PARTY.name)
        nights.map { it.genre } shouldContainExactly listOf(null, null, "House")
    }

    @Test
    fun `reads one language of a bilingual tag`() {
        val night =
            scrapeCards("Slow Night" to """<span class="event-tag tag-music"><span lang="de">Langsame Lieder</span><span lang="en">Slow Jams</span></span>""")

        night.single().genre shouldBe "Slow Jams"
    }

    @Test
    fun `returns nothing for a page without the programme list`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    /** A programme of 2026-10-11 nights, one card each, built from the live page's markup. */
    private fun scrapeCards(vararg nights: Pair<String, String>): List<ScrapedEvent> {
        val items =
            nights.mapIndexed { i, (name, _) ->
                """{"@type":"Event","name":"$name","startDate":"2026-10-1${i}T17:00:00+02:00"}"""
            }
        val cards =
            nights.joinToString("") { (name, tags) ->
                """<div class="card"><h3 class="card-title">$name</h3><span class="og-genres">$tags</span></div>"""
            }
        val html =
            """<html><head><script type="application/ld+json">{"@type":"ItemList","itemListElement":[${items.joinToString(",")}]}</script></head>""" +
                """<body>$cards</body></html>"""
        return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)
    }

    @Test
    fun `types a night tagged as an exhibition and keeps the tag out of the genre`() {
        val tags = """<span class="event-tag">Exhibition Presentation</span>"""
        val (bare, styled) = scrapeCards("Day 2" to tags, "Day 3" to """$tags<span class="event-tag">House</span>""")

        bare.eventType shouldBe EventType.EXHIBITION.name
        bare.genre.shouldBeNull()
        styled.genre shouldBe "House"
    }

    @Test
    fun `types an opening or a closing night an exhibition by its name (event 17795)`() {
        val music = """<span class="event-tag">House</span>"""
        val nights = scrapeCards("Finnisage - at the afters we are briefly gorgeous" to music, "Vernissage: Neue Bilder" to "", "Finissage" to music)

        nights.map { it.eventType } shouldContainExactly List(3) { EventType.EXHIBITION.name }
    }

    @Test
    fun `bills each side of an invites night that the description introduces as a performer (events 16946 and 16947)`() {
        fun night(
            name: String,
            description: String
        ): ScrapedEvent {
            val item = mapOf("@type" to "Event", "name" to name, "startDate" to "2027-01-08T20:00:00+01:00", "description" to description)
            val json = JsonMapper.builder().build().writeValueAsString(mapOf("@type" to "ItemList", "itemListElement" to listOf(item)))
            val html = """<html><head><script type="application/ld+json">$json</script></head><body></body></html>"""
            return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        }

        night(
            "Evan Tail invites Robin Flux",
            "Evan Tail is a French DJ currently based in Berlin.\n\nRobin Flux is a multifaceted DJ/producer, dancer and curator."
        ).artists.map { it.name to it.role } shouldContainExactly listOf("Evan Tail" to ArtistRole.DJ, "Robin Flux" to ArtistRole.DJ)
        night(
            "La Casita Recordings invites Pulso:",
            "La Casita Recordings is an electronic music label and collective.\n\nPulso is a Berlin-based music collective."
        ).artists.shouldBeEmpty()
        night("Jazzmatazz /w X3NI4", "X3NI4 is an electro-acoustic fusion project.").artists.map { it.name } shouldBe listOf("X3NI4")
    }

    @Test
    fun `bills the acts a label night's description names on a line of their own (event 20051)`() {
        fun night(description: String): ScrapedEvent {
            val item =
                mapOf(
                    "@type" to "Event",
                    "name" to "Naked Grapes w/ Avec Plaisir Records",
                    "startDate" to "2027-01-14T20:00:00+01:00",
                    "description" to description
                )
            val json = JsonMapper.builder().build().writeValueAsString(mapOf("@type" to "ItemList", "itemListElement" to listOf(item)))
            val html = """<html><head><script type="application/ld+json">$json</script></head><body></body></html>"""
            return scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        }

        night(
            "Thursday nights pair natural wines with DJ sets. Free entry.\n\nFrinda di Lanco & Hendrik Stein\n\n" +
                "From balearic synth pop to raï, the dj duo, label owners and radio hosts know their genres."
        ).artists.map { it.name to it.role } shouldContainExactly listOf("Frinda di Lanco" to ArtistRole.DJ, "Hendrik Stein" to ArtistRole.DJ)
        night("Thursday nights pair natural wines with records.\n\nWine & Cheese").artists.shouldBeEmpty()
    }

    @Test
    fun `types a Musikbingo a quiz and credits the crew that presents it (event 15288)`() {
        val html =
            """<html><head><script type="application/ld+json">{"@type":"ItemList","itemListElement":[{"@type":"Event","name":"DUCT TAPE",""" +
                """"startDate":"2026-12-17T19:00:00+01:00","description":"Drei Runden, präsentiert von DUCT TAPE, Berlins Drag-Kollektiv."},""" +
                """{"@type":"Event","name":"DUCT","startDate":"2026-12-18T19:00:00+01:00","description":"präsentiert von DUCTWERK"}]}</script></head><body>""" +
                """<div class="card"><h3 class="card-title">DUCT TAPE</h3><span class="og-genres">""" +
                """<span class="event-tag tag-special">Musikbingo mit verschiedenen Musikgenres</span></span></div></body></html>"""

        val (bingo, other) = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)

        bingo.eventType shouldBe EventType.QUIZ.name
        bingo.genre.shouldBeNull()
        bingo.promoters shouldContainExactly listOf("DUCT TAPE")
        bingo.artists.shouldBeEmpty()
        other.eventType shouldBe EventType.PARTY.name
        other.promoters.shouldBeEmpty()
    }

    @Test
    fun `types a bingo the title names a quiz, bills its host and credits the host as the promoter (events 21864, 22516 and 22517)`() {
        val html =
            """<html><head><script type="application/ld+json">{"@type":"ItemList","itemListElement":[{"@type":"Event",""" +
                """"name":"Musikbingo w/ DUCT TAPE","startDate":"2027-01-28T20:00:00+01:00",""" +
                """"description":"Drei Runden, präsentiert von DUCT TAPE, Berlins Drag-Kollektiv."}]}</script></head><body>""" +
                """<div class="card"><h3 class="card-title">Musikbingo w/ DUCT TAPE</h3><span class="og-genres">""" +
                """<span class="event-tag og-tag tag-special"><span lang="de">Community</span><span lang="en">Community</span></span></span></div></body></html>"""

        val bingo = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        bingo.eventType shouldBe EventType.QUIZ.name
        bingo.promoters shouldContainExactly listOf("DUCT TAPE")
        bingo.artists shouldContainExactly listOf(ScrapedArtist("DUCT TAPE", ArtistRole.HEADLINER))
    }

    @Test
    fun `bills the two DJs of an all-night set (event 22515)`() {
        val html =
            """<html><head><script type="application/ld+json">{"@type":"ItemList","itemListElement":[{"@type":"Event",""" +
                """"name":"babxi & Unmarried Woman: All Night Long","startDate":"2027-01-16T21:00:00+01:00"}]}</script></head><body>""" +
                """<div class="card"><h3 class="card-title">babxi &amp; Unmarried Woman: All Night Long</h3></div></body></html>"""

        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().artists shouldContainExactly
            listOf(ScrapedArtist("babxi", ArtistRole.DJ), ScrapedArtist("Unmarried Woman", ArtistRole.DJ, b2bWithPrevious = true))
    }
}
