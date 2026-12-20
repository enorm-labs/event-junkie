package de.norm.events.scraper.schokoladen

import de.norm.events.event.ArtistRole
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** The DJs of the wordings that name the time after the show (#7017). The lines are the venue's, read on 2026-12-20. */
class SchokoladenAftershowDjsTest {
    private val scraper = SchokoladenOverviewPageScraper()
    private val baseUrl = "https://www.schokoladen-mitte.de/"

    private fun djsOf(
        subtitle: String = "",
        description: String = ""
    ): List<String> =
        scraper
            .scrape(
                Jsoup.parse(
                    """
                    <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">Some Band (punk, bln)</h2>
                      <h6 class="subtitle">$subtitle</h6>
                      <div class="event-info" id="e20270116" data-event-date="2027-01-16"><div class="event-description">$description</div></div></div>
                    """.trimIndent(),
                    baseUrl
                ),
                baseUrl
            ).single()
            .artists
            .filter { it.role == ArtistRole.DJ }
            .map { it.name }

    @Test
    fun `bills the DJs after a German clock, without the unnamed plus one`() {
        djsOf("&amp; nach 22 uhr: DJs SPU Mandy &amp; Randy &amp; Deejay Sassi +1") shouldContainExactly listOf("SPU Mandy", "Randy", "Deejay Sassi")
    }

    @Test
    fun `bills the DJs after midnight, with and without a colon`() {
        val djs = listOf("Whywolf", "Cool Cat Tommy T")
        djsOf("&amp; after midnight DJs Whywolf &amp; Cool Cat Tommy T (disco, dance-punk, house ...)") shouldContainExactly djs
        djsOf("&amp; nach Mitternacht: DJs Whywolf &amp; Cool Cat Tommy T") shouldContainExactly djs
    }

    // Event 13219: the paragraph goes on with the styles, and the subtitle already names both DJs.
    @Test
    fun `bills no style from a description that repeats the DJs after midnight`() {
        djsOf(
            subtitle = "&amp; after midnight DJs Whywolf &amp; Cool Cat Tommy T (disco, dance-punk, house ...)",
            description =
                "<p><strong><em>&amp; after midnight</em>:</strong><br><strong>DJs</strong> <strong>Whywolf</strong>&nbsp;(sonic sisters/tear pop to shreds) " +
                    "&amp; <strong>Cool Cat Tommy T</strong> (tpts/uralt)<br><strong>mutant-disco / dance-punk / funk / house / worldwide grooves</strong></p>"
        ) shouldContainExactly listOf("Whywolf", "Cool Cat Tommy T")
    }

    @Test
    fun `parts two DJs at a spaced slash and keeps a bare one`() {
        djsOf("&amp; after 22h: DJs Suzy Creamcheese (60s), Emily Jones / Natalie Stardust (Indie) &amp; Smoke Turner (60s)") shouldContainExactly
            listOf("Suzy Creamcheese", "Emily Jones", "Natalie Stardust", "Smoke Turner")
        djsOf("&amp; after 22h: fragil/stabil DJ night (indie-rock, post-punk, new wave, ...)") shouldContainExactly listOf("fragil/stabil")
    }

    @Test
    fun `bills nobody from a line that names no DJ`() {
        djsOf("&amp; after 22h: Kneipenabend / Bar Night").shouldBeEmpty()
        djsOf("&amp; nach 22 uhr: Kneipenabend").shouldBeEmpty()
        djsOf(description = "<p>Nach 22 Uhr: Einlass nur noch mit Stempel</p><p>DJs after midnight.</p>").shouldBeEmpty()
    }
}
