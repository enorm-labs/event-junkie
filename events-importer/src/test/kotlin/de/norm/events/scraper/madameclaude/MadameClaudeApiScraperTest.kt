package de.norm.events.scraper.madameclaude

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Parses a saved snapshot of Madame Claude's WordPress REST API response
 * (`/wp-json/wp/v2/event?_embed=wp:featuredmedia`). The fixture pins one event of every ACF
 * `event_type` the venue uses.
 */
class MadameClaudeApiScraperTest {
    private val scraper = MadameClaudeApiScraper()

    private val events: List<ScrapedEvent> by lazy { scraper.scrape(fixtureText("madameclaude/madameclaude-events.json")) }

    private fun event(sourceId: String): ScrapedEvent = events.first { it.sourceId == sourceId }

    /** The acts without their links, which [MadameClaudeActLinksTest] asserts. */
    private fun lineup(event: ScrapedEvent): List<ScrapedArtist> = event.artists.map { it.copy(links = emptyMap()) }

    @Test
    fun `parses every event in the API response`() {
        events shouldHaveSize 10
    }

    @Test
    fun `maps all fields of a representative concert from post date, acf and embedded media`() {
        val concert = event("madame_claude:sam-therapy-jonathan-bergen-dj-lichene")
        concert.title shouldBe "SAM THERAPY + Jonathan Bergen + DJ Lichene"
        concert.eventType shouldBe "CONCERT"
        // Date and start time both come from the post `date`; doors from acf.event_doors_time.
        concert.eventDate shouldBe LocalDate.of(2026, 8, 3)
        concert.startTime shouldBe LocalTime.of(20, 0)
        concert.doorsTime shouldBe LocalTime.of(19, 0)
        concert.imageUrl shouldBe "https://madameclaude.de/wp-content/uploads/2026/07/4786a4d65375d971-madameclaude.jpg"
        concert.sourceUrl shouldBe "https://madameclaude.de/event/sam-therapy-jonathan-bergen-dj-lichene/"
        concert.priceNote shouldBe "By Donation"
        concert.free shouldBe false
        concert.status shouldBe "SCHEDULED"
    }

    @Test
    fun `splits a concert co-bill from the title into headliners and bills a DJ-named act as DJ`() {
        lineup(event("madame_claude:sam-therapy-jonathan-bergen-dj-lichene")) shouldContainExactly
            listOf(
                ScrapedArtist("SAM THERAPY", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Jonathan Bergen", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("DJ Lichene", ArtistRole.DJ, titleDerived = true)
            )
    }

    @Test
    fun `keeps a pair billed as a duo after its x join as one headliner`() {
        // Event 15754: the blurb introduces the cello and modular-synth duo under this one name.
        concertArtists("Hatipoğlu X Sarıgöl Duo + Peter Cusack + Filipe Moreno + Forrest Gimp (DJ-Set)")
            .map { it.name to it.role } shouldContainExactly
            listOf(
                "Hatipoğlu X Sarıgöl Duo" to ArtistRole.HEADLINER,
                "Peter Cusack" to ArtistRole.HEADLINER,
                "Filipe Moreno" to ArtistRole.HEADLINER,
                "Forrest Gimp" to ArtistRole.DJ
            )
    }

    @Test
    fun `bills the DJ-Set act of a concert as DJ, with the marker stripped`() {
        val concert = event("madame_claude:schilf-plum-texes-bgtcb-emmanuelle-5-dj-set")
        concert.eventType shouldBe "CONCERT"
        concert.artists.map { it.name to it.role } shouldContainExactly
            listOf("SCHILF" to ArtistRole.HEADLINER, "PLUM TEXES" to ArtistRole.HEADLINER, "BGTCB" to ArtistRole.HEADLINER, "EMMANUELLE 5" to ArtistRole.DJ)
    }

    @Test
    fun `types a DJ-Set night as PARTY and names its DJ from the title`() {
        val djSet = event("madame_claude:keikee-dj-set-2")
        djSet.eventType shouldBe "PARTY"
        lineup(djSet) shouldContainExactly listOf(ScrapedArtist("Keikee", ArtistRole.DJ))
    }

    @Test
    fun `splits co-DJs on the conjunction, never on a slash inside one act name`() {
        djSetArtistsFromTitle("Lichene & Neue K (DJ-Set)") shouldContainExactly
            listOf(ScrapedArtist("Lichene", ArtistRole.DJ), ScrapedArtist("Neue K", ArtistRole.DJ))
        djSetArtistsFromTitle("Matthew Ryals + Morimoto / Wong duo (DJ-Set)") shouldContainExactly
            listOf(ScrapedArtist("Matthew Ryals", ArtistRole.DJ), ScrapedArtist("Morimoto / Wong duo", ArtistRole.DJ))
    }

    @Test
    fun `types an open mic as CONCERT and drops the denylisted series name from its lineup`() {
        // "Open Mic L. J. Fox + M Love (DJ-Set)" — the recurring series name is not an artist.
        val openMic = event("madame_claude:open-mic-l-j-fox-m-love-dj-set")
        openMic.eventType shouldBe "CONCERT"
        lineup(openMic) shouldContainExactly listOf(ScrapedArtist("M Love", ArtistRole.DJ, titleDerived = true))
    }

    @Test
    fun `keeps a band a headliner when its name only resembles the DJ act`() {
        concertArtists("Djembe Collective + Klub Marta (DJ-Set)").map { it.name to it.role } shouldContainExactly
            listOf("Djembe Collective" to ArtistRole.HEADLINER, "Klub Marta" to ArtistRole.DJ)
        concertArtists("Marta + Klub Marta (DJ-Set)").map { it.name to it.role } shouldContainExactly
            listOf("Marta" to ArtistRole.HEADLINER, "Klub Marta" to ArtistRole.DJ)
    }

    @Test
    fun `cuts the showcase format from the billed act and keeps the DJ`() {
        concertArtists("343 Labs Live Electronic Showcase + Oberst Panizza (DJ-Set)").map { it.name to it.role } shouldContainExactly
            listOf("343 Labs" to ArtistRole.HEADLINER, "Oberst Panizza" to ArtistRole.DJ)
        concertArtists("Some Band Showcase").map { it.name } shouldContainExactly listOf("Some Band")
    }

    @Test
    fun `mints no act from a title that is only the showcase format`() {
        concertArtists("Live Electronic Showcase").shouldBeEmpty()
        concertArtists("The Spotlight Lounge | Live Music Showcase").shouldBeEmpty()
    }

    @Test
    fun `types a music quiz as QUIZ with no artists and a free-entry flag`() {
        val quiz = event("madame_claude:music-quiz-154")
        quiz.eventType shouldBe "QUIZ"
        quiz.artists.shouldBeEmpty()
        quiz.free shouldBe true
        quiz.priceNote.shouldBeNull()
    }

    @Test
    fun `types a film night as SCREENING with no artists`() {
        val screening = event("madame_claude:shorties-films-screening-28")
        screening.eventType shouldBe "SCREENING"
        screening.artists.shouldBeEmpty()
        screening.subtitle shouldBe "Local short films compilation"
    }

    @Test
    fun `types a live interview as READING and mints no act from its series title`() {
        val talk =
            scraper
                .scrape(
                    """[{"id":1,"slug":"set2talk-session001","date":"2027-01-07T20:00:00",""" +
                        """"title":{"rendered":"SET2TALK Session001: Jamie Stewart (Xiu Xiu)"},""" +
                        """"acf":{"event_type":"Live","event_card_subtitle":"Live Interview"}}]"""
                ).single()
        talk.eventType shouldBe "READING"
        talk.artists.shouldBeEmpty()
    }

    @Test
    fun `types a party as PARTY and mints no artist from its event-name title`() {
        val party = event("madame_claude:summer-break-send-off")
        party.eventType shouldBe "PARTY"
        party.artists.shouldBeEmpty()
    }

    @Test
    fun `bills a party's DJs from the floors its description lists (event 16916)`() {
        val description =
            "<div>FLIP-FLAP is back for a Christmas Special edition!\\r\\n<h3>\\r\\nMain Room (house)</h3>\\r\\n" +
                "___iwana___, VO227, doctor doms, Arthus and guaYarôn.\\r\\n\\r\\n</div>" +
                "<div><img src=\\\"https://example.de/a.jpg\\\" /></div><div>Photo by A. Example</div>" +
                "<div>\\r\\n<h3>Concert Room (electronic, melodic house)</h3>\\r\\n20:00 Folgewert (live)\\r\\n\\r\\n" +
                "Then La Baronne, Rudy Zigliara b2b Luminick and Roots.\\r\\n\\r\\n</div>" +
                "<div>Photo by A. Example</div><div><a href=\\\"https://ra.co/events/1\\\">https://ra.co/events/1</a></div>"

        val party = partyNight("flip-flap-christmas-special", "FLIP-FLAP – Christmas Special", description)

        party.artists.map { it.name } shouldContainExactly
            listOf("___iwana___", "VO227", "doctor doms", "Arthus", "guaYarôn", "Folgewert", "La Baronne", "Rudy Zigliara", "Luminick", "Roots")
        party.artists.single { it.name == "Folgewert" }.role shouldBe ArtistRole.LIVE
        party.artists.single { it.name == "Luminick" }.b2bWithPrevious shouldBe true
        party.artists
            .filterNot { it.name == "Folgewert" }
            .map { it.role }
            .toSet() shouldBe setOf(ArtistRole.DJ)
    }

    @Test
    fun `bills a party's DJs from a one-per-line list under a DJs or line-up heading`() {
        val djSets =
            "The night starts with warm, groovy house in the upside-down room, while the concert room dives into techno.\\r\\n" +
                "<h4><strong>DJs sets from:</strong></h4>\\r\\n<h5>Holywanderer b2b Heshumi</h5>\\r\\n<h5>Dr. Sud</h5>\\r\\n<h5></h5>"
        partyNight("flip-flap-by-pulse-friction", "FLIP-FLAP by Pulse Friction", djSets).artists.map { it.name } shouldContainExactly
            listOf("Holywanderer", "Heshumi", "Dr. Sud")

        val lineup =
            "Pulse Friction returns for <em><strong>Flip-Flap III\\r\\n\\r\\nHere's the lineup:\\r\\n\\r\\n" +
                "_\u200biwana\u200b_ b2b Vo227\\r\\nArthus\\r\\n</strong></em>\\r\\n\\r\\n<a href=\\\"https://example.de/\\\">https://example.de/</a>"
        partyNight("flip-flap-3", "FLIP-FLAP III", lineup).artists.map { it.name } shouldContainExactly listOf("_iwana_", "Vo227", "Arthus")
    }

    private fun partyNight(
        slug: String,
        title: String,
        description: String
    ): ScrapedEvent =
        scraper
            .scrape(
                """[{"id":1,"slug":"$slug","date":"2026-12-11T19:00:00","title":{"rendered":"$title"},""" +
                    """"acf":{"event_type":"Party","event_description":"$description"}}]"""
            ).single()

    @Test
    fun `types a karaoke night as PARTY with no artists`() {
        event("madame_claude:madame-claudes-17th-birthday-celebration").eventType shouldBe "PARTY"
    }

    @Test
    fun `types a festival as FESTIVAL, mints no artist, and unescapes HTML entities in the title`() {
        val festival = event("madame_claude:live-harry-merry-the-weak-and-the-strong-dj-sets-oberst-panizza-emmanuelle-5")
        festival.eventType shouldBe "FESTIVAL"
        festival.artists.shouldBeEmpty()
        // The raw title contains "&#038;"; it must be decoded to "&".
        festival.title shouldContain "THE WEAK AND THE STRONG & DJ OBERST PANIZZA"
        festival.title shouldNotContain "&#038;"
    }

    @Test
    fun `flattens the HTML description to tag-free text`() {
        val quiz = event("madame_claude:music-quiz-154")
        quiz.description shouldContain "Guess the song!"
        quiz.description!! shouldNotContain "<h3>"
        quiz.description shouldNotContain "&nbsp;"
    }

    @Test
    fun `returns an empty list for a non-array payload`() {
        scraper.scrape("{}").shouldBeEmpty()
    }

    @Test
    fun `returns an empty list for an unparseable body`() {
        scraper.scrape("not json at all").shouldBeEmpty()
    }

    @Test
    fun `returns an empty list for an empty array`() {
        scraper.scrape("[]").shouldBeEmpty()
    }

    // Audit T-13: this scraper was the one that never routed its title through the shared cleanup,
    // so the venue editor's stray double space reached the stored title verbatim.
    @Test
    fun `collapses a whitespace run in the title`() {
        val json =
            """
            [{"id":1,"slug":"adventurous-juan","date":"2026-08-06T23:00:00",
              "title":{"rendered":"Adventurous Juan  (DJ-Set)"},"acf":{}}]
            """.trimIndent()

        val event = scraper.scrape(json).single()

        event.title shouldBe "Adventurous Juan (DJ-Set)"
    }

    @Test
    fun `scrapePage counts every post, including one that does not parse`() {
        val page = scraper.scrapePage("[{}, {\"id\": \"not a number\"}]")

        page.postCount shouldBe 2
        page.events shouldBe scraper.scrape("[{}, {\"id\": \"not a number\"}]")
    }

    @Test
    fun `cuts the format word after a slash pair and keeps a pair without one`() {
        concertArtists("Matthew Ryals + Morimoto / Wong duo + Song-Ming Ang + Forrest Gimp (DJ-Set)").map { it.name } shouldContainExactly
            listOf("Matthew Ryals", "Morimoto / Wong", "Song-Ming Ang", "Forrest Gimp")
        concertArtists("drekka + Zimmermann / Lienhard").map { it.name } shouldContainExactly listOf("drekka", "Zimmermann / Lienhard")
        concertArtists("Brad Mehldau Trio").map { it.name } shouldContainExactly listOf("Brad Mehldau Trio")
    }

    @Test
    fun `bills the acts after a series lead-in, not the series (event 14977)`() {
        val json =
            """
            [{"slug": "musik-scout", "date": "2026-12-03T20:00:00",
              "title": {"rendered": "MUSIK SCOUT: Stirling Trig + Tontom + Cal De Luce + Rapha\u00ebl Barninka (DJ-Set)"},
              "acf": {"event_type": "Live"}}]
            """.trimIndent()
        val concert = scraper.scrape(json).single()
        concert.title shouldBe "MUSIK SCOUT: Stirling Trig + Tontom + Cal De Luce + Raphaël Barninka (DJ-Set)"
        concert.artists.map { it.name to it.role } shouldContainExactly
            listOf(
                "Stirling Trig" to ArtistRole.HEADLINER,
                "Tontom" to ArtistRole.HEADLINER,
                "Cal De Luce" to ArtistRole.HEADLINER,
                "Raphaël Barninka" to ArtistRole.DJ
            )
    }

    @Test
    fun `keeps a colon before a single act or inside a later act`() {
        withoutSeriesLeadIn("Artist: Album Release Show") shouldBe "Artist: Album Release Show"
        withoutSeriesLeadIn("Band + Artist: Work Title") shouldBe "Band + Artist: Work Title"
        withoutSeriesLeadIn("MUSIK SCOUT: A + B") shouldBe "A + B"
    }
}
