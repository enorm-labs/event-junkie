package de.norm.events.scraper.lindenpark

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Unit tests for [LindenparkListingPageScraper], against the saved `/veranstaltungen/` list. */
class LindenparkListingPageScraperTest {
    private val events = LindenparkListingPageScraper().scrape(fixtureDocument("lindenpark/lindenpark-veranstaltungen.html", LISTING), LISTING)

    @Test
    fun `every row of the list is read once`() {
        events shouldHaveSize 48
    }

    @Test
    fun `the year and month come from the row's month divider`() {
        val event = events.single { it.sourceId == "lindenpark:castle-rat-summon-the-beasts-european-tour-2027" }

        event.eventDate shouldBe LocalDate.of(2027, 6, 11)
        event.sourceUrl shouldBe "https://lindenpark.de/events/castle-rat-summon-the-beasts-european-tour-2027/"
        event.startTime.shouldBeNull()
    }

    @Test
    fun `the room is the place before the house name`() {
        events.single { it.sourceId == "lindenpark:castle-rat-summon-the-beasts-european-tour-2027" }.room shouldBe "Saal"
        events.single { it.sourceId == "lindenpark:prismala-for-the-record-open-air" }.room shouldBe "Open-Air"
    }

    @Test
    fun `a row's ticket link is kept`() {
        events.single { it.sourceId == "lindenpark:potsdams-grosse-x-mas-party" }.ticketUrl shouldBe "https://uniparty.ticket.io/YTBmZgRw/8fj6lz/"
    }

    private companion object {
        const val LISTING = "https://lindenpark.de/veranstaltungen/"
    }
}
