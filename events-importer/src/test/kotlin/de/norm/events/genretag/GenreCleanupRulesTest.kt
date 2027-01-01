package de.norm.events.genretag

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.collections.shouldNotContainAnyOf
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

    @Test
    fun `a format, a mood, a place, a star or a lone decade is no genre`() {
        normalizeGenre("collage session").shouldBeEmpty()
        normalizeGenre("Live Hoerspiel").shouldBeEmpty()
        normalizeGenre("voice art, word art").shouldBeEmpty()
        normalizeGenre("clubbing").shouldBeEmpty()
        normalizeGenre("cover set!, weirdo mutant punk, synth-punk, disco, house") shouldNotContain "Cover Set!"
        normalizeGenre("Dub, Live-Looping, Bass").shouldContainExactlyInAnyOrder("Dub", "Bass")
        normalizeGenre("1930s & 40s Swing Band") shouldNotContain "1930s"
        normalizeGenre("Disco, House, Acid & Art") shouldNotContain "Art"
        normalizeGenre("house, community, celebration").shouldContainExactly("House")
        normalizeGenre("Eclectic, nostalgic, cozy, house music with disco moments.").shouldNotContainAnyOf("Eclectic", "Nostalgic", "Cozy")
        normalizeGenre("akustik-punk/düsseldorf") shouldNotContain "Düsseldorf"
        normalizeGenre("Jazz & Hendrix").shouldContainExactly("Jazz")
    }

    @Test
    fun `a stray word keeps the genre beside it`() {
        normalizeGenre("Art Rock") shouldContain "Rock"
        normalizeGenre("1930s Swing") shouldContain "Swing"
    }

    @Test
    fun `a spelling, a fragment or a one-off compound lands on the tag it names`() {
        normalizeGenre("Blackmetal, BlackmetalPunk").shouldContainExactly("Metal")
        normalizeGenre("Melodic-Black/Death-Metal").shouldContainExactly("Metal")
        normalizeGenre("Pop, Queer Anthems, Guilty Pleasures") shouldContain "Charts"
        normalizeGenre("Techno, Industial").shouldContainExactlyInAnyOrder("Techno", "Industrial")
        normalizeGenre("modern songwriting").shouldContainExactly("Singer-Songwriter")
        normalizeGenre("Jazz & Rockelementen").shouldContainExactlyInAnyOrder("Jazz", "Rock")
        normalizeGenre("Brasilein Jazz, Weltmusik") shouldContain "World Music"
        normalizeGenre("Modern Vocal Jazz, Weltmusik Brasil") shouldContain "World Music"
        normalizeGenre("Jazz, Fusion, freie Improvisation, Pop") shouldContain "Free Improvisation"
        normalizeGenre("queer-indie/punk-pop") shouldContain "Indie"
        normalizeGenre("queer-indie/punk-pop") shouldNotContain "Queer-Indie"
        normalizeGenre("70s Jazz-Fusio, Nu Jazz") shouldContain "Fusion"
    }

    @Test
    fun `the styles the second cleanup found get their family`() {
        genreFamily("oi") shouldBe GenreFamily.PUNK
        genreFamily("afrojazz") shouldBe GenreFamily.JAZZ_BLUES
        genreFamily("hard-bop") shouldBe GenreFamily.JAZZ_BLUES
        genreFamily("neo-bop") shouldBe GenreFamily.JAZZ_BLUES
        genreFamily("post-bop") shouldBe GenreFamily.JAZZ_BLUES
        genreFamily("klezmer") shouldBe GenreFamily.LATIN_WORLD
        genreFamily("qawwali") shouldBe GenreFamily.LATIN_WORLD
        genreFamily("rebetiko") shouldBe GenreFamily.LATIN_WORLD
        genreFamily("humppa") shouldBe GenreFamily.FOLK
        genreFamily("neofolk") shouldBe GenreFamily.FOLK
        genreFamily("french-touch") shouldBe GenreFamily.ELECTRONIC
        genreFamily("broken-beats") shouldBe GenreFamily.ELECTRONIC
        genreFamily("oldies") shouldBe GenreFamily.CHARTS
    }

    // Event 22584, and Liquidrom's "Indie Dance, Melodic Techno".
    @Test
    fun `keeps Indie Dance apart from Indie`() {
        assertSoftly {
            normalizeGenre("Melodic Techno, Indie Dance, House").shouldContainExactly("Techno", "Indie Dance", "House")
            normalizeGenre("Dark Indie-Dance").shouldContainExactly("Indie Dance")
            descriptionGenres("Indie dance and techno all night long") shouldBe listOf("Indie Dance", "Techno")
            normalizeGenre("Indie, Dance") shouldContain "Indie"
            genreFamily("indie-dance") shouldBe GenreFamily.ELECTRONIC
        }
    }
}
