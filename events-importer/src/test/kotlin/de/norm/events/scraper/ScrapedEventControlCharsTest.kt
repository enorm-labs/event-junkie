package de.norm.events.scraper

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The control characters [ScrapedEvent.toEventEntity] removes from the stored text. Zitadelle pasted a U+0002 from a PDF
 * into a word (#6338). It goes, and is not guessed back into a hyphen.
 */
class ScrapedEventControlCharsTest {
    private fun stored(
        description: String?,
        descriptionAlt: String? = null
    ) = ScrapedEvent(
        title = "The Chemical Brothers",
        description = description,
        descriptionAlt = descriptionAlt,
        eventDate = LocalDate.of(2027, 8, 6),
        sourceId = "zitadelle:1",
        sourceUrl = "https://www.zitadelle-konzerte.de/1"
    ).toEventEntity(venueId = 1L, venueSlug = "zitadelle", eventSourceId = 1L)

    @Test
    fun `a control character inside a word is removed from the description`() {
        stored("keinen größeren Live\u0002Dance-Act").description shouldBe "keinen größeren LiveDance-Act"
    }

    @Test
    fun `the line breaks and tabs of the description stay`() {
        val text = "Erster Absatz\tmit Tab\n\nZweiter Absatz"

        stored(text).description shouldBe text
    }

    @Test
    fun `a control character is removed from the venue's second language too`() {
        val entity = stored(GERMAN.replace("Kurkapelle", "Kur\u0002kapelle"), ENGLISH.replace("Spa Band", "Spa\u001F Band"))

        entity.description shouldBe GERMAN
        entity.descriptionAlt shouldBe ENGLISH
    }

    @Test
    fun `no description stays none`() {
        stored(null).description.shouldBeNull()
    }

    private companion object {
        const val GERMAN =
            "Die Bolschewistische Kurkapelle wurde 1986 in Ost-Berlin als Teil der politischen Untergrundszene " +
                "gegründet, wenige Jahre vor dem Fall der Berliner Mauer."
        const val ENGLISH =
            "The Bolshevik Spa Band was founded in East Berlin in 1986 as part of the political underground, " +
                "a few years before the fall of the Berlin Wall."
    }
}
