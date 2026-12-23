package de.norm.events.scraper.hansottotheater

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class HansOttoTheaterProductionPageScraperTest {
    private val scraper = HansOttoTheaterProductionPageScraper()

    private fun production(file: String) =
        scraper
            .scrape(fixtureDocument("hansottotheater/$file", "https://www.hansottotheater.de/spielplan/monatsplan/x/1/"))
            .shouldNotBeNull()

    @Test
    fun `reads the text before the dates and the hero image`() {
        val production = production("hansottotheater-die-zauberfloete.html")

        val description = production.description.shouldNotBeNull()
        description shouldStartWith "Musik und Liebe können die Welt heilen"
        description shouldNotContain "Zuschauerin aus Berlin"
        description shouldNotContain "WEITERE TERMINE"
        production.imageUrl shouldBe "https://www.hansottotheater.de/content-images/image1080/7d2221060b78eee8573e11d5816d6c85/14724/zauberfloete_hp2_0372.jpg"
    }

    @Test
    fun `reads the cancelled date by its performance id`() {
        production("hansottotheater-die-zauberfloete.html").cancelledPerformanceIds.shouldBeEmpty()
        production("hansottotheater-die-zauberfloete-cancelled.html").cancelledPerformanceIds shouldContainExactly setOf("4175")
    }

    @Test
    fun `keeps the adaptation line as its own paragraph`() {
        val description = production("hansottotheater-gespensterjaeger.html").description.shouldNotBeNull()

        description shouldStartWith "Bearbeitung von Tristan Berger\n\nIm Keller sitzt ein Gespenst!"
        description shouldNotContain "Enkelin Darleen"
    }

    @Test
    fun `returns null for a page without text or image`() {
        scraper.scrape(Jsoup.parse("<main><p>nothing</p></main>")) shouldBe null
    }
}
