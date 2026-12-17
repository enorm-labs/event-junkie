package de.norm.events.genretag

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [normalizeGenre] on the labels one venue writes into its genre field, named by venue. */
class VenueGenreLabelsTest {
    @Test
    fun `reads Drugstore's glued styles as the styles they are`() {
        // Events 10664 to 10667.
        normalizeGenre("Psych Doom, Blackened Doom, Fuzzed out PsychDoom") shouldBe listOf("Psych Doom", "Blackened Doom")
        normalizeGenre("BlackMetal, Antifascist BlackMetal, Oldschool DeathMetal") shouldBe listOf("Metal")
        normalizeGenre("Experimental Black Gaze, Post BlackMetal, Dungeon Synth / Noise") shouldBe listOf("Metal", "Dungeon Synth", "Noise")
    }

    @Test
    fun `reads Köpi's glued thrash metal as Metal, as the spaced form reads`() {
        // Event 18891.
        normalizeGenre("BlackthrashMetal, ThrashMetal") shouldBe listOf("Metal")
        normalizeGenre("Thrash Metal") shouldBe listOf("Metal")
    }

    @Test
    fun `Schokoladen's short forms land on the tags the filter knows`() {
        normalizeGenre("psych/alt-rock/indie-folk").shouldContainExactly("Psychedelic", "Rock", "Indie-Folk")
        normalizeGenre("jangle-pop/indie-rock").shouldContainExactly("Indie")
        // Event 14988: the band's own "Post-Noir" is no genre, and the psychedelic post-rock is Post-rock.
        normalizeGenre("Doom/Sludge/Post-Noir, Psychedelic Post-Rock").shouldContainExactly("Doom", "Sludge", "Post-Rock")
        nonGenreTokens("Doom/Sludge/Post-Noir").shouldBeEmpty()
    }

    @Test
    fun `Gretchen audience and theme labels are dropped`() {
        // Audience/theme/series labels Gretchen drops into the genre field, split on
        // "//" and "," — the real genres survive, the labels do not.
        normalizeGenre("FLINTA*// Pop, HipHop, House")
            .shouldContainExactly("Pop", "Hip Hop", "House")
        normalizeGenre("Männerparty // Fetish").shouldBeEmpty()
        normalizeGenre("Berbenautika, Cumbia, Breaks, HipHop")
            .shouldContainExactly("Cumbia", "Breakbeat", "Hip Hop")
    }

    @Test
    fun `Wild at Heart freeform style labels are normalized or dropped`() {
        // Idiosyncratic style labels from the retro concerts.php page.
        normalizeGenre("Ska/Reggea/Beat").shouldContainExactly("Ska", "Reggae", "Beat") // typo folded
        normalizeGenre("Kick Ass / Rock").shouldContainExactly("Rock") // non-genre dropped
        normalizeGenre("Kick-Ass-Rock").shouldContainExactly("Rock") // event 14938
        normalizeGenre("Hoochie Coochie Trashabilly").shouldContainExactly("Trashabilly") // event 14941
        normalizeGenre("Singer-Songwriter").shouldContainExactly("Singer-Songwriter")
        normalizeGenre("StonerPsychedelicMetal").shouldContainExactly("Metal")
        normalizeGenre("Rawk`n`Roll").shouldContainExactly("Rock")
        normalizeGenre("HC").shouldContainExactly("Hardcore")
    }
}
