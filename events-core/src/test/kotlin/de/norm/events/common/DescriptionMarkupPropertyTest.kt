package de.norm.events.common

import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/**
 * Properties of [DescriptionMarkup.withoutStrayMarkers] for any text of words and markers: `DescriptionMarkupTest` pins the
 * examples. The examples alone missed a marker that a removed one leaves stray (#6144). Typed `<Unit>`, as
 * `MoneyExtensionsPropertyTest` says why.
 */
class DescriptionMarkupPropertyTest {
    @Test
    fun `no stray marker is left`() =
        runBlocking<Unit> {
            checkAll(TEXT) { text ->
                DescriptionMarkup.strayMarkers(DescriptionMarkup.withoutStrayMarkers(text)) shouldBe 0
            }
        }

    @Test
    fun `only markers are removed`() =
        runBlocking<Unit> {
            checkAll(TEXT) { text ->
                DescriptionMarkup.withoutStrayMarkers(text).withoutMarkers() shouldBe text.withoutMarkers()
            }
        }

    @Test
    fun `a text with no stray marker comes back unchanged`() =
        runBlocking<Unit> {
            checkAll(TEXT) { text ->
                if (DescriptionMarkup.strayMarkers(text) == 0) DescriptionMarkup.withoutStrayMarkers(text) shouldBe text
            }
        }

    private fun String.withoutMarkers(): String = filterNot { it == '*' || it == '_' }

    private companion object {
        val ATOMS = listOf("Epica", "live", "a", " ", "**", "_", "*", ". ", "„", "“", "\n")
        val TEXT = Arb.list(Arb.element(ATOMS), 1..12).map { it.joinToString("") }
    }
}
