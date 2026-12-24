package de.norm.events.scraper.havanna

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * Covers all three of the venue's weekly night pages, which between them exercise every layout quirk
 * the parser has to survive: a night that states its start time explicitly ("Party: 20.00h" — with a
 * dot, and after an unrelated "Dance Lesson:" line), one that states it as "Start: 22:00", and one
 * that states none at all and must fall back to the footer's opening hours. The Wednesday page also
 * carries the venue's summer-break notice.
 */
class HavannaDetailPageScraperTest {
    private val scraper = HavannaDetailPageScraper()

    private fun night(day: String): HavannaWeeklyNight {
        val url = "https://www.havanna-berlin.de/$day"
        return scraper.scrape(fixtureDocument("havanna/havanna-detail-$day.html", url), url)!!
    }

    private val wednesday by lazy { night("wednesday") }
    private val friday by lazy { night("friday") }
    private val saturday by lazy { night("saturday") }

    @Test
    fun `extracts all fields of a representative night`() {
        friday.dayOfWeek shouldBe DayOfWeek.FRIDAY
        friday.slug shouldBe "friday"
        // The first heading just repeats the weekday; the second names the night.
        friday.title shouldBe "Die große Party von Salsa bis Black Music!"
        friday.subtitle shouldBe "Ladies Night & Reggeaton & noch viel mehr..."
        friday.startTime shouldBe LocalTime.of(22, 0)
        friday.priceBoxOffice shouldBe BigDecimal("10.00")
        friday.imageUrl shouldBe
            "https://images.squarespace-cdn.com/content/v1/568d0402a128e6a4d712eadf/1453721175761-MG116XU2HKD7P0C78IKK/image-asset.jpeg"
        friday.sourceUrl shouldBe "https://www.havanna-berlin.de/friday"
        friday.pauseFrom.shouldBeNull()
    }

    @Test
    fun `keeps the venue's prose as the description, with its paragraphs and line breaks`() {
        // Event 17063: a floor label and its genres are one paragraph split by a line break, and a blank line parts the paragraphs.
        val paragraphs = saturday.description!!.split("\n\n")
        paragraphs.first() shouldBe "**1st floor 22:00**\nReggaeton, Latin-Pop"
        paragraphs shouldContain "**3rd floor 23:00**\nHip Hop, RnB & Oldschool"
        // The ladies' free-entry window stays in the description rather than the price note, where
        // `detectFree` would read its standalone "free" and flag the whole night as free entry.
        friday.description!! shouldContain "(Ladies von 22:00 – 23:00 for free!)"
        friday.description!! shouldContain "Salsa & Bachata dance lessons one hour prior to regular opening!"
    }

    @Test
    fun `keeps the bold floor labels and the italic free-entry note`() {
        saturday.description!! shouldContain "**Entrance for dance lesson: 7,00 €**"
        saturday.description!! shouldContain "_(Ladies von 22:00 – 23:00 for"
    }

    @Test
    fun `strips the marked text to the plain programme on every night page`() {
        listOf("wednesday", "friday", "saturday").forEach { day ->
            val url = "https://www.havanna-berlin.de/$day"
            val programme =
                fixtureDocument("havanna/havanna-detail-$day.html", url)
                    .select(".sqs-html-content")
                    .first { it.selectFirst("p") != null }
            val plain =
                programme
                    .children()
                    .dropWhile { it.text() != night(day).title }
                    .drop(1)
                    .joinToString(" ") { it.text() }
            stripMarkupOrNull(night(day).description)?.collapsed() shouldBe plain.collapsed()
        }
    }

    // The venue sets no-break spaces, and a marked span can end on one that the plain text kept.
    private fun String.collapsed() = replace(Regex("""[\s\u00a0]+"""), " ").trim()

    @Test
    fun `keeps a floor's genre per Saturday of the month apart from the fixed genres`() {
        // #6129: the 4th floor plays another genre each Saturday of the month (event 17063).
        val url = "https://www.havanna-berlin.de/saturday"
        val html =
            """
            <div data-content-field="main-content"><div class="sqs-html-content">
            <h2>Saturday</h2><p><strong>Party auf 3 Dancefloors!</strong></p><h2>Saturdays @ HAVANNA</h2>
            <p><strong>1st floor 22:00</strong><br>Reggaeton, Latin-Pop</p>
            <p><strong>4th floor 00:30</strong></p>
            <p>1. Samstag 90er - 2010; 2. Samstag Disco House; 3. Samstag Charts; 4. Samstag Afro House</p>
            <p>Entrance Fee: 15,00 €</p>
            </div></div>
            """.trimIndent()

        val night = scraper.scrape(Jsoup.parse(html, url), url)!!

        night.genre shouldBe "Reggaeton, Latin-Pop"
        night.rotatingGenres shouldBe mapOf(1 to "90er - 2010", 2 to "Disco House", 3 to "Charts", 4 to "Afro House")
    }

    @Test
    fun `reads the genres off the dancefloor paragraphs, dropping brackets`() {
        friday.genre shouldBe "Latin Dance Party Reggaeton & Latin-Pop, HipHop & Charts, Salsa, Merengue & Bachata"
    }

    @Test
    fun `takes a floor's genres from the next paragraph when the floor line carries none`() {
        // Saturday's "4th floor 00:30" line lists no genres; they follow in their own paragraph.
        saturday.genre shouldBe "Reggaeton, Latin-Pop, Hip Hop, RnB & Oldschool, Charts, Top40, Discotunes"
        // "2nd floor" is followed by another floor line, so it correctly contributes nothing.
        saturday.genre!! shouldContain "Reggaeton"
    }

    @Test
    fun `falls back to the footer opening hours when a night states no start time`() {
        // Saturday lists per-floor times but no "Start:" line; the footer says "Saturday 22:00 – open end".
        saturday.startTime shouldBe LocalTime.of(22, 0)
        saturday.priceBoxOffice shouldBe BigDecimal("14.00")
        saturday.title shouldBe "Saturdays @ HAVANNA"
        saturday.subtitle shouldBe "Party auf 3 Dancefloors!"
    }

    @Test
    fun `reads a dotted start time and ignores the separately priced dance lesson`() {
        // "Dance Lesson: 19.00h" precedes "Party: 20.00h" — the party time wins.
        wednesday.startTime shouldBe LocalTime.of(20, 0)
        // Both the door and the lesson cost 7,00 €; only the "Entrance Fee" line is the door price.
        wednesday.priceBoxOffice shouldBe BigDecimal("7.00")
        wednesday.title shouldBe "Salsa & bachata AFTER WORK"
        wednesday.genre shouldBe "Salsa, Merengue, Bachata"
    }

    @Test
    fun `a tagline of zero-width joiners is no subtitle`() {
        // Event 21307: the live page holds `‍ ‍` where the tagline was.
        val url = "https://www.havanna-berlin.de/wednesday"
        val html =
            fixtureText("havanna/havanna-detail-wednesday.html")
                .replace("<strong>Die heißesten Salsa &amp; Bachata Beats</strong>", "&zwj; &zwj;")

        scraper.scrape(Jsoup.parse(html, url), url)!!.subtitle.shouldBeNull()
    }

    @Test
    fun `captures the announced closure date from the summer-break notice`() {
        // "WIR SIND AB DEM 01.07.2026 IN DER SOMMERPAUSE!" sits in its own block above the programme.
        wednesday.pauseFrom shouldBe LocalDate.of(2026, 7, 1)
        // The notice must not be mistaken for the programme block.
        wednesday.title shouldBe "Salsa & bachata AFTER WORK"
    }

    @Test
    fun `returns null when the URL names no weekday`() {
        val url = "https://www.havanna-berlin.de/events"
        scraper.scrape(Jsoup.parse("<html><body><p>x</p></body></html>", url), url).shouldBeNull()
    }

    @Test
    fun `returns null when the page carries no programme block`() {
        val url = "https://www.havanna-berlin.de/friday"
        val bare = Jsoup.parse("<html><body><div data-content-field=\"main-content\"></div></body></html>", url)
        scraper.scrape(bare, url).shouldBeNull()
    }
}
