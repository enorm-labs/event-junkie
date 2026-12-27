package de.norm.events.scraper

import de.norm.events.event.EventEntity
import de.norm.events.importing.withGapsFromStored
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate

/**
 * The placeholder [ScrapedEvent.toEventEntity] does not store as a description: Galiläakirche's and Kreuzwerk's `TBA`, SO36's `-` (#7430).
 */
class PlaceholderDescriptionTest {
    @ParameterizedTest
    @ValueSource(
        strings = [
            "TBA", "tba", "TBC", "TBD", "tbd", "t.b.a.", "T.B.A.", "t.b.a", "+TBA", "+ TBA", "& TBA", "&TBA", " TBA \n",
            "-", "--", "…", "...", "– – –", "_____", "•", "-\n\n-"
        ]
    )
    fun `a placeholder is no description`(text: String) {
        isPlaceholderDescription(text) shouldBe true
        entity(text).description.shouldBeNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["Line-up TBA, doors 23:00", "NYE!", "TBA b2b TBA", "Special guest: TBA", "A", "1.", "TBAs", "DJ TBD"])
    fun `a text that holds more than a placeholder stays`(text: String) {
        isPlaceholderDescription(text) shouldBe false
        entity(text).description shouldBe text
    }

    @Test
    fun `a blank text is no placeholder`() {
        isPlaceholderDescription("") shouldBe false
        isPlaceholderDescription("  \n ") shouldBe false
    }

    @Test
    fun `the venue's second language is cleared on its own`() {
        val stored = entity(GERMAN, descriptionAlt = "TBA")

        stored.description shouldBe GERMAN
        stored.descriptionAlt.shouldBeNull()
    }

    @Test
    fun `a placeholder left after the contact details and the edge rules are cut is no description`() {
        entity("TBA\n\n-----\ninfo@example.de").description.shouldBeNull()
    }

    @Test
    fun `the next import replaces a stored placeholder with no description`() {
        val stored = entity("TBA").copy(id = 7L, description = "TBA")

        entity("TBA", existing = stored).description.shouldBeNull()
        scraped(null).toEventEntity(venueId = 1L, venueSlug = "galilaakirche", eventSourceId = 1L, existing = stored).description.shouldBeNull()
    }

    @Test
    fun `a stored placeholder the detail page owns is not kept when the page yields nothing`() {
        val stored = entity("TBA").copy(id = 7L, description = "TBA")
        val failedPage = scraped(null).copy(detailUnavailable = true, detailPageOwns = setOf(ScrapedField.DESCRIPTION))

        val kept = failedPage.withGapsFromStored(stored)

        kept.description shouldBe "TBA"
        kept.toEventEntity(venueId = 1L, venueSlug = "galilaakirche", eventSourceId = 1L, existing = stored).description.shouldBeNull()
    }

    private fun scraped(
        description: String?,
        descriptionAlt: String? = null
    ) = ScrapedEvent(
        title = "Istanbulied",
        description = description,
        descriptionAlt = descriptionAlt,
        eventDate = LocalDate.of(2027, 2, 27),
        sourceId = "galilaakirche:istanbulied",
        sourceUrl = "https://galilaea-kirche.de/event/istanbulied/"
    )

    private fun entity(
        description: String?,
        descriptionAlt: String? = null,
        existing: EventEntity? = null
    ) = scraped(description, descriptionAlt).toEventEntity(venueId = 1L, venueSlug = "galilaakirche", eventSourceId = 1L, existing = existing)

    private companion object {
        const val GERMAN =
            "Die Bolschewistische Kurkapelle wurde 1986 in Ost-Berlin als Teil der politischen Untergrundszene " +
                "gegründet, wenige Jahre vor dem Fall der Berliner Mauer."
    }
}
