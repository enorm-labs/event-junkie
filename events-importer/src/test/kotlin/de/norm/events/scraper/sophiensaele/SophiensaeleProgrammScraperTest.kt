package de.norm.events.scraper.sophiensaele

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class SophiensaeleProgrammScraperTest {
    private val baseUrl = "https://sophiensaele.com/de"
    private val events = SophiensaeleProgrammScraper().scrape(fixtureDocument("sophiensaele/sophiensaele-home.html", baseUrl), baseUrl)

    @Test
    fun `reads every performance but the workshop and the guided tour`() {
        events.size shouldBe 50
        events.map { it.sourceId }.toSet().size shouldBe 50
        events.none { it.title.contains("Hausführung") || it.title.contains("work through conflict") } shouldBe true
        events.first().eventDate shouldBe LocalDate.of(2027, 1, 7)
        events.last().eventDate shouldBe LocalDate.of(2027, 2, 27)
    }

    @Test
    fun `reads a performance of the festival`() {
        val premiere = events.first()

        premiere.title shouldBe "Amara Thomas Saavedra: pasos de patio"
        premiere.sourceId shouldBe "sophiensaele:10406"
        premiere.sourceUrl shouldBe "https://tanztage.sophiensaele.com/de/stueck/pasos-de-patio"
        premiere.startTime shouldBe LocalTime.of(19, 0)
        premiere.room shouldBe "Kantine"
        premiere.eventType shouldBe EventType.SHOW.name
        premiere.typeIsFallback shouldBe false
        premiere.ticketUrl shouldBe "https://sophiensaele.reservix.de/p/reservix/group/559893"
        premiere.free shouldBe false
        premiere.artists.shouldBeEmpty()
    }

    @Test
    fun `types a talk as a reading and a meet-up as other, both free`() {
        val talk = events.first { it.title.startsWith("Burnout Appreciation Day") }
        talk.eventType shouldBe EventType.READING.name
        talk.free shouldBe true
        talk.ticketUrl shouldBe null

        events.first { it.title == "Simone Dede Ayivi: Schwarze Kantine" }.eventType shouldBe EventType.OTHER.name
    }

    @Test
    fun `names where a walk starts as its room`() {
        events.filter { it.title.contains("TRUST ME BB WALK WITH ME") }.map { it.room }.toSet() shouldBe setOf("Kantine Sophiensæle")
        events.map { it.room }.toSet() shouldContainExactlyInAnyOrder
            setOf("Kantine", "Hochzeitssaal", "Festsaal", "Sophiensæle Küche / Kitchen", "Kantine Sophiensæle")
    }

    @Test
    fun `skips a warm-up, which the audience takes part in (events 22503 and 22504)`() {
        val row = fixtureDocument("sophiensaele/sophiensaele-home.html", baseUrl)
        row.select("span, a").filter { it.ownText().trim() == "Diskurs" }.forEach { it.text("Warm-up") }

        val left = SophiensaeleProgrammScraper().scrape(row, baseUrl)
        left.size shouldBe events.size - events.count { it.eventType == EventType.READING.name }
    }
}
