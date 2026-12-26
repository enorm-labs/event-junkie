package de.norm.events.scraper

import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

// A title billed as its act, with no line-up beside it, loses what is not the act (#7377).
class TitleBilledActTest {
    private fun acts(
        title: String,
        description: String? = null
    ) = headlinersFromTitle(title, description = description).map { it.name }

    private fun assertActs(cases: Map<String, List<String>>) =
        assertSoftly {
            cases.forEach { (title, expected) -> withClue(title) { acts(title) shouldContainExactly expected } }
        }

    @Test
    fun `a show subtitle after a spaced dash goes when the tail names a format`() {
        assertActs(
            mapOf(
                "Mortimer – A live Acoustic Experience" to listOf("Mortimer"),
                "Alt-J - The Album Experience" to listOf("Alt-J")
            )
        )
    }

    @Test
    fun `a person's name before a dash bills alone when the description names that person`() {
        val copy = "In der Mitte von Yorick Thiedes zweitem Programm \"Polygon\" gibt es eine Pause!"
        acts("Yorick Thiede - Polygon", copy) shouldContainExactly listOf("Yorick Thiede")
        acts("Yorick Thiede - Polygon") shouldContainExactly listOf("Yorick Thiede - Polygon")
        acts("Sinem - Hatun", "Sinem singt Hatun.") shouldContainExactly listOf("Sinem - Hatun")
    }

    @Test
    fun `a dashed name stays whole when neither side says it is a show`() {
        assertActs(
            mapOf(
                "Sinem - Hatun" to listOf("Sinem - Hatun"),
                "DZ - DEATHRAY" to listOf("DZ - DEATHRAY"),
                "1017 - Colin Stetson" to listOf("1017 - Colin Stetson")
            )
        )
    }

    @Test
    fun `an unnamed company of guests goes, friends who play and a duo stay`() {
        assertActs(
            mapOf(
                "Derya Yıldırım & Guests" to listOf("Derya Yıldırım"),
                "Derya Yıldırım & Special Guests" to listOf("Derya Yıldırım"),
                "Taylor & Friends" to listOf("Taylor & Friends"),
                "Simon & Garfunkel" to listOf("Simon & Garfunkel"),
                "Talk Talk" to listOf("Talk Talk")
            )
        )
    }

    @Test
    fun `a quoted tour name without a dash goes, a quoted band name stays`() {
        assertActs(
            mapOf(
                "Vulvarine \"COSMIC COVEN TOUR 2027\"" to listOf("Vulvarine"),
                "Vulvarine \"Cosmic Coven 2027\"" to listOf("Vulvarine"),
                "Rolling Stones Tribute Band \"Dirty Work\"" to listOf("Rolling Stones Tribute Band \"Dirty Work\""),
                "Voodoo Jürgens und die \"Ansa Panier\"" to listOf("Voodoo Jürgens und die \"Ansa Panier\"")
            )
        )
    }

    @Test
    fun `a bracketed genre note goes, closed or cut off`() {
        assertActs(
            mapOf(
                "DARKWAYS (Dark Wave Es)" to listOf("DARKWAYS"),
                "DARKWAYS (Dark Wave)" to listOf("DARKWAYS"),
                "Sickboyrari (Black Kray)" to listOf("Sickboyrari (Black Kray)")
            )
        )
    }

    @Test
    fun `a premiere frame around the act goes`() {
        assertActs(mapOf("Premiere von Queen Amber im ART Stalker" to listOf("Queen Amber")))
    }

    @Test
    fun `a talk format before a colon bills nobody`() {
        acts("Talk im Festsaal: Wetten auf 2027").shouldBeEmpty()
    }
}
