package de.norm.events.scraper.rambazamba

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

class RambaZambaProductionPageScraperTest {
    private val scraper = RambaZambaProductionPageScraper()

    @Test
    fun `reads the production text and the credit line`() {
        val rocky = scraper.scrape(fixtureDocument("rambazamba/rambazamba-rocky-horror-drag-show.html")).shouldNotBeNull()

        rocky.subtitle shouldBe "von Richard O’Brien in einer Fassung des RambaZamba Theaters"
        rocky.description.shouldNotBeNull() shouldStartWith "Give yourself over to absolute pleasure."
        rocky.description shouldContain "Ein junges konservatives Paar"
    }

    @Test
    fun `skips the Leichte Sprache block the English page puts first`() {
        val english = scraper.description(fixtureDocument("rambazamba/rambazamba-rocky-horror-drag-show-en.html")).shouldNotBeNull()

        english shouldContain "A young conservative couple"
        english shouldNotContain "Janett und Bernd"
    }

    @Test
    fun `reads a production whose first text block is empty`() {
        val kasimir = scraper.scrape(fixtureDocument("rambazamba/rambazamba-kasimir-und-karoline.html")).shouldNotBeNull()

        kasimir.description.shouldNotBeNull() shouldStartWith "„Man hat halt oft so eine Sehnsucht in sich"
    }
}
