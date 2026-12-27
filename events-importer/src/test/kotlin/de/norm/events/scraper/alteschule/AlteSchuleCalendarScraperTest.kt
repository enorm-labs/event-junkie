package de.norm.events.scraper.alteschule

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class AlteSchuleCalendarScraperTest {
    private val events = AlteSchuleCalendarScraper().scrape(fixtureText("alteschule/alte-schule-veranstaltungen.ics"))

    @Test
    fun `reads the stage events and leaves out the members' and participation formats`() {
        events shouldHaveSize 10
        events.single { it.title == "Spiele & Brot" }.eventType shouldBe EventType.QUIZ.name
        events.map { it.title }.none { it.startsWith("Saatgut") || it.startsWith("Neujahrsempfang") || it == "Weiße Tafel" } shouldBe
            true
    }

    @Test
    fun `reads a concert in full from the feed`() {
        val blooze = events.single { it.title == "Blooze Doctors" }
        blooze.eventType shouldBe EventType.CONCERT.name
        blooze.artists.map { it.name } shouldBe listOf("Blooze Doctors")
        blooze.eventDate shouldBe LocalDate.of(2027, 1, 30)
        blooze.startTime shouldBe LocalTime.of(20, 0)
        blooze.endTime shouldBe LocalTime.of(22, 0)
        blooze.endDate shouldBe LocalDate.of(2027, 1, 30)
        blooze.priceBoxOffice shouldBe BigDecimal("14")
        blooze.free shouldBe false
        blooze.description!! shouldContain "Mundharmonika"
        blooze.description shouldContain "Eintritt: 14 €"
        blooze.imageUrl!! shouldContain "/wp-content/uploads/270130-Konzert-Blooze-Doctors"
        blooze.sourceUrl shouldBe "https://www.alte-schule-woltersdorf.de/events/event/konzert-blooze-doctors/"
        blooze.sourceId shouldBe "kulturhaus_alte_schule:konzert-blooze-doctors"
    }

    @Test
    fun `stores no reservation address`() {
        events.mapNotNull { it.description }.forEach { it shouldNotContain "@" }
    }

    @Test
    fun `bills the act before a programme name, and types the other nights by their title`() {
        events.single { it.title.startsWith("Marie Séférian") }.artists.map { it.name } shouldBe listOf("Marie Séférian Quartett")
        events.single { it.title.startsWith("Musikalischer Lyrikabend") }.eventType shouldBe EventType.READING.name
        events.single { it.title.startsWith("Art Jazz") }.eventType shouldBe EventType.CONCERT.name
        // `Eintritt: 15 € (ermäßigt 10 €)`: the concession is not the price.
        events.single { it.title.startsWith("Art Jazz") }.priceBoxOffice shouldBe BigDecimal("15")
        events.single { it.title.contains("Multimedia-Vortrag") }.eventType shouldBe EventType.READING.name
    }

    @Test
    fun `knows the out-of-scope formats`() {
        AlteSchuleCalendarScraper.isOutOfScope("Spiele & Brot", null) shouldBe false
        AlteSchuleCalendarScraper.typeOf("Offener Spieleabend") shouldBe EventType.QUIZ
        AlteSchuleCalendarScraper.isOutOfScope("Neujahrsempfang", "Für Mitglieder des Vereins Kulturhaus Alte Schule e.V.") shouldBe true
        AlteSchuleCalendarScraper.isOutOfScope("Konzert: Devil’s Kitchen", "Für alle Freunde des Folk") shouldBe false
        AlteSchuleCalendarScraper.typeOf("Kleine Erzählbühne zum Weltgeschichtentag") shouldBe EventType.READING
        AlteSchuleCalendarScraper.typeOf("Gartenfest").shouldBeNull()
    }
}
