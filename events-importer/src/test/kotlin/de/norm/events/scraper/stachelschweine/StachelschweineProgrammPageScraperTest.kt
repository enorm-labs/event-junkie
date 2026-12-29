package de.norm.events.scraper.stachelschweine

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

class StachelschweineProgrammPageScraperTest {
    private val scraper = StachelschweineProgrammPageScraper()
    private val base = "https://diestachelschweine.de/programm-details/"

    private fun programme(
        fixture: String,
        slug: String
    ) = scraper.scrape(fixtureDocument("stachelschweine/stachelschweine-programm-$fixture.html", "$base$slug"))

    @Test
    fun `reads an ensemble play's text, header photo and cast, not its crew`() {
        val play = programme("letzte-tage", "die-letzten-tage-von-deutschland")

        play.description.shouldNotBeNull() shouldStartWith "Der nächste deutsche Bundestag wird gewählt."
        play.description.shouldNotBeNull() shouldNotContain "Pressestimmen"
        play.imageUrl shouldBe "https://diestachelschweine.de/files/bilder/content/events/die_letzten_tage/letzten_tage-Showheader_16zu9.jpg"
        play.cast.map { it.name } shouldContainExactly listOf("Constantin Moll", "Bianca Waechter", "Jessica von Wehner")
        play.podcast shouldBe false
    }

    @Test
    fun `bills a podcast's hosts and leaves its guests in the text`() {
        val podcast = programme("elefantenrunde", "elefantenrunde3")

        podcast.cast.map { it.name } shouldContainExactly listOf("Hajo Schumacher", "Frank Stauss")
        podcast.podcast shouldBe true
        podcast.description.shouldNotBeNull() shouldStartWith "Die Elefantenrunde der beiden Berlin-Insider-Veteranen"
    }

    @Test
    fun `drops the academic title and the job title from a host`() {
        programme("korte-rink", "korte-und-rink-i-live-podcast").cast.map { it.name } shouldContainExactly
            listOf("Karl-Rudolf Korte", "Dennis Rink")
    }

    @Test
    fun `bills nobody from a page without a credits table`() {
        val solo = programme("luedecke", "traeumt-weiter-das-neue-kabarettprogramm-von-frank-luedecke")

        solo.cast.shouldBeEmpty()
        solo.imageUrl shouldBe "https://diestachelschweine.de/files/bilder/content/events/traeum_weiter/Luedecke_Pic.jpg"
    }
}
