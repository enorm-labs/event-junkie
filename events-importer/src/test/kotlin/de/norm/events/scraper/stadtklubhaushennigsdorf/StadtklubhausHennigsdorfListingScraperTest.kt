package de.norm.events.scraper.stadtklubhaushennigsdorf

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.LocalDate

class StadtklubhausHennigsdorfListingScraperTest {
    private val events =
        StadtklubhausHennigsdorfListingScraper().scrape(fixtureDocument("stadtklubhaushennigsdorf/stadtklubhaus-calendar.html", LISTING_URL), LISTING_URL)

    @Test
    fun `the calendar lists every Stadtklubhaus event but the music school's concerts`() {
        events shouldHaveSize 17
        events.map { it.title } shouldNotContain "Neujahrskonzert | Musikschule Hennigsdorf"
        events.first().eventDate shouldBe LocalDate.of(2026, 12, 19)
        events.last().eventDate shouldBe LocalDate.of(2027, 12, 2)
    }

    @Test
    fun `an item carries its title, date, teaser, picture and a page URL keyed by its FID`() {
        val event = events.single { it.title == "8. Hennigsdorfer Lachnacht" }

        event.eventDate shouldBe LocalDate.of(2027, 2, 20)
        event.eventType shouldBe EventType.COMEDY.name
        event.sourceUrl shouldBe "https://www.hennigsdorf.de/Stadtleben/Veranstaltungen/8-Hennigsdorfer-Lachnacht.php?ModID=11&FID=3590.839.1"
        event.sourceId shouldBe "stadtklubhaus_hennigsdorf:3590.839.1"
        event.imageUrl!! shouldStartWith "https://www.hennigsdorf.de/media/custom/"
    }

    @Test
    fun `the dance tea dates share a slug and keep a row each by their FID`() {
        val teas = events.filter { it.title == "Tanztee 2027" }

        teas shouldHaveSize 10
        teas.map { it.sourceId }.toSet() shouldHaveSize 10
        teas.map { it.eventType }.toSet() shouldBe setOf(EventType.PARTY.name)
    }

    @Test
    fun `a night past the year's end ends on the date the calendar names`() {
        val event = events.single { it.title == "Silvesterparty im Stadtklubhaus" }

        event.eventDate shouldBe LocalDate.of(2026, 12, 31)
        event.endDate shouldBe LocalDate.of(2027, 1, 1)
    }

    @Test
    fun `the title decides the type before the text, with SHOW as the fallback`() {
        StadtklubhausHennigsdorfListingScraper.eventTypeOf("Rock im Ello | BON - AC/DC Tribute", "Party bis zum Schluss") shouldBe EventType.CONCERT.name
        StadtklubhausHennigsdorfListingScraper.eventTypeOf("Loriot - Unvergessene Sketche", null) shouldBe EventType.COMEDY.name
        StadtklubhausHennigsdorfListingScraper.eventTypeOf("Kindertheater | Die kleine Hexe", null) shouldBe EventType.SHOW.name
        StadtklubhausHennigsdorfListingScraper.eventTypeOf("Ein Abend mit Freunden", "Eine Lesung aus dem neuen Buch") shouldBe EventType.READING.name
        StadtklubhausHennigsdorfListingScraper.eventTypeOf("Ein Abend mit Freunden", null) shouldBe null
    }

    @Test
    fun `a music school concert is out of scope, typo included`() {
        listOf("Neujahrskonzert | Musikschule Hennigsdorf", "Frühlingskonzert | Musikschulke Hennigsdorf", "Rock im Ello | BON - AC/DC Tribute")
            .map(StadtklubhausHennigsdorfListingScraper::isOutOfScope) shouldContainExactly listOf(true, true, false)
    }

    private companion object {
        const val LISTING_URL = "https://www.hennigsdorf.de/Stadtleben/Veranstaltungen/index.php?object=tx%2C3590.4.1&ModID=11&vo=ID%3A1101.193.1"
    }
}
