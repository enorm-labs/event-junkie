package de.norm.events.scraper.lux

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [LuxOverviewPageScraper], against a saved copy of the real home page. */
class LuxOverviewPageScraperTest {
    private val clock = Clock.fixed(Instant.parse("2026-10-17T12:00:00Z"), BERLIN)
    private val scraper = LuxOverviewPageScraper(clock)
    private val baseUrl = "https://www.lux-berlin.net/"

    private val events: List<ScrapedEvent> by lazy { scraper.scrape(fixtureDocument("lux/lux-overview.html", baseUrl), baseUrl) }

    private fun night(date: String) = events.single { it.eventDate == LocalDate.parse(date) }

    private fun djs(date: String) = night(date).artists.map { it.name }

    private fun parse(section: String) = scraper.scrape(Jsoup.parse("""<main class="dates">$section</main>""", baseUrl), baseUrl)

    @Test
    fun `scrape reads every public night and skips the private parties`() {
        events.map { it.eventDate } shouldContainExactly
            listOf("2026-10-15", "2026-10-16", "2026-10-22", "2026-11-05", "2026-12-12").map(LocalDate::parse)
    }

    @Test
    fun `scrape maps a fully populated night`() {
        val event = night("2026-10-15")

        event.title shouldBe "LIEBLINGSMUSIK"
        event.subtitle shouldBe "am Donnerstag"
        event.eventType shouldBe "PARTY"
        event.startTime shouldBe LocalTime.of(21, 0)
        event.doorsTime.shouldBeNull()
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "lux:2026-10-15"
        event.imageUrl shouldBe
            "https://www.lux-berlin.net/images/45a227049a8521eb06f1036b0b28ccf4a444e0d9-1204x1707--dba83e61eaa4cee4d491e71062231b95-900x.jpg"
        event.priceNote shouldBe "Eintritt Frei"
        event.free shouldBe true
        event.description shouldBe "Wir präsentieren frohgemut:\nCAROLA CAIRO\nDJ MAD MAX\n(Tresor)\nLieblingsmusik"
        event.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.DJ)
        djs("2026-10-15") shouldContainExactly listOf("CAROLA CAIRO", "DJ MAD MAX")
    }

    @Test
    fun `a donation is a price note and not free entry`() {
        val event = night("2026-10-16")

        event.priceNote shouldBe "Künstlerspende 1,- € beim ersten Getränk ... der Künstler (DJ) dankt"
        event.free shouldBe false
        event.startTime shouldBe LocalTime.of(22, 0)
        djs("2026-10-16") shouldContainExactly listOf("AL CHEM")
        event.description shouldBe "DJ tonite\nAL CHEM\n(elecdrones)\nmixes - raw - primitives"
    }

    @Test
    fun `a Tuer time is the doors time`() {
        val event = night("2026-10-22")

        event.doorsTime shouldBe LocalTime.of(21, 0)
        event.startTime.shouldBeNull()
        event.imageUrl.shouldBeNull()
        djs("2026-10-22") shouldContainExactly listOf("ZiegelMukke")
    }

    @Test
    fun `a bold block with line breaks bills every DJ and an open end is the start`() {
        val event = night("2026-11-05")

        event.startTime shouldBe LocalTime.of(21, 0)
        djs("2026-11-05") shouldContainExactly listOf("ANITA DRINK", "BLEACH", "PLASTIC PENNY", "VISTA VISIONS")
        event.description shouldBe "Vista Vision and Sheena Is presents:\nDJs\nANITA DRINK\nBLEACH\nPLASTIC PENNY\nVISTA VISIONS"
    }

    @Test
    fun `a line of labelled clocks gives the doors and the start and stays in the text (#6401)`() {
        val event = night("2026-12-12")

        event.doorsTime shouldBe LocalTime.of(18, 30)
        event.startTime shouldBe LocalTime.of(19, 30)
        event.description!!.lines().first() shouldBe "Einlass 18.30 Uhr Beginn 19.30 Uhr DJ 22.00 Uhr"
        event.priceNote shouldBe "Ab 22.00 Uhr Künstlerspende 1,- € beim ersten Getränk ... der Künstler (DJ) dankt"
    }

    @Test
    fun `a labelled line with one label fills only its own field`() {
        val nights =
            parse(
                """
                <section><div class="when">Fr<br>23.10.</div>
                <div class="details"><h2>ONLY START</h2><p>Beginn: 20:00 Uhr, danach DJ 23.00 Uhr</p></div></section>
                <section><div class="when">Sa<br>24.10.</div>
                <div class="details"><h2>ONLY DOORS</h2><p>Tür ab 9.30 Uhr und Beginn später</p></div></section>
                """.trimIndent()
            )

        nights.map { it.doorsTime to it.startTime } shouldContainExactly
            listOf(null to LocalTime.of(20, 0), LocalTime.of(9, 30) to null)
    }

    @Test
    fun `a clock-only line wins over a labelled line, and a label inside a word is no label`() {
        val nights =
            parse(
                """
                <section><div class="when">Fr<br>23.10.</div>
                <div class="details"><h2>BOTH</h2><p>Einlass 18.30 Uhr Beginn 19.30 Uhr</p><p>22.00 Uhr</p></div></section>
                <section><div class="when">Sa<br>24.10.</div>
                <div class="details"><h2>WORD</h2><p>Konzertbeginn 19.30 Uhr, DJ 22.00 Uhr</p></div></section>
                """.trimIndent()
            )

        nights.map { it.doorsTime to it.startTime } shouldContainExactly
            listOf(null to LocalTime.of(22, 0), null to null)
    }

    @Test
    fun `the year rolls over for a January night`() {
        val event =
            parse(
                """<section><div class="when">Fr<br>1.1.</div><div class="details"><h2>NEW YEAR</h2><p><strong>DJ ONE</strong></p></div></section>"""
            ).single()

        event.eventDate shouldBe LocalDate.of(2027, 1, 1)
    }

    @Test
    fun `a date cell that prints the year is read (#7067)`() {
        val event =
            parse(
                """
                <section><div class="when">Do<br>7.1.&thinsp;2027</div>
                <div class="details"><h2>THURSDAY DE LUX</h2><h3>vinyl only</h3>
                <p>spinning the wax:</p><p><strong>ZiegelMukke<br />
                </strong>(discobastardz berlin)</p><p>- weird tunes - pop nouveau -  rare tracks -<br />
                - pure vinyl - wave - alternative -</p><p><br />
                <strong>Tür 21.00 Uhr</strong></p>
                <p>Eintritt Frei</p></div></section>
                """.trimIndent()
            ).single()

        event.eventDate shouldBe LocalDate.of(2027, 1, 7)
        event.sourceId shouldBe "lux:2027-01-07"
        event.title shouldBe "THURSDAY DE LUX"
        event.doorsTime shouldBe LocalTime.of(21, 0)
        event.startTime.shouldBeNull()
        event.free shouldBe true
        event.artists.map { it.name to it.role } shouldContainExactly listOf("ZiegelMukke" to ArtistRole.DJ)
    }

    @Test
    fun `the printed year wins over a year that fits the weekday`() {
        fun dateOf(cell: String) = parse("""<section><div class="when">$cell</div><div class="details"><h2>NIGHT</h2></div></section>""").single().eventDate

        // 7 January is a Thursday in 2027, not in 2028.
        dateOf("Do<br>7.1.&thinsp;2028") shouldBe LocalDate.of(2028, 1, 7)
        // 5 January 2027 is a Tuesday, and the neighbouring Saturday is 5 December 2026.
        dateOf("Sa<br>5.1.&thinsp;2027") shouldBe LocalDate.of(2027, 1, 5)
        dateOf("Do<br>7.1.2027") shouldBe LocalDate.of(2027, 1, 7)
        dateOf("Do<br>7.1. 2027") shouldBe LocalDate.of(2027, 1, 7)
    }

    @Test
    fun `a night the house is closed is skipped`() {
        parse(
            """
            <section><div class="when">Do<br>29.10.</div>
            <div class="details"><h2>DER ZU´E DONNERSTAG</h2><h3>Heute mal geschlossen !</h3></div></section>
            <section><div class="when">Fr<br>30.10.</div>
            <div class="details"><h2>CLUB OPTIMAL</h2><p><strong>TOBI3000</strong></p></div></section>
            """.trimIndent()
        ).map { it.title } shouldContainExactly listOf("CLUB OPTIMAL")
    }

    @Test
    fun `the season break notice is skipped (event 17219)`() {
        parse(
            """
            <section><div class="when">So<br>20.12.</div>
            <div class="details"><h2>Winterpause in der L.U.X</h2><h3>Frohes Fest und guten Rutsch wünschen wir</h3>
            <p>Wir brauchen mal ne kleine Pause.</p></div></section>
            <section><div class="when">Fr<br>18.12.</div>
            <div class="details"><h2>CLUB OPTIMAL</h2><p><strong>TOBI3000</strong></p></div></section>
            """.trimIndent()
        ).map { it.title } shouldContainExactly listOf("CLUB OPTIMAL")
    }

    @Test
    fun `a genre note under a DJ bills no act`() {
        parse(
            """
            <section><div class="when">Sa<br>24.10.</div>
            <div class="details"><h2>LA LA LUX</h2>
            <p><strong>ZiegelMukke<br>electropop - weird tunes<br>wave - alternative - vinyl only</strong></p></div></section>
            """.trimIndent()
        ).single().artists.map { it.name } shouldContainExactly listOf("ZiegelMukke")
    }

    @Test
    fun `a bold billing that opens with the word with bills the DJ without it`() {
        // Event 13214.
        parse(
            """
            <section><div class="when">Sa<br>14.11.</div>
            <div class="details"><h2>Pop!DIng!!BANg!!!CRACkle!!!! KABOOOOOOOOOOM...</h2>
            <p><strong>with DJ RIGO</strong></p><p>passionate n raw music from the 1940s to the 1990s</p></div></section>
            """.trimIndent()
        ).single().artists.map { it.name } shouldContainExactly listOf("DJ RIGO")
    }

    @Test
    fun `a bold blurb sentence bills no act`() {
        // Event 14812, #5295.
        parse(
            """
            <section><div class="when">Do<br>10.12.</div>
            <div class="details"><h2>Thursday sounds superb!</h2>
            <p>Smoked out music for circadian rhythm cheaters, dirty ravers and holy jesters!</p>
            <p><strong>Punchy electro cuts and cosmic dance-rock tunes with a punk-funk-reggae vibe!</strong></p>
            <p>DJ <strong>Lehmann</strong></p><p>21.00 Uhr</p></div></section>
            """.trimIndent()
        ).single().artists.map { it.name } shouldContainExactly listOf("Lehmann")
    }

    @Test
    fun `a short bold name ending in an exclamation mark and a long back-to-back line stay acts`() {
        parse(
            """
            <section><div class="when">Do<br>10.12.</div>
            <div class="details"><h2>BANG</h2>
            <p><strong>Bleach!<br>Pop Will Eat Itself!<br>DJ Foo Bar b2b DJ Baz<br>Wild raver music all night long, no breaks</strong></p></div></section>
            """.trimIndent()
        ).single().artists.map { it.name } shouldContainExactly listOf("Bleach!", "Pop Will Eat Itself!", "DJ Foo Bar b2b DJ Baz")
    }

    @Test
    fun `a night without a readable date or title is skipped`() {
        parse(
            """
            <section><div class="when">bald</div><div class="details"><h2>SOON</h2></div></section>
            <section><div class="when">Fr<br>30.2.</div><div class="details"><h2>NOWHEN</h2></div></section>
            <section><div class="when">Fr<br>30.2.&thinsp;2027</div><div class="details"><h2>NOWHEN EITHER</h2></div></section>
            <section><div class="when">Fr<br>23.10.</div><div class="details"><h2> </h2></div></section>
            """.trimIndent()
        ).shouldBeEmpty()
    }

    @Test
    fun `a page without a programme yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Closed</p></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }
}
