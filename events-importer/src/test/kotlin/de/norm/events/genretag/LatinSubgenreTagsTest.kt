package de.norm.events.genretag

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Cumbia and Salsa are subgenre tags in the Latin family; the other Latin-dance styles still fold onto Latin (#6219). */
class LatinSubgenreTagsTest {
    @Test
    fun `cumbia and salsa keep their own tag in every spelling`() {
        listOf("Cumbia", "cumbia", "CUMBIA").forEach { normalizeGenre(it).shouldContainExactly("Cumbia") }
        listOf("Salsa", "salsa", "SALSA").forEach { normalizeGenre(it).shouldContainExactly("Salsa") }
        normalizeGenre("Psychedelic Cumbia").shouldContainExactly("Cumbia")
        normalizeGenre("Salsa, Cumbia, Funk Latino, Jazz, HipHop") shouldBe listOf("Salsa", "Cumbia", "Funk", "Jazz", "Hip Hop")
    }

    @Test
    fun `a night that bills cumbia or salsa beside another Latin style keeps Latin too`() {
        normalizeGenre("Salsa, Merengue, Bachata").shouldContainExactly("Salsa", "Latin")
        normalizeGenre("Cumbia & Reggaeton").shouldContainExactly("Cumbia", "Latin")
    }

    @Test
    fun `bachata and reggaeton stay folded onto Latin`() {
        normalizeGenre("Bachata").shouldContainExactly("Latin")
        normalizeGenre("Reggaeton, Latin-Pop").shouldContainExactly("Latin")
    }

    @Test
    fun `both tags sit in the Latin family, so the Latin filter still finds them`() {
        genreFamily("cumbia") shouldBe GenreFamily.LATIN_WORLD
        genreFamily("salsa") shouldBe GenreFamily.LATIN_WORLD
        genreFamily("latin") shouldBe GenreFamily.LATIN_WORLD
    }

    @Test
    fun `Wikidata's cumbia and salsa items give the subgenre tags`() {
        WIKIDATA_GENRES["Q723418"] shouldBe "Cumbia"
        WIKIDATA_GENRES["Q7171184"] shouldBe "Cumbia"
        WIKIDATA_GENRES["Q208239"] shouldBe "Salsa"
        WIKIDATA_GENRES["Q202930"] shouldBe "Latin"
    }
}
