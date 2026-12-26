package de.norm.events.scraper.berlinerfestspiele

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class BerlinerFestspieleEventPageScraperTest {
    private val scraper = BerlinerFestspieleEventPageScraper()
    private val base = "https://www.berlinerfestspiele.de"

    private fun scrape(
        fixture: String,
        path: String,
        section: String
    ) = scraper.scrape(fixtureDocument("berlinerfestspiele/$fixture", "$base$path"), BerlinerFestspieleEventPage("$base$path", section))

    @Test
    fun `a concert on a stage of the Haus becomes one performance with its stage, price and act`() {
        val path = "/jazzfest-berlin/programm/2026/kalender/otomo-yoshihide-new-jazz-quintet"
        val events = scrape("berlinerfestspiele-jazzfest-otomo-yoshihide.html", path, "jazzfest-berlin")

        events shouldHaveSize 1
        val event = events.single()
        event.title shouldBe "Otomo Yoshihide New Jazz Quintet"
        event.eventType shouldBe "CONCERT"
        event.typeIsFallback shouldBe false
        event.eventDate shouldBe LocalDate.of(2026, 10, 30)
        event.startTime shouldBe LocalTime.of(23, 0)
        event.room shouldBe "Seitenbühne"
        event.pricePresale shouldBe BigDecimal("19")
        event.priceNote shouldBe "19, ermäßigt 12"
        event.free shouldBe false
        event.status shouldBe "SCHEDULED"
        event.sourceUrl shouldBe "$base$path"
        event.sourceId shouldStartWith "berliner_festspiele:"
        event.imageUrl!! shouldStartWith "$base/magnoliaPublic/"
        event.description!! shouldStartWith "Der japanische Allround-Künstler Otomo Yoshihide"
        event.artists.map { it.name } shouldBe listOf("Otomo Yoshihide New Jazz Quintet")
        event.festivalHint shouldBe "Jazzfest Berlin"
    }

    @Test
    fun `a talk is a reading, typed by its form over the festival's music type, and free entry is free`() {
        val events = scrape("berlinerfestspiele-jazzfest-artist-talk.html", "/jazzfest-berlin/programm/2026/kalender/artist-talk-29-10", "jazzfest-berlin")

        val event = events.single()
        event.eventType shouldBe "READING"
        event.free shouldBe true
        event.room shouldBe "Bornemann Bar"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `a Theatertreffen guest show at the Deutsches Theater is left to that theatre's own source`() {
        scrape("berlinerfestspiele-theatertreffen-mephisto.html", "/theatertreffen/programm/2026/10-inszenierungen/mephisto", "theatertreffen")
            .shouldBeEmpty()
    }

    @Test
    fun `a festival opening at another room, given inline, is left out too`() {
        scrape("berlinerfestspiele-maerzmusik-11000-saiten.html", "/maerzmusik/programm/2026/kalender/11000-saiten", "maerzmusik").shouldBeEmpty()
    }
}
