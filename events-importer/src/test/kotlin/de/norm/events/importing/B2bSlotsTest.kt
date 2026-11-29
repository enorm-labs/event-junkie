package de.norm.events.importing

import de.norm.events.event.EventArtistEntity
import de.norm.events.event.pairedSlots
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** The `b2b` slots the import boundary numbers and stores (#5745). */
class B2bSlotsTest {
    private fun slots(vararg artists: ScrapedArtist): List<Pair<String, Int?>> =
        strippedArtists(
            ScrapedEvent(
                title = "A night",
                eventType = "CONCERT",
                eventDate = LocalDate.of(2026, 12, 1),
                sourceUrl = "https://example.de/night",
                sourceId = "example:night",
                artists = artists.toList()
            )
        ).map { it.name to it.slot }

    private fun stored(vararg slots: Pair<Int?, String?>): List<Int?> =
        pairedSlots(slots.mapIndexed { index, (slot, stage) -> EventArtistEntity(eventId = 1, artistId = index.toLong(), slot = slot, stage = stage) })
            .map { it.slot }

    @Test
    fun `numbers each b2b slot the boundary splits, in billing order`() {
        slots(ScrapedArtist("Anna b2b Berta"), ScrapedArtist("Cleo"), ScrapedArtist("Dora b2b Emil b2b Fritz")) shouldContainExactly
            listOf("Anna" to 1, "Berta" to 1, "Cleo" to null, "Dora" to 2, "Emil" to 2, "Fritz" to 2)
    }

    @Test
    fun `numbers a slot a scraper split itself`() {
        slots(ScrapedArtist("Anna"), ScrapedArtist("Berta", b2bWithPrevious = true), ScrapedArtist("Cleo")) shouldContainExactly
            listOf("Anna" to 1, "Berta" to 1, "Cleo" to null)
    }

    @Test
    fun `a dropped act between two slots does not join them`() {
        // The placeholder is dropped after the numbering, so Berta and Cleo keep their own slots.
        slots(ScrapedArtist("Anna b2b Berta"), ScrapedArtist("TBA"), ScrapedArtist("Cleo b2b Dora")) shouldContainExactly
            listOf("Anna" to 1, "Berta" to 1, "Cleo" to 2, "Dora" to 2)
    }

    @Test
    fun `a featured guest of a b2b DJ plays no b2b`() {
        slots(ScrapedArtist("Anna b2b Berta (feat. Cleo)")).map { it.first } shouldContainExactly listOf("Anna", "Berta", "Cleo")
        slots(ScrapedArtist("Anna b2b Berta (feat. Cleo)")).map { it.second } shouldContainExactly listOf(1, 1, null)
    }

    @Test
    fun `the same night takes the same numbers at every import`() {
        val night = arrayOf(ScrapedArtist("Anna b2b Berta"), ScrapedArtist("Cleo b2b Dora"))

        slots(*night) shouldBe slots(*night)
    }

    @Test
    fun `a stored slot pairs two or more acts on one stage`() {
        // A dropped half (`Anna b2b TBA`) leaves one act, and the slots left are numbered from 1 again.
        stored(1 to null, 2 to null, 2 to null) shouldContainExactly listOf(null, 1, 1)
        stored(1 to "Floor", 1 to "Garden") shouldContainExactly listOf(null, null)
        stored(null to null, 3 to "Floor", 3 to "Floor") shouldContainExactly listOf(null, 1, 1)
    }
}
