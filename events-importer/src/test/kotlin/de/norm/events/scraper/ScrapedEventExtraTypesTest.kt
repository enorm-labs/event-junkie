package de.norm.events.scraper

import de.norm.events.event.EventType
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** The extra types [ScrapedEvent.toEventEntity] stores: a source adds one and never removes one (#6982). */
class ScrapedEventExtraTypesTest {
    private fun stored(
        type: String,
        fromSource: Set<EventType> = emptySet(),
        before: List<String> = emptyList()
    ): List<String> {
        val scraped =
            ScrapedEvent(
                title = "The Adicts",
                eventType = type,
                extraEventTypes = fromSource,
                eventDate = LocalDate.of(2027, 1, 16),
                sourceId = "schokoladen:e20270116",
                sourceUrl = "https://www.schokoladen-mitte.de/#e20270116"
            )
        val existing = scraped.copy(eventType = "CONCERT").toEventEntity(1L, "schokoladen", 1L).copy(id = 1L, extraEventTypes = before)
        return scraped.toEventEntity(1L, "schokoladen", 1L, existing).extraEventTypes
    }

    @Test
    fun `the source's types join the stored ones, each once and in type order`() {
        assertSoftly {
            stored("CONCERT") shouldBe emptyList()
            stored("CONCERT", setOf(EventType.PARTY)) shouldBe listOf("PARTY")
            stored("CONCERT", setOf(EventType.PARTY), listOf("PARTY")) shouldBe listOf("PARTY")
            stored("CONCERT", setOf(EventType.PARTY), listOf("COMEDY")) shouldBe
                EventType.entries.filter { it == EventType.PARTY || it == EventType.COMEDY }.map { it.name }
        }
    }

    @Test
    fun `a source that names no extra type removes none`() {
        stored("CONCERT", before = listOf("PARTY")) shouldBe listOf("PARTY")
    }

    @Test
    fun `the event's own type is never an extra, also when it became one of them`() {
        stored("PARTY", before = listOf("PARTY", "COMEDY")) shouldBe listOf("COMEDY")
        stored("PARTY", setOf(EventType.PARTY)) shouldBe emptyList()
    }
}
