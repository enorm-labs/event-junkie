package de.norm.events.scraper.madameclaude

import de.norm.events.common.ArtistLinkKind.BANDCAMP
import de.norm.events.common.ArtistLinkKind.INSTAGRAM
import de.norm.events.common.ArtistLinkKind.SOUNDCLOUD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** The act links of a description, from the saved API response and from markup that names a trap (#5564). */
class MadameClaudeActLinksTest {
    private val linksByEvent by lazy {
        MadameClaudeApiScraper()
            .scrape(fixtureText("madameclaude/madameclaude-events.json"))
            .associate { event -> event.sourceId.removePrefix("madame_claude:") to event.artists.associate { it.name to it.links } }
    }

    private fun links(
        html: String,
        vararg names: String
    ) = withProfileLinks(names.map { ScrapedArtist(it) }, html).map { it.links }

    @Test
    fun `each act takes the links under its own heading`() {
        linksByEvent["sam-therapy-jonathan-bergen-dj-lichene"] shouldBe
            mapOf(
                "SAM THERAPY" to
                    mapOf(BANDCAMP to "https://samtherapy.bandcamp.com/", INSTAGRAM to "https://www.instagram.com/sonicbrutalism/"),
                "Jonathan Bergen" to mapOf(INSTAGRAM to "https://www.instagram.com/bergen.jonathan/"),
                "DJ Lichene" to mapOf(INSTAGRAM to "https://www.instagram.com/licia_lithium_lichene/")
            )
    }

    @Test
    fun `a band whose members' accounts are listed takes none of them`() {
        val acts = linksByEvent.getValue("schilf-plum-texes-bgtcb-emmanuelle-5-dj-set")

        acts.getValue("SCHILF") shouldContainExactly mapOf(INSTAGRAM to "https://www.instagram.com/im__schilf/")
        acts.getValue("PLUM TEXES") shouldContainExactly mapOf(INSTAGRAM to "https://www.instagram.com/plumtexes/")
        acts.getValue("BGTCB").shouldBeEmpty()
    }

    @Test
    fun `the only act of a night without a heading for it takes the links`() {
        linksByEvent.getValue("keikee-dj-set-2").values.single() shouldContainExactly mapOf(SOUNDCLOUD to "https://soundcloud.com/k3ik33")
    }

    @Test
    fun `the host's account in a sentence belongs to no act`() {
        linksByEvent
            .getValue("open-mic-l-j-fox-m-love-dj-set")
            .values
            .flatMap { it.values }
            .none { "openmicljfox" in it } shouldBe true
    }

    @Test
    fun `a band named in prose, the venue's account and a second act's section give the act nothing`() {
        links("""She also plays in <a href="https://instagram.com/other_band">Other Band</a> in Berlin.""", "Anna Berg").single().shouldBeEmpty()
        links("""<a href="https://instagram.com/madameclaudeberlin">x</a>""", "Anna Berg").single().shouldBeEmpty()
        links("""<h3>Anna Berg</h3><p>Bio</p><h3>The Label</h3><p><a href="https://instagram.com/label">x</a></p>""", "Anna Berg").single().shouldBeEmpty()
    }

    @Test
    fun `two acts without headings take nothing`() {
        links("""<a href="https://instagram.com/someone">x</a>""", "Anna Berg", "Bea Kurz").forEach { it.shouldBeEmpty() }
    }
}
