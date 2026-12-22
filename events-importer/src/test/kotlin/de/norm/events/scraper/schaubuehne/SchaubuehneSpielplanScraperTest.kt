package de.norm.events.scraper.schaubuehne

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class SchaubuehneSpielplanScraperTest {
    private val base = "https://www.schaubuehne.de/de/"
    private val scraper = SchaubuehneSpielplanScraper()
    private val events by lazy { (0..2).flatMap { scraper.scrape(fixtureDocument("schaubuehne/schaubuehne-programm-$it.html", base), base) } }

    private fun event(id: Int) = events.single { it.sourceId == "schaubuehne:$id" }

    @Test
    fun `parses every performance of the three months`() {
        events shouldHaveSize 88
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
        events.mapNotNull { it.room }.distinct() shouldContainExactlyInAnyOrder listOf("Saal A", "Saal B", "Globe")
    }

    @Test
    fun `parses a play with its time span, credits, surtitles and production page`() {
        val hamlet = event(7330)

        hamlet.title shouldBe "Hamlet"
        hamlet.eventDate shouldBe LocalDate.of(2026, 12, 22)
        hamlet.startTime shouldBe LocalTime.of(19, 30)
        hamlet.endTime shouldBe LocalTime.of(22, 15)
        hamlet.endDate shouldBe LocalDate.of(2026, 12, 22)
        hamlet.room shouldBe "Saal A"
        hamlet.subtitle shouldBe "von William Shakespeare · Deutsch von Marius von Mayenburg · Regie: Thomas Ostermeier · Mit englischen Übertiteln"
        hamlet.sourceUrl shouldBe "https://www.schaubuehne.de/de/produktionen/hamlet.html"
        hamlet.eventType shouldBe EventType.SHOW.name
        hamlet.artists.shouldBeEmpty()
    }

    @Test
    fun `reads the shop link, or sold out when the house prints it`() {
        event(7339).ticketUrl shouldBe "https://schaubuehne.eventim-inhouse.de/webshop/webticket/shop?event=13938"
        event(7339).soldOut shouldBe false
        event(7331).soldOut shouldBe true
        event(7331).ticketUrl.shouldBeNull()
    }

    @Test
    fun `keeps the language a guest play is spoken in for the subtitle`() {
        event(7367).title shouldBe "Qui a tué mon père (Wer hat meinen Vater umgebracht)"
        event(7367).subtitle shouldBe
            "von Édouard Louis · Regie: Thomas Ostermeier · Auf Französisch mit deutschen und englischen Übertiteln und zusätzlich mobilen Übertitel auf Spanisch"
    }

    @Test
    fun `bills a talk's speakers and its host`() {
        val talk = event(7353)
        talk.eventType shouldBe EventType.READING.name
        talk.startTime shouldBe LocalTime.of(20, 0)
        talk.endTime.shouldBeNull()
        talk.artists.map { it.name } shouldContainExactly listOf("Heinz Bude", "Martin Seeliger")

        val bookLaunch = event(7375)
        bookLaunch.eventType shouldBe EventType.READING.name
        bookLaunch.artists.map { it.name to it.role } shouldContainExactly
            listOf("Dimitrij Schaad" to ArtistRole.HEADLINER, "Carolin Emcke" to ArtistRole.GUEST)
    }

    @Test
    fun `a talk's credits without a person bill nobody`() {
        SchaubuehneSpielplanScraper.speakers(listOf("Gäste im Gespräch")) shouldBe emptyList<ScrapedArtist>()
    }
}
