package de.norm.events.scraper.schokoladen

import de.norm.events.event.ArtistRole
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** The DJs a night bills in its title's `w/ DJs` list and in its description's `DJs:` block (#7698). Event 11908's text, read on 2026-12-30. */
class SchokoladenTitleDjsTest {
    private val scraper = SchokoladenOverviewPageScraper()
    private val baseUrl = "https://www.schokoladen-mitte.de/"

    private fun artistsOf(
        title: String,
        description: String = "",
        category: String = "Party"
    ): List<Pair<String, ArtistRole>> =
        scraper
            .scrape(
                Jsoup.parse(
                    """
                    <div class="event"><h6 class="category">$category</h6><h2 class="fw-bold">$title</h2>
                      <h6 class="subtitle">indie / postpunk / new wave / soul ...</h6>
                      <div class="event-info" id="e20261229" data-event-date="2026-12-29"><div class="event-description">$description</div></div></div>
                    """.trimIndent(),
                    baseUrl
                ),
                baseUrl
            ).single()
            .artists
            .map { it.name to it.role }

    private fun djs(vararg names: String) = names.map { it to ArtistRole.DJ }

    private fun block(vararg names: String) =
        "<p>Der Zwischenzustand zwischen Zusammenbruch und Aufbruch.</p><p>DJs:<br>" +
            names.joinToString("<br>") { "<strong>$it</strong><br>(post punk, indie, 60s beat, garage und soul)" } + "</p>"

    @Test
    fun `bills all three DJs of event 11908, in the description's spelling`() {
        artistsOf(
            "in between days special w/ DJs future sailor &amp; monophonic &amp; jim avignon",
            "<p>Weihnachten gab es wieder Stress?</p><p><strong>IN BETWEEN DAYS SPECIAL</strong></p>" +
                "<p>DJs:<br><strong>Future Sailor</strong><br>(northern soul, girl groups, C86 and rock'n'roll)<br>" +
                "<strong>Monophonic</strong><br>(post punk, indie, 60s beat, garage und soul)<br>" +
                "<strong>Jim Avignon</strong><br>(Soul, Indie, Pop)</p>"
        ) shouldContainExactly djs("Future Sailor", "Monophonic", "Jim Avignon")
    }

    @Test
    fun `bills two, three and four DJs from a title with no block`() {
        artistsOf("in between days special w/ DJs future sailor &amp; monophonic") shouldContainExactly djs("future sailor", "monophonic")
        artistsOf("in between days special w/ DJs future sailor &amp; monophonic &amp; jim avignon") shouldContainExactly
            djs("future sailor", "monophonic", "jim avignon")
        artistsOf("Soul Night w/ DJs Suzy Creamcheese, Emily Jones &amp; Natalie Stardust &amp; Smoke Turner (60s)") shouldContainExactly
            djs("Suzy Creamcheese", "Emily Jones", "Natalie Stardust", "Smoke Turner")
    }

    @Test
    fun `bills two, three and four DJs from a block`() {
        artistsOf("in between days special", block("Future Sailor", "Monophonic")) shouldContainExactly djs("Future Sailor", "Monophonic")
        artistsOf("in between days special", block("Ab", "Bee Bop", "Cee")) shouldContainExactly djs("Ab", "Bee Bop", "Cee")
        artistsOf("in between days special", block("Aa", "Bb", "Cc", "Dd")) shouldContainExactly djs("Aa", "Bb", "Cc", "Dd")
    }

    @Test
    fun `keeps a name holding an ampersand whole in the block`() {
        artistsOf("in between days special w/ DJs smoke &amp; mirrors &amp; monophonic", block("Smoke &amp; Mirrors", "Monophonic")) shouldContainExactly
            djs("Smoke & Mirrors", "Monophonic")
    }

    @Test
    fun `reads the block in its own paragraphs too`() {
        artistsOf("in between days special", "<p>DJs:</p><p>Future Sailor</p><p>(northern soul)</p><p>Monophonic</p><p>(post punk)</p>") shouldContainExactly
            djs("Future Sailor", "Monophonic")
    }

    @Test
    fun `bills nobody from a blurb that mentions DJs`() {
        artistsOf("in between days special", "<p>DJs: wechselnde Gäste aus der Nachbarschaft legen auf.</p>").shouldBeEmpty()
        artistsOf("in between days special", "<p>DJs:<br>Future Sailor<br>Monophonic</p>").shouldBeEmpty()
        artistsOf("in between days special", "<p>Unsere DJs:</p><p>Future Sailor</p><p>(northern soul)</p>").shouldBeEmpty()
    }

    @Test
    fun `stops the block at the first name without a note`() {
        artistsOf("in between days special", "<p>DJs:<br>Future Sailor<br>(northern soul)<br>Eintritt frei<br>Bar ab 20 Uhr</p>") shouldContainExactly
            djs("Future Sailor")
    }

    @Test
    fun `leaves a concert's title to the shared splitter`() {
        artistsOf("Some Band (punk, bln)", block("Future Sailor"), category = "Musik") shouldContainExactly
            listOf("Some Band" to ArtistRole.HEADLINER, "Future Sailor" to ArtistRole.DJ)
    }
}
