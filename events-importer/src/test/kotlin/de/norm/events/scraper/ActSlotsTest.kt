package de.norm.events.scraper

import de.norm.events.common.NameArbs
import de.norm.events.event.ArtistRole
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Exhaustive
import io.kotest.property.checkAll
import io.kotest.property.exhaustive.enum
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ActSlotsTest {
    private fun acts(
        slot: String,
        joins: SlotJoins = SlotJoins.B2B_AND_CONJUNCTIONS
    ): List<Pair<String, ArtistRole>> = parseActSlot(slot, joins, clean = { stripArtistSuffix(it) }).map { it.name to it.role }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "SERA (Live)",
            "SERA [LIVE]",
            "SERA live",
            "SERA LIVE Hybrid",
            "SERA (hybrid live)",
            "SERA live set",
            "SERA [live band]",
            "SERA *live",
            "SERA* Live"
        ]
    )
    fun `reads a closing live format`(billing: String) {
        hasLiveMark(billing) shouldBe true
    }

    @ParameterizedTest
    @ValueSource(strings = ["SERA", "Live", "(Live)", "SERA Live Visuals", "Olive", "Live Wire", "V. (Opera live)", "SERA [Livestream]"])
    fun `reads no live format in a name or another note`(billing: String) {
        hasLiveMark(billing) shouldBe false
    }

    @ParameterizedTest
    @ValueSource(strings = ["(live)", " [LIVE]", "live", "*live", "hybrid live"])
    fun `reads a note that is only a live mark`(note: String) {
        isOnlyLiveMark(note) shouldBe true
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "b2b", "(US)", "presents The Electrician (live)", "LIVE DEBUT", "Berta live"])
    fun `reads no live mark in another note`(note: String) {
        isOnlyLiveMark(note) shouldBe false
    }

    @Test
    fun `a mark that ends the slot covers all its acts and one inside it only its own`() {
        acts("Anna b2b Berta live", SlotJoins.B2B) shouldContainExactly listOf("Anna" to ArtistRole.LIVE, "Berta" to ArtistRole.LIVE)
        acts("Anna live b2b Berta", SlotJoins.B2B) shouldContainExactly listOf("Anna" to ArtistRole.LIVE, "Berta" to ArtistRole.DJ)
    }

    // #5745 — the DJs of one `b2b` slot stay a pair.
    @Test
    fun `marks the act a b2b joins to the act before, and no other join`() {
        val marks = { slot: String, joins: SlotJoins -> parseActSlot(slot, joins, clean = { it }).map { it.name to it.b2bWithPrevious } }

        marks("Anna b2b Berta b2b Cleo", SlotJoins.B2B) shouldContainExactly listOf("Anna" to false, "Berta" to true, "Cleo" to true)
        marks("Anna & Berta b2b Cleo", SlotJoins.B2B_AND_CONJUNCTIONS) shouldContainExactly listOf("Anna" to false, "Berta" to false, "Cleo" to true)
        marks("Upzet x Soniq", SlotJoins.B2B_AND_CROSS) shouldContainExactly listOf("Upzet" to false, "Soniq" to false)
        marks("Anna b2b Berta", SlotJoins.CONJUNCTIONS) shouldContainExactly listOf("Anna b2b Berta" to false)
    }

    @Test
    fun `marks a featured guest on the row of a lone act`() {
        val marks = { slot: String ->
            parseActSlot(slot, SlotJoins.B2B_AND_CONJUNCTIONS, clean = { it }).map { Triple(it.name, it.b2bWithPrevious, it.featuredWithPrevious) }
        }

        marks("Anna feat. Berta & Cleo") shouldContainExactly
            listOf(Triple("Anna", false, false), Triple("Berta", false, true), Triple("Cleo", false, true))
        marks("Anna b2b Berta feat. Cleo") shouldContainExactly
            listOf(Triple("Anna", false, false), Triple("Berta", true, false), Triple("Cleo", false, true))
        // Two acts before the marker: the line does not say whom the guest joins.
        marks("Anna & Bob feat. Cleo").map { it.third } shouldContainExactly listOf(false, false, false)
        marks("Anna feat. TBA") shouldContainExactly listOf(Triple("Anna", false, false))
    }

    @Test
    fun `marks a b2b only between the acts that stay`() {
        val marks = { slot: String -> parseActSlot(slot, SlotJoins.B2B, clean = { it }).map { it.name to it.b2bWithPrevious } }

        marks("TBA b2b Anna") shouldContainExactly listOf("Anna" to false)
        marks("Anna b2b TBA b2b Berta") shouldContainExactly listOf("Anna" to false, "Berta" to true)
    }

    @Test
    fun `splits only at the venue's joins`() {
        acts("Skulder & Mully", SlotJoins.B2B_AND_CROSS).map { it.first } shouldContainExactly listOf("Skulder & Mully")
        acts("Upzet x Soniq", SlotJoins.B2B_AND_CROSS).map { it.first } shouldContainExactly listOf("Upzet", "Soniq")
        acts("Upzet x Soniq", SlotJoins.NONE).map { it.first } shouldContainExactly listOf("Upzet x Soniq")
    }

    @Test
    fun `splits a featured guest and keeps Feat as part of a name`() {
        acts("Anna feat. Berta, Cleo & Dora [LIVE]") shouldContainExactly
            listOf("Anna" to ArtistRole.LIVE, "Berta" to ArtistRole.LIVE, "Cleo" to ArtistRole.LIVE, "Dora" to ArtistRole.LIVE)
        acts("Little Feat b2b Anna").map { it.first } shouldContainExactly listOf("Little Feat", "Anna")
        acts("Anna feat. Berta", SlotJoins.B2B).map { it.first } shouldContainExactly listOf("Anna feat. Berta")
    }

    @Test
    fun `bills no placeholder`() {
        acts("Special Guest [LIVE]").shouldBeEmpty()
    }

    @Test
    fun `bills no blank or refused act for any billing`() =
        runTest {
            checkAll(NameArbs.anyName, Exhaustive.enum<SlotJoins>()) { slot, joins ->
                parseActSlot(slot, joins) { it }.forEach { act ->
                    (act.name.isBlank() || isNonArtistName(act.name)) shouldBe false
                }
            }
        }

    @Test
    fun `b2bParts marks the first part after each b2b, and a further split keeps the mark on its first piece`() {
        b2bParts("A b2b B & C b2b D", ::splitSegmentOnConjunctions) shouldContainExactly
            listOf(SlotPart("A"), SlotPart("B", b2bWithPrevious = true), SlotPart("C"), SlotPart("D", b2bWithPrevious = true))
    }

    @Test
    fun `backToBackParts marks every part after the first`() {
        backToBackParts("A b2b B b2b C").map { it.b2bWithPrevious } shouldContainExactly listOf(false, true, true)
    }

    @Test
    fun `firstUnpaired clears the mark of a part whose partner was dropped`() {
        b2bParts("TBA b2b B b2b C").filterNot { isNonArtistName(it.text) }.firstUnpaired() shouldContainExactly
            listOf(SlotPart("B"), SlotPart("C", b2bWithPrevious = true))
    }
}
