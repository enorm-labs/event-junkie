package de.norm.events.scraper.sisyphos

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [SisyfanTimetableScraper], against a snapshot of the sisy.fan page of the weekend of
 * 25–28 September 2026 on five floors, which shares the home page's timetable markup, and a snapshot
 * of the home page itself.
 */
class SisyfanTimetableScraperTest {
    private val scraper = SisyfanTimetableScraper()

    private val weekends: List<ScrapedEvent> by lazy { scraper.scrape(fixtureDocument("sisyphos/sisyfan-weekend.html", WEEKEND_URL)) }

    private val weekend: ScrapedEvent by lazy { weekends.single() }

    @Test
    fun `the weekend is one party keyed on its Friday`() {
        weekend.title shouldBe "HAPPY RAVE HAPPY LIFE"
        weekend.eventType shouldBe EventType.PARTY.name
        weekend.sourceId shouldBe "sisyphos:2026-09-25"
    }

    @Test
    fun `the event runs from the first set to the last`() {
        weekend.eventDate shouldBe LocalDate.of(2026, 9, 25)
        weekend.startTime shouldBe LocalTime.of(22, 0)
        weekend.endDate shouldBe LocalDate.of(2026, 9, 28)
        weekend.endTime shouldBe LocalTime.of(10, 0)
    }

    @Test
    fun `the weekend page is both the source and the credit`() {
        weekend.sourceUrl shouldBe "https://sisy.fan/events/from/25.09.2026/to/28.09.2026"
        weekend.lineupSourceUrl shouldBe weekend.sourceUrl
    }

    @Test
    fun `the home page's weekend takes its title from the linked heading`() {
        val home = scraper.scrape(fixtureDocument("sisyphos/sisyfan-home.html", "https://sisy.fan/")).single()
        home.title shouldBe "HIGHNACHTEN"
        home.sourceId shouldBe "sisyphos:2026-12-24"
        home.sourceUrl shouldBe "https://sisy.fan/events/from/24.12.2026/to/25.12.2026"
        home.artists.groupingBy { it.stage }.eachCount() shouldBe mapOf("Hammahalle" to 3, "Wintergarten" to 7)
    }

    @Test
    fun `every set on every floor is an act, and break rows are none`() {
        weekend.artists shouldHaveSize 54
        weekend.artists.groupingBy { it.stage }.eachCount() shouldBe
            mapOf("Hammahalle" to 10, "Wintergarten" to 20, "Strand" to 10, "Dampfer" to 9, "Tunnel" to 5)
        weekend.artists.map { it.name } shouldNotContain "Break (16h)"
    }

    @Test
    fun `a set carries its start and end`() {
        val set = weekend.artists.first { it.name == "Micha Stahl" }
        set.stage shouldBe "Hammahalle"
        set.setStart shouldBe Instant.parse("2026-09-25T22:00:00Z")
        set.setEnd shouldBe Instant.parse("2026-09-26T01:00:00Z")
    }

    @Test
    fun `a b2b slot gives both acts the slot`() {
        val slot = weekend.artists.filter { it.name == "Freudenthal" || it.name == "Saeuer" }
        slot.map { it.name } shouldContainExactly listOf("Freudenthal", "Saeuer")
        slot.map { it.setStart }.distinct() shouldHaveSize 1
    }

    @Test
    fun `a live suffix is not part of the name`() {
        val names = weekend.artists.map { it.name }
        names.filter { Regex("""\blive\)?$""", RegexOption.IGNORE_CASE).containsMatchIn(it) }.shouldBeEmpty()
        names.contains("An On Bast") shouldBe true
        names.contains("TAMADA") shouldBe true
    }

    @Test
    fun `a concert marker is not part of the name`() {
        val names = weekend.artists.map { it.name }
        names.filter { it.contains("konzert", ignoreCase = true) }.shouldBeEmpty()
        names.contains("Tegel Boys") shouldBe true
        names.contains("The Magic Touch") shouldBe true
    }

    @Test
    fun `either spelling of the concert marker goes, with an asterisk missing or beside a live suffix`() {
        val billed =
            listOf(
                "Matze Sampler *KONZERT*",
                "Tasheeno *Konzert*",
                "Die Ganz Lange Kapelle Vom Kleinen Fluss Am Großen See *konzert",
                "Ohne Anfang Konzert*",
                "An On Bast - Live *KONZERT*",
                "TAMADA *Konzert* (live)",
                "Micha Stahl",
                "Hauskonzert"
            )
        actsOf(billed) shouldContainExactly
            listOf(
                "Matze Sampler",
                "Tasheeno",
                "Die Ganz Lange Kapelle Vom Kleinen Fluss Am Großen See",
                "Ohne Anfang",
                "An On Bast",
                "TAMADA",
                "Micha Stahl",
                "Hauskonzert"
            )
    }

    @Test
    fun `a bare trailing Konzert without an asterisk stays in the name`() {
        actsOf(listOf("Tanz Konzert")) shouldContainExactly listOf("Tanz Konzert")
    }

    @Test
    fun `a slot that names two acts and their formats bills each act in the slot`() {
        val html =
            """
            <div class="timetable"><h1>DIA DE LOS MUERTOS <span class="event-dates">30.10.2026 – 02.11.2026</span></h1>
            <section id="floor-3" aria-label="Strand"><h2>Strand</h2><table><tbody>
            <tr data-start="1793559600000" data-end="1793563200000">
            <td><div class="lineup"><a href="/artists/1">Mariachi Leyendas &amp; Folklore Mexico Konzert &amp; Tanz</a></div></td></tr>
            </tbody></table></section></div>
            """.trimIndent()
        val acts = scraper.scrape(Jsoup.parse(html)).single().artists
        acts.map { it.name } shouldContainExactly listOf("Mariachi Leyendas", "Folklore Mexico")
        acts.map { it.stage }.distinct() shouldContainExactly listOf("Strand")
        acts.map { it.setStart }.distinct() shouldContainExactly listOf(Instant.parse("2026-11-01T19:00:00Z"))
        acts.map { it.setEnd }.distinct() shouldContainExactly listOf(Instant.parse("2026-11-01T20:00:00Z"))
    }

    @Test
    fun `a format list goes in either joiner and any case, and splits only into as many acts as it names`() {
        val billed =
            listOf(
                "Tasheeno Konzert",
                "Tasheeno Konzert & Tanz",
                "Die Ganz Lange Kapelle Vom Kleinen Fluss Am Großen See & Das Tanzensemble Der Mexikanischen Gemeinde Berlin Konzert und Tanz",
                "Ana & Ben & Cleo LESUNG & performance & Konzert",
                "Pavelo & Schnell & Folklore Mexico Konzert & Tanz",
                "Konzert & Tanz",
                "Tanzkonzert & Tanz"
            )
        actsOf(billed) shouldContainExactly
            listOf(
                "Tasheeno Konzert",
                "Tasheeno",
                "Die Ganz Lange Kapelle Vom Kleinen Fluss Am Großen See",
                "Das Tanzensemble Der Mexikanischen Gemeinde Berlin",
                "Ana",
                "Ben",
                "Cleo",
                "Pavelo & Schnell & Folklore Mexico",
                "Konzert & Tanz",
                "Tanzkonzert & Tanz"
            )
    }

    @Test
    fun `a hybrid or liveact marker is not part of the name, in any case and with an asterisk missing`() {
        val billed =
            listOf(
                "Christopher Coe *Hybrid",
                "Chow Chow Disco *Liveact",
                "Yetti Meissner *HYBRID*",
                "Jonas Xenon liveact*",
                "Oort *Hybrid* *Konzert*",
                "Hybrid Minds",
                "Liveact Larry"
            )
        actsOf(billed) shouldContainExactly
            listOf("Christopher Coe", "Chow Chow Disco", "Yetti Meissner", "Jonas Xenon", "Oort", "Hybrid Minds", "Liveact Larry")
    }

    @Test
    fun `a slot named only by a marker bills no act`() {
        actsOf(listOf("Madame Charlie", "*Secret", "*SECRET*", "Secret*", "*Konzert*", "*Hybrid", "*Chill Halle*", "*Chill Halle", "Oort")) shouldContainExactly
            listOf("Madame Charlie", "Oort")
    }

    @Test
    fun `a name that only contains Secret stays`() {
        actsOf(listOf("Secret Society", "Secret")) shouldContainExactly listOf("Secret Society", "Secret")
    }

    @Test
    fun `a weekend with no sets yet is no event`() {
        val html =
            """
            <div class="timetable"><h1>NEXT <span class="event-dates">02.10.2026 – 05.10.2026</span></h1>
            <section id="floor-1" aria-label="Hammahalle"><table><tbody></tbody></table></section></div>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html)).shouldBeEmpty()
    }

    @Test
    fun `a page without a timetable throws, so a markup change is not read as a quiet week`() {
        shouldThrow<UnparsedTimetableException> { scraper.scrape(Jsoup.parse("<h2>Events</h2>")) }
    }

    @Test
    fun `a timetable whose heading carries no dates is no event`() {
        scraper.scrape(Jsoup.parse("""<div class="timetable"><h1>NO DATES</h1></div>""")).shouldBeEmpty()
    }

    /** The act names of a one-floor weekend that bills each of [names] in a slot of its own. */
    private fun actsOf(names: List<String>): List<String> {
        val rows =
            names.joinToString("") { name ->
                "<tr data-start=\"1792785600000\" data-end=\"1792796400000\">" +
                    "<td><div class=\"lineup\"><a href=\"/artists/x\">$name</a></div></td></tr>"
            }
        val html =
            """
            <div class="timetable"><h1>RAVE.IOLI <span class="event-dates">23.10.2026 – 26.10.2026</span></h1>
            <section id="floor-1" aria-label="Hammahalle"><table><tbody>$rows</tbody></table></section></div>
            """.trimIndent()
        return scraper
            .scrape(Jsoup.parse(html))
            .single()
            .artists
            .map { it.name }
    }

    private companion object {
        const val WEEKEND_URL = "https://sisy.fan/events/from/25.09.2026/to/28.09.2026"
    }
}
