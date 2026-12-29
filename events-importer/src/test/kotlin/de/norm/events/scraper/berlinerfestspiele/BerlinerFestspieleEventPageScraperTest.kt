package de.norm.events.scraper.berlinerfestspiele

import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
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
        event.ticketUrl shouldBe "https://tickets.kbb.eu/kbb.webshop/webticket/shop?event=17290&language=de"
    }

    @Test
    fun `a talk is a reading, typed by its form over the festival's music type, and free entry is free`() {
        val events = scrape("berlinerfestspiele-jazzfest-artist-talk.html", "/jazzfest-berlin/programm/2026/kalender/artist-talk-29-10", "jazzfest-berlin")

        val event = events.single()
        event.eventType shouldBe "READING"
        event.free shouldBe true
        event.room shouldBe "Bornemann Bar"
        event.artists.shouldBeEmpty()
        event.ticketUrl shouldBe null
    }

    @Test
    fun `a date without an extern ticket link takes the house shop's link for that date from the JSON-LD offer`() {
        val events = scrape(ARCHIVES, ARCHIVES_PATH, "performing-arts-season")

        events.map { it.eventDate to it.ticketUrl } shouldBe
            listOf(
                LocalDate.of(2027, 1, 21) to "$SHOP?event=16491&language=de",
                LocalDate.of(2027, 1, 22) to "$SHOP?event=16611&language=de"
            )
    }

    @Test
    fun `a date without an eventim id takes the shop link whose offer starts when it does`() {
        val html = fixtureText("berlinerfestspiele/$ARCHIVES").replace("""\"eventimTicketId\":\"16491\",""", "")
        val events = scraper.scrape(Jsoup.parse(html, "$base$ARCHIVES_PATH"), BerlinerFestspieleEventPage("$base$ARCHIVES_PATH", "performing-arts-season"))

        events.first { it.eventDate == LocalDate.of(2027, 1, 21) }.ticketUrl shouldBe "$SHOP?event=16491&language=de"
    }

    @Test
    fun `an extern ticket link wins over the house shop's offer`() {
        val html =
            fixtureText("berlinerfestspiele/$ARCHIVES")
                .replace("""\"@nodeType\":\"bfs:event\",""", """\"@nodeType\":\"bfs:event\",\"externTicketLink\":\"https://example.de/tickets\",""")
        val events = scraper.scrape(Jsoup.parse(html, "$base$ARCHIVES_PATH"), BerlinerFestspieleEventPage("$base$ARCHIVES_PATH", "performing-arts-season"))

        events shouldHaveSize 2
        events.map { it.ticketUrl }.distinct() shouldBe listOf("https://example.de/tickets")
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

    private companion object {
        const val ARCHIVES = "berlinerfestspiele-performing-arts-archives-of-feelings.html"
        const val ARCHIVES_PATH = "/performing-arts-season/programm/2026/spielplan/archives-of-feelings"
        const val SHOP = "https://tickets.kbb.eu/kbb.webshop/webticket/shop"
    }
}
