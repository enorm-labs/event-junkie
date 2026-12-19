package de.norm.events.scraper.pirschheide

import de.norm.events.scraper.fixtureText
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

class PirschheideProductFeedScraperTest {
    private val products = PirschheideProductFeedScraper().scrape(fixtureText("pirschheide/pirschheide-products.json"))

    @Test
    fun `a night the house sells takes the product text and no outside shop`() {
        val rocknacht = products["pirschheide-rocknacht-mit-blacksmith-2026"].shouldNotBeNull()
        val description = rocknacht.description.shouldNotBeNull()
        description shouldStartWith "Pirschheide Rocknacht 2026 mit Blacksmith"
        description shouldContain "Marco Wieczorek alias AQUA"
        rocknacht.ticketUrl.shouldBeNull()
    }

    @Test
    fun `a night sold by an outside shop takes that shop and no text`() {
        val bassdam = products["bassdam-v6"].shouldNotBeNull()
        bassdam.ticketUrl shouldBe "https://events.clubkit.app/bassdam-bassdamv6-884"
        bassdam.description.shouldBeNull()
        products["phasora-feel-the-moment-live-the-beat"]?.ticketUrl shouldBe "https://ausliebezurmusik.ticket.io/Oqsgf5Hy/"
    }

    @Test
    fun `every product of the feed is keyed by its handle`() {
        products.size shouldBe 8
    }

    @Test
    fun `a feed that is not JSON yields nothing`() {
        PirschheideProductFeedScraper().scrape("<html>").shouldBeEmpty()
    }

    @Test
    fun `a party's text names its DJ after mit, Decks or sorgt, or opening a line, and never in a list of hits (events 20023 and 20024)`() {
        partyDjs("Back to the 80s/90s mit DJ BOW-tanic\n\nHinter den Decks: DJ BOW-tanic und Flashback.").map { it.name } shouldBe
            listOf("DJ BOW-tanic")
        partyDjs("Musik:\nDJ DeeNoeRee mit bestem Programm & Musik für die Ladys").map { it.name } shouldBe listOf("DJ DeeNoeRee")
        partyDjs("Für das passende Partyfeeling sorgt DJ Marco D. mit den größten Hits.").map { it.name } shouldBe listOf("DJ Marco D.")
        partyDjs("Freut euch auf Hits von Helene Fischer, Mickie Krause, DJ Ötzi, Vincent Gross.").map { it.name } shouldBe emptyList()
        partyDjs(null).map { it.name } shouldBe emptyList()
    }
}
