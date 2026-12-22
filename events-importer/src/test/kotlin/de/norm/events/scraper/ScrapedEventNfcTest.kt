package de.norm.events.scraper

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * [ScrapedEvent.toEventEntity] composes the stored text to NFC. The Schaubühne writes `ü` as `u` and U+0308, which a typed
 * `Stück` (U+00FC) does not equal (#7219).
 */
class ScrapedEventNfcTest {
    private fun scraped(
        title: String = "Stu\u0308ck",
        subtitle: String? = null,
        description: String? = null,
        descriptionAlt: String? = null
    ) = ScrapedEvent(
        title = title,
        subtitle = subtitle,
        description = description,
        descriptionAlt = descriptionAlt,
        eventDate = LocalDate.of(2027, 2, 6),
        sourceId = "schaubuehne:1",
        sourceUrl = "https://www.schaubuehne.de/1"
    )

    private fun ScrapedEvent.stored() = toEventEntity(venueId = 1L, venueSlug = "schaubuehne", eventSourceId = 1L)

    @Test
    fun `the title is composed`() {
        scraped().stored().title shouldBe "Stück"
        scraped().storedTitle() shouldBe "Stück"
    }

    @Test
    fun `the subtitle is composed`() {
        scraped(subtitle = "Deutschsprachige Erstauffu\u0308hrung").stored().subtitle shouldBe "Deutschsprachige Erstaufführung"
    }

    @Test
    fun `both descriptions are composed`() {
        val entity = scraped(description = GERMAN_DECOMPOSED, descriptionAlt = ENGLISH_DECOMPOSED).stored()

        entity.description shouldBe GERMAN
        entity.descriptionAlt shouldBe ENGLISH
    }

    @Test
    fun `composed text is stored unchanged`() {
        val entity = scraped(title = "Stück", description = GERMAN, descriptionAlt = ENGLISH).stored()

        entity.title shouldBe "Stück"
        entity.description shouldBe GERMAN
        entity.descriptionAlt shouldBe ENGLISH
    }

    private companion object {
        const val GERMAN = "Ein Stück von Molière, in einer Übersetzung für die Schaubühne, mit Musik und Gesang aus drei Jahrhunderten."
        const val ENGLISH = "A play by Molière, in a new translation for the Schaubühne, with music and song from three centuries."
        val GERMAN_DECOMPOSED = GERMAN.replace("ü", "u\u0308").replace("è", "e\u0300").replace("Ü", "U\u0308")
        val ENGLISH_DECOMPOSED = ENGLISH.replace("ü", "u\u0308").replace("è", "e\u0300")
    }
}
