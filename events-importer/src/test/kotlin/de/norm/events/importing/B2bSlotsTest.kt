package de.norm.events.importing

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventArtistEntity
import de.norm.events.event.SlotJoin
import de.norm.events.event.pairedSlots
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** The `b2b` and `feat.` slots the import boundary numbers and stores (#5745, #5751). */
class B2bSlotsTest {
    private fun slots(vararg artists: ScrapedArtist): List<Pair<String, Int?>> = billed(*artists).map { it.name to it.slot }

    private fun joins(vararg artists: ScrapedArtist): List<Triple<String, Int?, SlotJoin?>> = billed(*artists).map { Triple(it.name, it.slot, it.slotJoin) }

    private fun billed(vararg artists: ScrapedArtist): List<ScrapedArtist> =
        strippedArtists(
            ScrapedEvent(
                title = "A night",
                eventType = "CONCERT",
                eventDate = LocalDate.of(2026, 12, 1),
                sourceUrl = "https://example.de/night",
                sourceId = "example:night",
                artists = artists.toList()
            )
        )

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
    fun `a featured guest shares its act's slot and keeps its guest role`() {
        joins(ScrapedArtist("Anna (feat. Berta)"), ScrapedArtist("Cleo b2b Dora")) shouldContainExactly
            listOf(
                Triple("Anna", 1, SlotJoin.FEAT),
                Triple("Berta", 1, SlotJoin.FEAT),
                Triple("Cleo", 2, SlotJoin.B2B),
                Triple("Dora", 2, SlotJoin.B2B)
            )
        billed(ScrapedArtist("Anna (feat. Berta)")).map { it.role } shouldContainExactly listOf(ArtistRole.HEADLINER, ArtistRole.GUEST)
    }

    @Test
    fun `an added act takes no slot`() {
        joins(ScrapedArtist("Warhammer (+ Corrode)")) shouldContainExactly listOf(Triple("Warhammer", null, null), Triple("Corrode", null, null))
    }

    @Test
    fun `a slot keeps one join, so an act joined another way plays alone`() {
        joins(ScrapedArtist("Anna (feat. Berta)"), ScrapedArtist("Cleo", b2bWithPrevious = true)) shouldContainExactly
            listOf(Triple("Anna", 1, SlotJoin.FEAT), Triple("Berta", 1, SlotJoin.FEAT), Triple("Cleo", null, null))
    }

    @Test
    fun `every guest of one act shares the slot`() {
        joins(ScrapedArtist("Anna"), ScrapedArtist("Berta", featuredWithPrevious = true), ScrapedArtist("Cleo", featuredWithPrevious = true))
            .map { it.second } shouldContainExactly listOf(1, 1, 1)
    }

    @Test
    fun `a stored slot takes one join, and loses it with the slot`() {
        val rows =
            listOf(
                EventArtistEntity(eventId = 1, artistId = 1, slot = 1, slotJoin = "FEAT"),
                EventArtistEntity(eventId = 1, artistId = 2, slot = 1),
                EventArtistEntity(eventId = 1, artistId = 3, slot = 2),
                EventArtistEntity(eventId = 1, artistId = 4, slot = 2),
                EventArtistEntity(eventId = 1, artistId = 5, slot = 3, slotJoin = "FEAT")
            )

        pairedSlots(rows).map { it.slot to it.slotJoin } shouldContainExactly
            listOf(1 to "FEAT", 1 to "FEAT", 2 to "B2B", 2 to "B2B", null to null)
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
