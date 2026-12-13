package de.norm.events.genretag

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

/** Tags a visitor reported as unnormalised, each folded onto a real subgenre or dropped. */
class ReportedGenreTagsTest {
    @Test
    fun `Schokoladen's reported tags fold onto real subgenres, and a band's coinage goes (events 17090, 17091)`() {
        normalizeGenre("Akustik JazzPunk").shouldContainExactly("Jazz-Punk")
        normalizeGenre("Jazzpunk").shouldContainExactly("Jazz-Punk")
        normalizeGenre("Noisy Jazz-Punk").shouldContainExactly("Jazz-Punk")
        normalizeGenre("Post-HC/Robocore/Stoner/Doppelcore/Math").shouldContainExactly("Post-Hardcore", "Stoner-Rock", "Math-Rock")
        normalizeGenre("Stoner Duo").shouldContainExactly("Stoner-Rock")
        nonGenreTokens("Robocore, Doppelcore").shouldBeEmpty()
    }

    @Test
    fun `Privatclub's anime openings are no style (event 17799)`() {
        normalizeGenre("J-Pop, K-Pop, Anime-Intros, J-Rave").shouldContainExactly("J-Pop", "K-Pop", "J-Rave")
        nonGenreTokens("Anime-Intros").shouldBeEmpty()
    }
}
