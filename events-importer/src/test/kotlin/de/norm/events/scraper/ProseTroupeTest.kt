package de.norm.events.scraper

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

class ProseTroupeTest {
    private fun names(text: String?) = troupeNamedIn(text).map { it.name }

    @Test
    fun `reads a list of three or more beside what the performers are`() {
        names("Erlebe die Comedians Jonas Imam, Falk Pyrczek und Ivan Thieme live auf der Bühne") shouldContainExactly
            listOf("Jonas Imam", "Falk Pyrczek", "Ivan Thieme")
        names("Die VIER Magier (MORITZ MUELLER, YANN YURO, ARI FIEDLER und ALFONSO RITUERTO...") shouldContainExactly
            listOf("MORITZ MUELLER", "YANN YURO", "ARI FIEDLER", "ALFONSO RITUERTO")
        names("Neue Tour! Lennart Hamann, Hannes Maaß, Anna Bartling und Hinnerk Köhn sind das Kernteam hinter dem Open Mic") shouldContainExactly
            listOf("Lennart Hamann", "Hannes Maaß", "Anna Bartling", "Hinnerk Köhn")
    }

    @Test
    fun `bills nobody from a list without such a word, or from a pair`() {
        names("Neu dabei sind Ami Warning, Kirsten Fuchs und Bov Bjerg").shouldBeEmpty()
        names("Die Comedians Jonas Imam und Ivan Thieme").shouldBeEmpty()
        names("Ein Mix aus Profi-Comedians und Newcomern").shouldBeEmpty()
        names(null).shouldBeEmpty()
    }
}
