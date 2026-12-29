package de.norm.events.scraper.koepi

import de.norm.events.event.ArtistRole
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Unit tests for [parseKoepiBill], on descriptions from KØPI's radar group. */
class KoepiBillScraperTest {
    @Test
    fun `bills each quoted act with its bracket, the first as headliner`() {
        val bill = parseKoepiBill("\"Death Gasp\"\n(Stench Crust, Pittsburgh, US) -\n\"Krime\"\n(Hardcore Punk, Netherlands) -\n\"Sense\"\n(Punk, Bremen)")
        bill.artists.map { it.name to it.role } shouldBe
            listOf("Death Gasp" to ArtistRole.HEADLINER, "Krime" to ArtistRole.SUPPORT, "Sense" to ArtistRole.SUPPORT)
        bill.genre shouldBe "Stench Crust, Hardcore Punk, Punk"
    }

    @Test
    fun `skips the night's name and a slogan, and bills a DJ slot by the act in its bracket`() {
        val bill =
            parseKoepiBill(
                "\"B-day Bash - Dirty Immigrant & FU-F. Part II - Punk concerts\" - \"HOSTIUM\" (Trash Punk / HC, Bogotá, Colombia) - " +
                    "\"FUNERAL DAMAGE\" (Crust, Berlin) - \"PUNK DJs\" (BALADA GANGSTER) - \"OUR ROOTS ARE STRONGER THAN YOUR CHAINS.\""
            )
        bill.artists.map { it.name to it.role } shouldBe
            listOf("HOSTIUM" to ArtistRole.HEADLINER, "FUNERAL DAMAGE" to ArtistRole.SUPPORT, "BALADA GANGSTER" to ArtistRole.DJ)
        bill.genre shouldBe "Trash Punk / HC, Crust"
    }

    @Test
    fun `reads a bracket with no home town and one with a stray space before the comma`() {
        val bill = parseKoepiBill("\"Sadistic Goatmessiah\"\n(Speed Black Metal) -\n\"Paranoia Regime\"\n(HC Punk ,Berlin)")
        bill.artists.map { it.name } shouldBe listOf("Sadistic Goatmessiah", "Paranoia Regime")
        bill.genre shouldBe "Speed Black Metal, HC Punk"
    }

    @Test
    fun `bills no one for a description without a quoted act`() {
        val bill = parseKoepiBill("Soli-Tresen mit Musik")
        bill.artists.shouldBeEmpty()
        bill.genre.shouldBeNull()
        parseKoepiBill(null).artists.shouldBeEmpty()
    }

    @Test
    fun `reads labelled lists when no act is quoted, live acts first, then DJs and performers`() {
        val bill =
            parseKoepiBill(
                "Live music: The Gutter, Gio, Vaz La Calva - Djs: Lithium, Dj Diosa, F4gelicious, Zongeh - " +
                    "Performers: SPACEWIFE NOVA SLUTURA, Noélie, Venus Hearttrap, Skid Marx"
            )
        bill.artists.map { it.name to it.role } shouldBe
            listOf(
                "The Gutter" to ArtistRole.HEADLINER,
                "Gio" to ArtistRole.SUPPORT,
                "Vaz La Calva" to ArtistRole.SUPPORT,
                "Lithium" to ArtistRole.DJ,
                "Dj Diosa" to ArtistRole.DJ,
                "F4gelicious" to ArtistRole.DJ,
                "Zongeh" to ArtistRole.DJ,
                "SPACEWIFE NOVA SLUTURA" to ArtistRole.SUPPORT,
                "Noélie" to ArtistRole.SUPPORT,
                "Venus Hearttrap" to ArtistRole.SUPPORT,
                "Skid Marx" to ArtistRole.SUPPORT
            )
        bill.genre.shouldBeNull()
    }

    @Test
    fun `parts a labelled list at a conjunction between names, but keeps a band-name tail`() {
        val bill = parseKoepiBill("Bands: Gio & Vaz La Calva und Lithium\nDJ: Zongeh & The Gutters")
        bill.artists.map { it.name to it.role } shouldBe
            listOf(
                "Gio" to ArtistRole.HEADLINER,
                "Vaz La Calva" to ArtistRole.SUPPORT,
                "Lithium" to ArtistRole.SUPPORT,
                "Zongeh & The Gutters" to ArtistRole.DJ
            )
    }

    @Test
    fun `ends a labelled list at a line end and a sentence end, and reads a label in lower case`() {
        val bill = parseKoepiBill("Soliparty im K\nlive: The Gutter, Gio. Doors at eight, bring friends\ndjs: Lithium.\nKein Bier für Nazis")
        bill.artists.map { it.name to it.role } shouldBe
            listOf("The Gutter" to ArtistRole.HEADLINER, "Gio" to ArtistRole.SUPPORT, "Lithium" to ArtistRole.DJ)
    }

    @Test
    fun `bills nothing for a label with no names, a placeholder, or prose that only mentions live music`() {
        parseKoepiBill("DJs: tba").artists.shouldBeEmpty()
        parseKoepiBill("Live music:\nPerformers: - DJs: TBA").artists.shouldBeEmpty()
        parseKoepiBill("Wir spielen alles, was live: klingt").artists.shouldBeEmpty()
    }

    @Test
    fun `bills only the quoted acts when a description has both shapes`() {
        val bill = parseKoepiBill("\"Krime\" (Hardcore Punk, Netherlands) - \"Sense\" (Punk, Bremen)\nDJs: Lithium, Zongeh")
        bill.artists.map { it.name to it.role } shouldBe listOf("Krime" to ArtistRole.HEADLINER, "Sense" to ArtistRole.SUPPORT)
    }

    @Test
    fun `reads a bulleted line-up after its heading, without labels and slot markers (event 21742)`() {
        val bill =
            parseKoepiBill(
                """
                SAPIO 013 Record Release · Goodbye ·

                Line-up:
                * redHat *live (LyciD Music)
                * EYE-D (of the Outside Agency)
                * Magnutze & Daniel Jaeger feat. Geigerzaehler *live hybrid (LyciD Music | Criminal Bassline)
                * Wompe (A_Sound)

                The evening is also a farewell. LyciD Music Tribe is moving on.
                """.trimIndent()
            )
        bill.artists.map { it.name to it.role } shouldBe
            listOf(
                "redHat" to ArtistRole.HEADLINER,
                "EYE-D" to ArtistRole.SUPPORT,
                "Magnutze" to ArtistRole.SUPPORT,
                "Daniel Jaeger" to ArtistRole.SUPPORT,
                "Geigerzaehler" to ArtistRole.GUEST,
                "Wompe" to ArtistRole.SUPPORT
            )
        bill.genre.shouldBeNull()
    }

    @Test
    fun `reads a Lineup heading with dash bullets, bills a dj slot as a DJ, and stops at the first line that is no bullet`() {
        val bill = parseKoepiBill("Lineup:\n- Krime\n- Lithium *dj set\nDoors at eight\n- Not An Act")
        bill.artists.map { it.name to it.role } shouldBe listOf("Krime" to ArtistRole.HEADLINER, "Lithium" to ArtistRole.DJ)
    }

    @Test
    fun `bills no one for bullets without a line-up heading`() {
        parseKoepiBill("Bring:\n* friends\n* water").artists.shouldBeEmpty()
    }
}
