package de.norm.events.genretag

import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

/** Every spelling of a two-word subgenre lands on one tag, never on its family tag. */
class GenreSubgenreSpellingTest {
    @Test
    fun `a two-word subgenre is one hyphenated tag in every spelling`() {
        listOf("Nu Disco", "NuDisco", "Nu-Disco", "nu disco").forEach { normalizeGenre(it).shouldContainExactly("Nu-Disco") }
        normalizeGenre("Electro Funk").shouldContainExactly("Electro-Funk")
        normalizeGenre("Soul Jazz").shouldContainExactly("Soul-Jazz")
        normalizeGenre("Acoustic Fusion").shouldContainExactly("Fusion")
        normalizeGenre("Disco").shouldContainExactly("Disco")
        normalizeGenre("Funk").shouldContainExactly("Funk")
        normalizeGenre("Soul").shouldContainExactly("Soul")
        normalizeGenre("Jazz").shouldContainExactly("Jazz")
    }

    @Test
    fun `a venue's one-off compound folds onto the genre it names`() {
        // Event 17685: `twist-twee-pop / jangle-indie` and `kraut-wave` were three tags of their own.
        normalizeGenre("twist-twee-pop / jangle-indie").shouldContainExactly("Indie")
        normalizeGenre("kraut-wave").shouldContainExactly("Wave")
    }
}
