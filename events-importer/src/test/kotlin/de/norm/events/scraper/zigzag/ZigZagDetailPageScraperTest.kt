package de.norm.events.scraper.zigzag

import de.norm.events.artist.artistSlugFor
import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.splitBilingualDescription
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

class ZigZagDetailPageScraperTest {
    private val scraper = ZigZagDetailPageScraper()

    private fun page(name: String) = scraper.scrape(fixtureDocument("zigzag/$name", "https://www.zigzag-jazzclub.berlin/program-mai/x"))

    @Test
    fun `reads times, admission, ticket link and blurb`() {
        val detail = page("zigzag-detail.html")

        detail.startTime shouldBe LocalTime.of(20, 0)
        detail.doorsTime shouldBe LocalTime.of(19, 0)
        detail.price shouldBe BigDecimal("25")
        detail.ticketUrl shouldBe "https://www.eventim-light.com/de/a/665710997ed5f05a0e32f0e9/e/6a9beca7de97322707c097a7"
        detail.elsewhere shouldBe false
        stripMarkupOrNull(detail.description)!! shouldStartWith "Das Roland Satterwhite Quartet wurde 2025 gegründet"
        detail.description shouldNotContain "Tickets"
        detail.description shouldNotContain "scroll down"
    }

    @Test
    fun `reads the jam session's split time and box-office price`() {
        val detail = page("zigzag-detail-jam.html")

        detail.startTime shouldBe LocalTime.of(20, 0)
        detail.doorsTime shouldBe LocalTime.of(19, 0)
        detail.price shouldBe BigDecimal("20")
        detail.ticketUrl.shouldBeNull()
    }

    @Test
    fun `flags a concert at another location and keeps the first of two shows`() {
        val detail = page("zigzag-detail-elsewhere.html")

        detail.elsewhere shouldBe true
        detail.startTime shouldBe LocalTime.of(18, 0)
        detail.price shouldBe BigDecimal("45")
    }

    @Test
    fun `reads a hall page, whose location is an image`() {
        val detail = page("zigzag-hall-detail.html")

        detail.startTime shouldBe LocalTime.of(20, 0)
        detail.doorsTime shouldBe LocalTime.of(19, 0)
        detail.price shouldBe BigDecimal("35")
        detail.ticketUrl shouldBe "https://www.eventim-light.com/de/a/665710997ed5f05a0e32f0e9/e/6a9a94a74d592f671999091d"
        detail.elsewhere shouldBe true
        detail.description!! shouldStartWith "Seit seinem eindrucksvollen Auftauchen"
    }

    // Event 5215's page: the address is a heading, not a paragraph.
    @Test
    fun `reads the hall's address and ticket link from a hall page that names them in text`() {
        val detail = page("zigzag-hall-detail-address.html")

        detail.atHall shouldBe true
        detail.startTime shouldBe LocalTime.of(20, 0)
        detail.doorsTime shouldBe LocalTime.of(19, 0)
        detail.ticketUrl!! shouldStartWith "https://www.eventim-light.com/de/a/665710997ed5f05a0e32f0e9/e/"
    }

    @Test
    fun `reads no hall address from a club page, a page that names a third place, or one that names it in an image`() {
        page("zigzag-detail-club.html").atHall shouldBe false
        page("zigzag-detail.html").atHall shouldBe false
        page("zigzag-detail-elsewhere.html").atHall shouldBe false
        page("zigzag-hall-detail.html").atHall shouldBe false
    }

    @Test
    fun `reads the hall's address from the location text only`() {
        fun atHall(
            blurb: String,
            location: String
        ) = scraper
            .scrape(Jsoup.parse("<div class=\"eventitem-column-content\"><p>$blurb</p><p>Tickets:</p><p>Location: $location</p></div>"))
            .atHall

        atHall("Live at the Gasometer, EUREF-Campus. Location: Torgauer Str. 12", "Hauptstr. 89, 12159 Berlin") shouldBe false
        atHall("Rock &amp; Roll Hall of Fame", "EUREF-Campus 17, 10829 Berlin") shouldBe true
        atHall("Rock &amp; Roll Hall of Fame", "Torgauer Straße 12-15") shouldBe true
    }

    @Test
    fun `bills a tribute night's line-up by name, without instrument or country`() {
        val detail = page("zigzag-detail-tribute.html")

        detail.artists.map { it.name } shouldBe listOf("Mette Nadja Hansen", "Eldar Tsalikov", "Declan Forde", "James Banner", "Ugo Alluni")
        detail.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.HEADLINER)
    }

    // Event 14571, The JIB Sessions on 2026-12-07: two bands under "Zweite Band:" and "Erste Band:", one musician a line.
    @Test
    fun `bills both bands of a JIB Sessions night by musician, not their band headings`() {
        page("zigzag-detail-jib.html").artists.map { it.name } shouldBe
            listOf(
                "Nick Olter",
                "Dima Bondarev",
                "Igor Osypov",
                "Péter Somos",
                "Pip van Eeden",
                "Irma Neumüller",
                "Käthe Johanning",
                "Darius Blair",
                "Salim Bouamama",
                "Dominik Witte"
            )
    }

    @Test
    fun `reads an en-dash line-up and one broken by line breaks`() {
        page("zigzag-detail.html").artists.map { it.name } shouldBe
            listOf("Roland Satterwhite", "David Preston", "Olivia Trummer", "Makar Novikov", "Ivars Arutyunyan")
        page("zigzag-detail-jam.html").artists.map { it.name } shouldBe listOf("URI GINCEL", "PAUL KLEBER", "TOBIAS BACKHAUS")
    }

    @Test
    fun `reads a line-up without countries and with a dash against the name`() {
        val detail =
            scraper.scrape(
                Jsoup.parse(
                    """
                    <div class="eventitem-column-content">
                      <h3>JOHANN GIESECKE- Trombone&nbsp;</h3>
                      <h3>Leander Neidig - keys / MusiCAL DIRECTOR</h3>
                      <p>Freuen Sie sich auf einen Abend - mit Soul, Funk und Jazz!</p>
                      <p>(for English please scroll down)</p>
                      <p>Max Kietov - bass</p>
                    </div>
                    """.trimIndent()
                )
            )

        detail.artists.map { it.name } shouldBe listOf("JOHANN GIESECKE", "Leander Neidig")
    }

    // Event 13835's page: the band, then its guest on a line of its own.
    @Test
    fun `bills a special guest beside the band`() {
        val detail =
            scraper.scrape(
                Jsoup.parse(
                    """
                    <div class="eventitem-column-content">
                      <h3>Mike Russell - vocals/guitar (USA)<br>Rudi Redl - keys (DE)<br>DiCarlo - drums  (USA)<br>Special Guest: MFA Kera (vocals)</h3>
                      <p>Liebe Freunde des ZigZag-Jazzclub: Frohes neues Jahr!</p>
                    </div>
                    """.trimIndent()
                )
            )

        detail.artists.map { it.name } shouldBe listOf("Mike Russell", "Rudi Redl", "DiCarlo", "MFA Kera")
    }

    // Events 17243 and 17244: each blurb paragraph is a paragraph of the description, the line-up one paragraph.
    @Test
    fun `separates the blurb's paragraphs by a blank line and keeps the line-up together`() {
        val detail =
            scraper.scrape(
                Jsoup.parse(
                    """
                    <div class="eventitem-column-content">
                      <p>Lisa Bassenge – Vocals (DE)</p>
                      <p>Anna Example – Piano (DE)</p>
                      <p>Die Sängerin singt Lieder über die Liebe.</p>
                      <p>Ein Abend voller Melodien.</p>
                      <p>Tickets:</p>
                    </div>
                    """.trimIndent()
                )
            )

        detail.description shouldBe
            "Lisa Bassenge – Vocals (DE)\nAnna Example – Piano (DE)\n\nDie Sängerin singt Lieder über die Liebe.\n\nEin Abend voller Melodien."
    }

    // Events 17245 and 17247: a musician with two countries.
    @Test
    fun `reads a line-up line that names two countries`() {
        val detail =
            scraper.scrape(
                Jsoup.parse(
                    """
                    <div class="eventitem-column-content">
                      <p>Jeff Aug - Guitar (USA/DE)</p>
                      <p>Torsten Goods – Guitar, Vocals (DE/IE)</p>
                      <p>Murat Parlak – Piano (TR)</p>
                    </div>
                    """.trimIndent()
                )
            )

        detail.artists.map { it.name } shouldBe listOf("Jeff Aug", "Torsten Goods", "Murat Parlak")
    }

    // Event 12837's page, verbatim: the venue dropped the opening bracket of Kelvin Sholar's country.
    @Test
    fun `reads a country that lost its opening bracket`() {
        val detail =
            scraper.scrape(
                Jsoup.parse(
                    """
                    <div class="eventitem-column-content">
                      <h3>Fuasi Abdul-Khaliq - ten sax (USA)</h3>
                      <h3>Kelvin Sholar - piano USA)</h3>
                      <h3>Geoffroy de Masure - trombone (FR)</h3>
                      <h3>Charles Sammons - bass (USA)</h3>
                      <h3>Kenny Martin - drums (USA)</h3>
                    </div>
                    """.trimIndent()
                )
            )

        detail.artists.map { it.name } shouldBe
            listOf("Fuasi Abdul-Khaliq", "Kelvin Sholar", "Geoffroy de Masure", "Charles Sammons", "Kenny Martin")
        // Production stores artist 7563 as `Fuasi Abdul Khaliq`, and this name has to reach that row.
        artistSlugFor(detail.artists.first().name) shouldBe artistSlugFor("Fuasi Abdul Khaliq")
    }

    @Test
    fun `bills no one from a line-up without a dash`() {
        page("zigzag-hall-detail.html").artists.shouldBeEmpty()
    }

    @Test
    fun `returns an empty detail for a page without a body`() {
        val detail = scraper.scrape(Jsoup.parse("<html><body></body></html>"))

        detail.description.shouldBeNull()
        detail.startTime.shouldBeNull()
        detail.price.shouldBeNull()
        detail.elsewhere shouldBe false
    }

    // The page says "(for English please scroll down)" and nothing where the English starts (#330).
    @Test
    fun `cuts the blurb where it turns English and drops the pointer`() {
        val detail = page("zigzag-detail.html")

        val german = stripMarkupOrNull(detail.description).shouldNotBeNull()
        german shouldStartWith "Das Roland Satterwhite Quartet wurde 2025 gegründet"
        german shouldNotContain "scroll down"
        german shouldNotContain "The Roland Satterwhite Quartet"
        stripMarkupOrNull(detail.descriptionAlt).shouldNotBeNull() shouldStartWith "The Roland Satterwhite Quartet was founded in 2025"
    }

    // "Nicht verpassen!" and the first English line are too short to call; each goes with the language it leans to.
    @Test
    fun `gives the lines too short to call to the half they lean to, and the session host to both`() {
        val detail = page("zigzag-detail-jam.html")

        detail.description.shouldNotBeNull() shouldEndWith "Nicht verpassen!"
        stripMarkupOrNull(detail.descriptionAlt).shouldNotBeNull() shouldStartWith "Session Host: Uri Gincel\n\nHippest session in town!!\n\nLike every Tuesday"
    }

    // The venue bolds each band and musician where the blurb introduces them (#6023).
    @Test
    fun `keeps the bold and italic of the blurb`() {
        val detail = page("zigzag-detail.html")

        detail.description.shouldNotBeNull() shouldStartWith "Das **Roland Satterwhite Quartet** wurde 2025 gegründet"
        detail.descriptionAlt.shouldNotBeNull() shouldContain "**Roland Satterwhite**"
        page("zigzag-detail-jib.html").description.shouldNotBeNull() shouldContain "_Erste Band:_"
    }

    // With markup the pointer line is `**_(for English please scroll down)_**`; the split still finds it and drops it.
    @Test
    fun `cuts a blurb whose pointer line is bold and italic`() {
        val detail = page("zigzag-detail-jam.html")

        detail.description.shouldNotBeNull() shouldNotContain "scroll down"
        detail.descriptionAlt.shouldNotBeNull() shouldNotContain "scroll down"
    }

    @Test
    fun `reads times and free entry from a page without a tickets heading`() {
        // Event 20275's page: the block opens on its "Beginn:" line.
        val detail =
            scraper.scrape(
                Jsoup.parse(
                    """
                    <div class="eventitem-column-content">
                      <h3>Despina Paraschou - vocals (GR)</h3>
                      <p>Bei freiem Eintritt erlebt ihr <strong>REM♭ETIX</strong> ganz aus der Nähe.</p>
                      <p><strong>Beginn:</strong> 20:00 Uhr (Einlass ab 19:00 Uhr)<br><strong>Show:</strong> 20:00 (doors at 19:00)</p>
                      <p><strong>Eintritt frei / Free admission</strong><br>Wir sammeln freiwillige Spenden.</p>
                    </div>
                    """.trimIndent()
                )
            )

        detail.startTime shouldBe LocalTime.of(20, 0)
        detail.doorsTime shouldBe LocalTime.of(19, 0)
        detail.free shouldBe true
        detail.price.shouldBeNull()
        detail.description shouldBe "Bei freiem Eintritt erlebt ihr **REM♭ETIX** ganz aus der Nähe."
        page("zigzag-detail.html").free shouldBe false
    }

    // Each half strips to the words it stored before #6023, so the split cuts where it cut before.
    @Test
    fun `strips the markup to the plain halves stored before`() {
        FIXTURES.forEach { fixture ->
            val document = fixtureDocument("zigzag/$fixture.html", "https://www.zigzag-jazzclub.berlin/program-mai/x")
            val detail = scraper.scrape(document)
            val (original, alt) = plainHalves(document)
            stripMarkupOrNull(detail.description)?.replace(SPACING, " ") shouldBe original?.replace(SPACING, " ")
            stripMarkupOrNull(detail.descriptionAlt)?.replace(SPACING, " ") shouldBe alt?.replace(SPACING, " ")
        }
    }

    /** The halves as the scraper stored them before #6023, each paragraph's plain text a blank line apart. */
    private fun plainHalves(document: Document): Pair<String?, String?> {
        val paragraphs = document.select(".eventitem-column-content p")
        val ticketsAt = paragraphs.indexOfFirst { Regex("""tickets\s*:""", RegexOption.IGNORE_CASE).matches(it.text().trim()) }
        val lines = (if (ticketsAt >= 0) paragraphs.take(ticketsAt) else paragraphs.toList()).map { it.text().trim() }.filter { it.isNotEmpty() }
        val split = splitBilingualDescription(lines.joinToString("\n\n"))
        val pointer = Regex("""\(for english please scroll down\)""", RegexOption.IGNORE_CASE)
        return (split?.original ?: lines.filterNot { pointer.matches(it) }.joinToString("\n\n").ifEmpty { null }) to split?.alt
    }

    private companion object {
        val SPACING = Regex("""\s+""")
        val FIXTURES =
            listOf(
                "zigzag-detail",
                "zigzag-detail-club",
                "zigzag-detail-elsewhere",
                "zigzag-detail-jam",
                "zigzag-detail-jib",
                "zigzag-detail-tribute",
                "zigzag-hall-detail",
                "zigzag-hall-detail-address"
            )
    }

    @Test
    fun `reads each numbered show of a two-show night, with its own status`() {
        val detail = page("zigzag-detail-two-shows.html")

        detail.shows shouldBe
            listOf(
                ZigZagShow(LocalTime.of(18, 0), LocalTime.of(17, 0), soldOut = false),
                ZigZagShow(LocalTime.of(20, 30), LocalTime.of(19, 45), soldOut = true)
            )
    }

    @Test
    fun `reads no shows from a night with one start`() {
        page("zigzag-detail.html").shows.shouldBeEmpty()
    }
}
