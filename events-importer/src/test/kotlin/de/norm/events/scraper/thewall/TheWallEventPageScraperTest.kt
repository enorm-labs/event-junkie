package de.norm.events.scraper.thewall

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class TheWallEventPageScraperTest {
    private val scraper = TheWallEventPageScraper()
    private val url = "https://thewallcomedy.com/events/2026-11-14-the-wall-comedy-saturday-night-live-standup-early-comedy-showcase/"

    @Test
    fun `reads the description with a blank line between its paragraphs, and the spacer paragraphs add none`() {
        val description = scraper.description(fixtureDocument("thewall/thewall-event.html", url)).shouldNotBeNull()

        description shouldStartWith
            "The perfect pre dinner, pre drinks plan! Don't miss the comedy pregame Saturday Night Live Standup! " +
            "Quality comedy from 6:30 -7:30pm at Boxi\n\nJoin us for a night of laughter in Friedrichshain"
        description shouldNotContain "\n\n\n"
        description shouldNotContain "About This Event"
    }

    // Fast Spontan lists its comedians under a heading, one per paragraph (events 16537, 16538).
    @Test
    fun `bills the comedians listed under the heading, up to the empty paragraph`() {
        val html =
            """
            <html><body><div class="card-body"><div class="card-text markdown">
            <p>In der ersten Hälfte spielen die besten Comedians der berliner Comedyszene Teile ihrer Programme.</p><p><br></p>
            <p><strong>COMEDIANS</strong></p><p>Rebecca Pap</p><p>Ludwig Benecke</p><p>Ana Lucia</p><p>Christoph Fritz</p><p><br></p>
            <p>Aufgrund von Krankheiten ist es immer möglich, dass sich das Line-up kurzfristig ändert.</p>
            </div></div></body></html>
            """.trimIndent()

        val page = scraper.page(Jsoup.parse(html, url)).shouldNotBeNull()

        page.comedians shouldContainExactly listOf("Rebecca Pap", "Ludwig Benecke", "Ana Lucia", "Christoph Fritz")
    }

    @Test
    fun `a sentence after the heading is no comedian`() {
        val html =
            """
            <html><body><div class="card-body"><div class="card-text markdown">
            <p><strong>Comedians</strong></p><p>Berlin's best international comedians, plus visiting pros.</p>
            </div></div></body></html>
            """.trimIndent()

        scraper
            .page(Jsoup.parse(html, url))
            .shouldNotBeNull()
            .comedians
            .shouldBeEmpty()
    }

    @Test
    fun `the fixture page names no comedians`() {
        scraper
            .page(fixtureDocument("thewall/thewall-event.html", url))
            .shouldNotBeNull()
            .comedians
            .shouldBeEmpty()
    }

    @Test
    fun `keeps the page's bold in the description (#5983)`() {
        val keeNews = "https://thewallcomedy.com/events/2026-12-05-the-kee-comedy-the-kee-news-news-based-comedy-show/"
        val description = scraper.description(fixtureDocument("thewall/thewall-event-lineup.html", keeNews)).shouldNotBeNull()

        description shouldContain "Join us on **December 5 at The Wall in Berlin** for **The Kee News** — a smart"
        description shouldContain "\n\n**On stage:**\n\n**Dima Watermelon** — a Ukrainian comedian"
    }

    @Test
    fun `a page without the description block gives none`() {
        scraper.description(Jsoup.parse("<html><body><div class=\"card-body\"></div></body></html>", url)).shouldBeNull()
    }
}
