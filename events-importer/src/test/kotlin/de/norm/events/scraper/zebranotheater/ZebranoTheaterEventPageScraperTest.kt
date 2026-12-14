package de.norm.events.scraper.zebranotheater

import de.norm.events.common.stripMarkup
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ZebranoTheaterEventPageScraperTest {
    private val scraper = ZebranoTheaterEventPageScraper()

    private fun page(date: String): Pair<ScrapedEvent, org.jsoup.nodes.Document> {
        val url = "https://www.zebrano-theater.de/programm/$date.shtml"
        val event = ScrapedEvent(title = "t", eventDate = LocalDate.of(2026, 10, 4), sourceUrl = url, sourceId = "zebrano_theater:$date")
        return event to fixtureDocument("zebranotheater/zebranotheater-$date.html", url)
    }

    @Test
    fun `reads the text and the photo`() {
        val (event, document) = page("20261125")
        val enriched = scraper.scrape(event, document).shouldNotBeNull()
        enriched.imageUrl shouldBe "https://www.zebrano-theater.de/programm/beppe_gambetta_terra_madre.jpg"
        val description = enriched.description.shouldNotBeNull()
        description shouldStartWith "Beppe Gambetta hat neben seiner Figur als Akustikgitarrist"
        description shouldContain "\n\nFelix Meyer \"Kaum einem zweiten"
        description shouldNotContain "Mehr über"
        description shouldNotContain "Kartenbestellung"
        description shouldNotContain "Spezialgast"
        description shouldNotContain "Programmübersicht"
    }

    // A children's play has its own page in the same layout (#6519).
    @Test
    fun `reads the poster and the text of a children's play`() {
        val url = "https://www.zebrano-theater.de/kinderprogramm/silflay-der_tanz_des_pinguins.shtml"
        val event = ScrapedEvent(title = "Der Tanz des Pinguins", eventDate = LocalDate.of(2026, 12, 20), sourceUrl = url, sourceId = "zebrano_theater:k")
        val enriched = scraper.scrape(event, fixtureDocument("zebranotheater/zebranotheater-silflay-der_tanz_des_pinguins.html", url)).shouldNotBeNull()
        enriched.imageUrl shouldBe "https://www.zebrano-theater.de/kinderprogramm/silflay-der_tanz_des_pinguins.jpg"
        val description = enriched.description.shouldNotBeNull()
        description shouldStartWith "Lisa, ein kleiner Kaiserpinguin aus einem schwedischen Zoo"
        description shouldContain "Waldtroll"
        description shouldNotContain "Mehr über"
        description shouldNotContain "Ensemble Silflay"
        description shouldNotContain "Programmüberblick"
        enriched.artists.shouldBeEmpty()
    }

    @Test
    fun `leaves the headings out of the text`() {
        val (event, document) = page("20261004")
        val description = scraper.scrape(event, document)?.description.shouldNotBeNull()
        description shouldStartWith "An jedem ersten Sonntag im Monat lädt Sebastian Krämer"
        description shouldNotContain "Club Genie und Wahnsinn\n"
        description shouldNotContain "Antragsteller"
    }

    @Test
    fun `yields nothing for a page without the programme column`() {
        val (event, _) = page("20261004")
        scraper.scrape(event, Jsoup.parse("<html><body><p>Seite nicht gefunden</p></body></html>")).shouldBeNull()
    }

    // The venue bolds each performer where a bio opens (#6023).
    @Test
    fun `keeps the bold of the text`() {
        val (event, document) = page("20261218")
        val description = scraper.scrape(event, document)?.description.shouldNotBeNull()
        description shouldContain "\n\n**Lukas Meister** ist Liedermacher"
        description shouldContain "\n\n**Susanne M. Riedel** ist Autorin"
        description shouldNotContain "Mehr über"
    }

    // Every fixture strips to the words it stored before #6023.
    @Test
    fun `strips the markup to the plain text stored before`() {
        listOf("20261004", "20261125", "20261218").forEach { date ->
            val column = page(date).second.selectFirst("#spal2").shouldNotBeNull()
            scraper.paragraphs(column).map(::stripMarkup) shouldBe scraper.paragraphs(column, keepMarkup = false)
        }
    }

    // A reading stage lists its cast as `Name: role` lines under `Mit:` (#6312).
    @Test
    fun `bills the cast under a Mit line after the listing's acts`() {
        val (event, document) = page("20261219")
        val listed = event.copy(artists = listOf(ScrapedArtist(name = "Teo Vadersen")))
        val enriched = scraper.scrape(listed, document).shouldNotBeNull()
        enriched.artists.map { it.name } shouldBe listOf("Teo Vadersen", "Christine Marx", "Klaus Nothnagel", "Ortrun Dreyer")
    }

    @Test
    fun `bills nobody from a page without a Mit line`() {
        val (event, document) = page("20261125")
        scraper
            .scrape(event, document)
            ?.artists
            .shouldNotBeNull()
            .shouldBeEmpty()
    }
}
