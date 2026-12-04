package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import java.time.LocalDate

/** `GET /events/{slug}`: the stored Markdown subset goes out in its own fields, and the plain ones stay plain text (#5857). */
class EventFormattedDescriptionTest : BaseControllerTest() {
    private val day: LocalDate = LocalDate.now(BERLIN).plusDays(5)

    @Test
    fun `sends the plain text beside the formatted text, in both languages`(): Unit =
        runBlocking {
            val id = insertEvent(insertVenue("Berghain", "berghain"), "Life From Earth", "life-from-earth", day)
            describe(
                id,
                description = "## Heute\n\n_Life From Earth_ mit **Kavari**.",
                descriptionAlt = "## Tonight\n\n_Life From Earth_ with **Kavari**."
            )

            webTestClient
                .get()
                .uri("/events/life-from-earth")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.description")
                .isEqualTo("Heute\n\nLife From Earth mit Kavari.")
                .jsonPath("$.descriptionFormatted")
                .isEqualTo("## Heute\n\n_Life From Earth_ mit **Kavari**.")
                .jsonPath("$.descriptionAlt")
                .isEqualTo("Tonight\n\nLife From Earth with Kavari.")
                .jsonPath("$.descriptionAltFormatted")
                .isEqualTo("## Tonight\n\n_Life From Earth_ with **Kavari**.")
        }

    @Test
    fun `sends the same text twice when the venue marks up nothing`(): Unit =
        runBlocking {
            val id = insertEvent(insertVenue("Lido", "lido"), "Plain", "plain", day)
            describe(id, description = "A plain night, file_name and all.", descriptionAlt = null)

            webTestClient
                .get()
                .uri("/events/plain")
                .exchange()
                .expectBody()
                .jsonPath("$.description")
                .isEqualTo("A plain night, file_name and all.")
                .jsonPath("$.descriptionFormatted")
                .isEqualTo("A plain night, file_name and all.")
                .jsonPath("$.descriptionAltFormatted")
                .doesNotExist()
        }

    private suspend fun describe(
        id: Long,
        description: String,
        descriptionAlt: String?
    ) {
        databaseClient
            .sql(
                "UPDATE events.event SET description = :description, description_language = 'de', description_alt = :alt, " +
                    "description_alt_language = :altLanguage, description_alt_origin = :altOrigin WHERE id = :id"
            ).bind("description", description)
            .bind("id", id)
            .let { spec ->
                if (descriptionAlt == null) {
                    spec.bindNull("alt", String::class.java).bindNull("altLanguage", String::class.java).bindNull("altOrigin", String::class.java)
                } else {
                    spec.bind("alt", descriptionAlt).bind("altLanguage", "en").bind("altOrigin", "MACHINE")
                }
            }.await()
    }
}
