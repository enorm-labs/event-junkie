package de.norm.events.scraper.tiffanyclub

import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** Unit tests for [TiffanyClubDetailPageScraper]. */
class TiffanyClubDetailPageScraperTest {
    private val scraper = TiffanyClubDetailPageScraper()

    private val eventUrl = "https://tiffany-berlin.de/event/x/"

    @Test
    fun `reads the blurb and leaves the guest-list note out`() {
        val description = scraper.scrapeDescription(fixtureDocument("tiffanyclub/tiffanyclub-detail.html", eventUrl))!!

        description shouldStartWith "🔥 LATIN HELL"
        description shouldNotContain "Hinweis zur Gästeliste"
        description shouldNotContain "Tischreservierung"
    }

    @Test
    fun `reads the decades of a Musik line the genre vocabulary knows (event 16273)`() {
        val description =
            "Feier mit Gleichgesinnten!\n" +
                "Musik: Klassiker der 70er, 80er, 90er & 2000er sowie die angesagtesten Hits von heute\n" +
                "Location: Tiffany Club"

        scraper.musicGenre(description) shouldBe "80er, 90er, 2000er"
        normalizeGenre(scraper.musicGenre(description)) shouldContainExactly listOf("80s", "90s", "2000s")
        scraper.musicGenre("Musik: die angesagtesten Hits von heute").shouldBeNull()
        scraper.musicGenre("Die beste Musik der 80er").shouldBeNull()
    }

    @Test
    fun `keeps the paragraphs and the line breaks of the blurb (events 18620, 18621)`() {
        val html =
            """
            <div data-elementor-type="single-post"><div class="elementor-widget-text-editor"><div class="elementor-widget-container">
            <p>3 JAHRE STACH_MAT – DAS MUSS GEFEIERT WERDEN!          Freut euch auf eine Nacht!</p>
            <p>🎤 <strong>21:00 – 23:00 UHR</strong><br>
            <strong>STACH_MAT &amp; FRIENDS – LIVE COMEDY SHOW</strong></p>
            <p>MUSIK:<br>
            Polnische Hits<br>
            Dance &amp; 90er</p>
            <p>INFO:<br>030 12345678</p>
            </div></div></div>
            """.trimIndent()

        val description = scraper.scrapeDescription(Jsoup.parse(html, eventUrl))

        description shouldBe
            "3 JAHRE STACH_MAT – DAS MUSS GEFEIERT WERDEN! Freut euch auf eine Nacht!\n\n" +
            "🎤 21:00 – 23:00 UHR\nSTACH_MAT & FRIENDS – LIVE COMEDY SHOW\n\n" +
            "MUSIK:\nPolnische Hits\nDance & 90er\n\n" +
            "INFO:\n030 12345678"
        scraper.musicGenre(description) shouldBe "90er"
    }

    @Test
    fun `reads the DJs a party's blurb names under a heading (event 19102)`() {
        scraper.djs("Two worlds. One dancefloor.\n\nSOUND BY\nLARS ABRAHAM · TIEMPO · DANI\n\nMUSIC\nReggaeton · Hip Hop").map { it.name } shouldBe
            listOf("LARS ABRAHAM", "TIEMPO", "DANI")
        scraper.djs("• Dance & House 🔥\n\n🎧 BEST POLISH DJs:\n🔥 DJ SK99\n🔥 DJ MAMOR\n🔥 PATRYK BEAT\n\n📅 SAMSTAG").map { it.name } shouldBe
            listOf("DJ SK99", "DJ MAMOR", "PATRYK BEAT")
        scraper.djs("📍 Location: Tiffany Club Berlin\n\n🎧 Featuring: DJ Daisy").map { it.name } shouldBe listOf("DJ Daisy")
        scraper.djs("Unsere DJs sorgen für den perfekten Soundtrack.") shouldBe emptyList()
    }

    @Test
    fun `returns null for a page without a blurb`() {
        scraper.scrapeDescription(fixtureDocument("tiffanyclub/tiffanyclub-detail-private.html", eventUrl)).shouldBeNull()
    }
}
