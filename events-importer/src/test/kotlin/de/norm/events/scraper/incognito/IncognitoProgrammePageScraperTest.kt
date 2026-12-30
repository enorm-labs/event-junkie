package de.norm.events.scraper.incognito

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class IncognitoProgrammePageScraperTest {
    private val url = "https://incognito-berlin.com/?incognito_ansicht=programm"
    private val scraper = IncognitoProgrammePageScraper()
    private val events = scraper.scrape(fixtureDocument("incognito/incognito-programme.html", url), url)

    private fun byId(id: String) = events.single { it.sourceId == "incognito:$id" }

    private fun scrapeJson(json: String) = scraper.scrape(Jsoup.parse("""<script type="application/json" id="incog-events">$json</script>""", url), url)

    @Test
    fun `reads every date in the block`() {
        events shouldHaveSize 27
    }

    @Test
    fun `reads a show's fields`() {
        val piano = byId("voice-piano")
        piano.title shouldBe "Voice & Piano"
        piano.subtitle shouldBe "Benefiz - Show"
        piano.eventType shouldBe "SHOW"
        piano.typeIsFallback shouldBe false
        piano.eventDate shouldBe LocalDate.of(2027, 1, 13)
        piano.doorsTime shouldBe LocalTime.of(19, 0)
        piano.startTime shouldBe LocalTime.of(20, 0)
        piano.sourceUrl shouldBe "$url&termin=voice-piano"
        piano.ticketUrl shouldBe "https://incognito-berlin.com/tickets/?termin=voice-piano"
        piano.imageUrl shouldBe "https://incognito-berlin.com/wp-content/uploads/Voice_Piano_13-01-2027_TV_1920x1080-1024x576.jpg"
        piano.description!! shouldStartWith "VOICE & PIANO – Benefit Show am 13. Januar 2027\n\nKlaus Seiffert"
        piano.description shouldNotContain "\r"
    }

    @Test
    fun `the long description wins over the teaser`() {
        byId("andrew-januar").description!! shouldStartWith "KARAOKE IM INCOGNITO SHOWPALAST\nDeine Stimme."
    }

    @Test
    fun `a sentence in the artist field bills nobody`() {
        byId("voice-piano").artists.shouldBeEmpty()
    }

    @Test
    fun `a plain name in the artist field is billed, a DJ as a DJ`() {
        val karaoke = byId("termin-9793e34f-4731-4c72-8302-2dcf11e645bc")
        karaoke.artists.map { it.name to it.role } shouldContainExactly listOf("Andrew" to ArtistRole.DJ)
    }

    @Test
    fun `a list of names is split, with doubled spaces`() {
        val event = scrapeJson("""[{"id":"x","title":"X","date":"2027-01-01","artist":"Joyce  Mordoh & DJ Andrew"}]""").single()
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Joyce  Mordoh" to ArtistRole.HEADLINER, "Andrew" to ArtistRole.DJ)
    }

    @Test
    fun `a chanson evening is a concert, and its accompanist is support`() {
        val event =
            scrapeJson(
                """[{"id":"termin-22249","title":"BONSOIR LA MUSIQUE!","date":"2027-02-19","category":"shows",""" +
                    """"format":"Chansonabend","artist":"Frank Brunet · Andreas Peschel am Klavier"}]"""
            ).single()
        event.eventType shouldBe "CONCERT"
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Frank Brunet" to ArtistRole.HEADLINER, "Andreas Peschel" to ArtistRole.SUPPORT)
    }

    @Test
    fun `maps the format label to a type`() {
        byId("new-years-comedy").eventType shouldBe "COMEDY"
        byId("experience-05").eventType shouldBe "CONCERT"
        byId("hilde-mai").eventType shouldBe "CONCERT"
        byId("esc").eventType shouldBe "SCREENING"
        byId("kinky-mic-2027-01-08").eventType shouldBe "PARTY"
        byId("diva-april-02").eventType shouldBe "SHOW"
    }

    @Test
    fun `an unknown format is a show by default`() {
        val silvester = byId("silvester")
        silvester.eventType shouldBe "SHOW"
        silvester.typeIsFallback shouldBe true
    }

    @Test
    fun `a named poster resolves beside the calendar script`() {
        byId("silvester").imageUrl shouldBe "https://incognito-berlin.com/wp-content/plugins/incognito-showpalast/assets/silvester.webp"
        byId("esc").imageUrl shouldBe "https://incognito-berlin.com/wp-content/plugins/incognito-showpalast/assets/esc.webp"
    }

    @Test
    fun `an outside ticket link is kept, and the entry conditions are the price note`() {
        byId("diva-april-02").ticketUrl!! shouldStartWith "https://www.berlin.de/tickets/show/diva-drag-travestie-show-der-extraklasse/"
        byId("andrew-januar").priceNote shouldBe "Eintritt frei. Mindestverzehr 15 € pro Person."
        byId("andrew-januar").ticketUrl.shouldBeNull()
    }

    @Test
    fun `the date comes from the date field, not the id`() {
        byId("kinky-mic-2027-02-05").eventDate shouldBe LocalDate.of(2027, 2, 6)
    }

    @Test
    fun `skips a row without a date and keeps the rest`() {
        val events = scrapeJson("""[{"id":"a","title":"A"},{"id":"b","title":"B","date":"2027-01-01","soldOut":true}]""")
        events.map { it.sourceId } shouldContainExactly listOf("incognito:b")
        events.single().soldOut shouldBe true
        events.single().sourceUrl shouldBe "$url&termin=b"
    }

    @Test
    fun `a page without the block is empty`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", url), url).shouldBeEmpty()
    }
}
