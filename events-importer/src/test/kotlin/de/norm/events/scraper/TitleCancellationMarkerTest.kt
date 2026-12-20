package de.norm.events.scraper

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** The `fällt aus` and `entfällt` of [stripTitleStatusMarker], and the row they leave. */
class TitleCancellationMarkerTest {
    @Test
    fun `stripTitleStatusMarker removes a fällt aus or entfällt that a separator parts from the name`() {
        // ufaFabrik (#6987): events 5247 and 10744.
        val long = "The Long Night of Jazz Fusion with the Jeff Lorber Fusion and Friends from Los Angeles, Berlin and Elsewhere"
        mapOf(
            "Samba Made in Berlin - Fällt aus!" to "Samba Made in Berlin",
            "Fällt leider aus! - Jane Mumford" to "Jane Mumford",
            "Jane Mumford – faellt leider aus" to "Jane Mumford",
            "Faellt aus: Jane Mumford" to "Jane Mumford",
            "FÄLLT AUS | Jane Mumford" to "Jane Mumford",
            "Jane Mumford | Entfällt!" to "Jane Mumford",
            "Entfaellt - Jane Mumford" to "Jane Mumford",
            "Jane Mumford: entfaellt" to "Jane Mumford",
            "(Fällt aus!) Jane Mumford" to "Jane Mumford",
            "[entfällt] Jane Mumford" to "Jane Mumford",
            "Jane Mumford (fällt leider aus)" to "Jane Mumford",
            "Jane Mumford [FÄLLT AUS!]" to "Jane Mumford",
            "Jane Mumford -fällt aus-" to "Jane Mumford",
            "Jane Mumford - Solo - Fällt aus!" to "Jane Mumford - Solo",
            "Fällt aus! - $long" to long,
            "$long - Fällt leider aus!" to long
        ).forEach { (title, name) ->
            withClue(title) {
                stripTitleStatusMarker(title) shouldBe name
                parseTitleStatus(title) shouldBe "CANCELLED"
            }
        }
    }

    @Test
    fun `stripTitleStatusMarker keeps a fällt aus that no separator parts from the name, or that is the whole title`() {
        listOf(
            "Das Konzert von Jane Mumford fällt leider aus!",
            "Jane Mumford entfällt",
            "Fällt aus der Reihe - Ein Abend",
            "Entfällt heute Jane Mumford",
            "Jane Mumford - Fällt aus! - Solo",
            "Wenn der Strom ausfällt - Ein Abend",
            "Fällt aus!",
            "(entfällt)",
            "Fällt leider aus! -"
        ).forEach { title -> withClue(title) { stripTitleStatusMarker(title) shouldBe title } }
    }

    @Test
    fun `toEventEntity stores a cancelled show under the name and slug it was announced with`() {
        val announced = entityTitled("Jane Mumford")
        listOf("Fällt leider aus! - Jane Mumford", "Jane Mumford - Fällt aus!", "Jane Mumford (entfällt)").forEach { title ->
            withClue(title) {
                val cancelled = entityTitled(title)
                cancelled.status shouldBe "CANCELLED"
                cancelled.title shouldBe "Jane Mumford"
                cancelled.slug shouldBe announced.slug
            }
        }
    }

    @Test
    fun `toEventEntity keeps the sentence that is the notice as the title of a cancelled show`() {
        val sentence = "Da Konzert von Scarfold und Los Mierda faellt leider aus!"
        val entity = entityTitled(sentence)
        entity.status shouldBe "CANCELLED"
        entity.title shouldBe sentence
    }

    private fun entityTitled(title: String) =
        ScrapedEvent(title = title, eventDate = LocalDate.of(2026, 12, 30), sourceUrl = "https://example.org/1", sourceId = "ufa_fabrik:1")
            .toEventEntity(venueId = 1, venueSlug = "ufafabrik", eventSourceId = 1)
}
