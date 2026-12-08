package de.norm.events.genretag

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The stored raw genre text that the genre cleanup judged, and beside each one a real genre the rule keeps. */
class GenreCleanupRulesTest {
    @Test
    fun `a star, a place, a line-up format and a mood are no genre`() {
        normalizeGenre("Lady Gaga, Pitbull & Ariana Grande").shouldContainExactly()
        normalizeGenre("punkrock, Potsdam").shouldContainExactly("Punk")
        normalizeGenre("acoustic jazz, piano trio").shouldContainExactlyInAnyOrder("Jazz")
        normalizeGenre("Mixed Chill, Relax House").shouldContainExactly("House")
    }

    @Test
    fun `a second spelling or a one-off compound lands on the tag it names`() {
        normalizeGenre("NDH") shouldBe normalizeGenre("Neue Deutsche Härte")
        normalizeGenre("NDH, Industrial") shouldContain "Neue Deutsche Härte"
        normalizeGenre("Alltime Favorites, Disco Classics") shouldBe normalizeGenre("Charts, Disco Classics")
        normalizeGenre("Pop Anthems, Movie Anthems").shouldContainExactlyInAnyOrder(*normalizeGenre("Pop Anthems, Charts").toTypedArray())
        normalizeGenre("Cartoon Hits").shouldContainExactly("Charts")
        normalizeGenre("post-punk/london, alt-indie").shouldContainExactlyInAnyOrder("Post-Punk", "Indie")
    }

    @Test
    fun `Top40 is one more spelling of Charts`() {
        normalizeGenre("Dance classics, Hip-hop, House, Top 40") shouldContain "Charts"
        normalizeGenre("Top40") shouldBe listOf("Charts")
    }

    @Test
    fun `Garage is UK garage beside an electronic tag and garage rock otherwise`() {
        normalizeGenre("Dubstep, Bass, Garage").shouldContainExactlyInAnyOrder("Dubstep", "Bass", "UK Garage")
        normalizeGenre("garage/punk").shouldContainExactlyInAnyOrder("Garage-Rock", "Punk")
        normalizeGenre("BluesRock, Garage") shouldContain "Garage-Rock"
        normalizeGenre("UKG") shouldBe listOf("UK Garage")
    }

    @Test
    fun `Crossover beside jazz goes, and alone stays crossover thrash`() {
        normalizeGenre("Jazz, Crossover").shouldContainExactly("Jazz")
        normalizeGenre("Crossover").shouldContainExactly("Crossover")
    }

    @Test
    fun `rock chanson files under rock`() {
        genreFamily("rockchanson") shouldBe GenreFamily.ROCK
    }
}
