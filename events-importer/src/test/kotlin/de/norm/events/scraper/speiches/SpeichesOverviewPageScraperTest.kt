package de.norm.events.scraper.speiches

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** The fixture was saved on 2026-10-08; the clock stands on that day. */
class SpeichesOverviewPageScraperTest {
    private val baseUrl = "http://www.rockradio.de/rr_termine_speiche_werbung_termine_raumerstr.php"
    private val clock: Clock = Clock.fixed(Instant.parse("2026-10-08T12:00:00Z"), ZoneOffset.UTC)

    private val events by lazy {
        SpeichesOverviewPageScraper(clock).scrape(fixtureDocument("speiches/speiches-overview.html", baseUrl), baseUrl)
    }

    private fun on(
        date: String,
        time: String = "20:00"
    ) = events.single { it.eventDate == LocalDate.parse(date) && it.startTime == LocalTime.parse(time) }

    @Test
    fun `reads every dated night at the pub, and skips the Club23 rows and the 01-01 placeholders`() {
        // 46 rows: 3 at Club23, and 3 placeholders dated 01.01. that fit no weekday.
        events shouldHaveSize 40
        events.map { it.eventDate } shouldNotContain LocalDate.of(2027, 1, 1)
        events.map { it.eventDate.year }.toSet() shouldBe setOf(2026, 2027)
    }

    @Test
    fun `reads a concert row`() {
        val event = on("2026-10-09")

        event.title shouldBe "Torsten Turinsky"
        event.subtitle shouldBe "Blues & Roots auf 8-Saiter u. Zigarrenkisten- Gitarren"
        event.eventType shouldBe EventType.CONCERT.name
        event.genre shouldBe "Blues"
        event.free shouldBe true
        event.imageUrl shouldBe "http://www.rockradio.de/images/torsten-turinsky_2025.jpg"
        event.sourceUrl shouldBe "http://www.rockradio.de/veranstaltungen_info.php?auswahl_lfdnr=48298"
        event.sourceId shouldBe "speiches:48298"
        event.artists.map { it.name } shouldContainExactly listOf("Torsten Turinsky")
    }

    @Test
    fun `cuts instrument notes and country tags off the names`() {
        on("2026-10-10").artists.map { it.name } shouldContainExactly listOf("Marcos Coll", "Remy Bankyln")
        on("2026-11-01", "19:59").artists.map { it.name } shouldContainExactly listOf("Emiliano Juarez", "Dai Gallo", "Marcos Coll")
        on("2026-10-31").artists.map { it.name } shouldContainExactly listOf("Rico Mc Clarrin & The Grateful Natives")
        on("2026-10-16").artists.map { it.name } shouldContainExactly listOf("The Shallaras")
        on("2026-10-20", "18:00").artists.map { it.name } shouldContainExactly listOf("Kurt Buschmann", "Proud Fools")
    }

    private fun datesOn(
        day: String,
        cell: String
    ): List<LocalDate> {
        val link = "<a href='veranstaltungen_info.php?auswahl_lfdnr=48310'>"
        val html =
            "<table><tr><td>$link$cell</a></td><td>20.00</td><td>${link}Konzert</a><br>Ort: Speiche</td>" +
                "<td></td><td>Proud Fools - Blues</td></tr></table>"
        val onDay = Clock.fixed(Instant.parse("${day}T12:00:00Z"), ZoneOffset.UTC)
        return SpeichesOverviewPageScraper(onDay).scrape(Jsoup.parse(html, baseUrl), baseUrl).map { it.eventDate }
    }

    @Test
    fun `reads a 1 January row from 31 days ahead on, and any other day up to a year ahead`() {
        datesOn("2026-11-30", "Fr&nbsp;01.01.").shouldBeEmpty()
        datesOn("2026-12-01", "Fr&nbsp;01.01.") shouldContainExactly listOf(LocalDate.of(2027, 1, 1))
        datesOn("2027-01-02", "Fr&nbsp;01.01.") shouldContainExactly listOf(LocalDate.of(2027, 1, 1))
        datesOn("2026-11-30", "Sa&nbsp;02.01.") shouldContainExactly listOf(LocalDate.of(2027, 1, 2))
        datesOn("2026-10-08", "Sa&nbsp;05.06.") shouldContainExactly listOf(LocalDate.of(2027, 6, 5))
    }

    private fun concertRow(text: String): ScrapedEvent {
        val link = "javascript:va_info1(\"veranstaltungen_info.php?auswahl_lfdnr=48310\")"
        val html =
            "<table><tr><td><a href='$link'>Sa&nbsp;24.10.</a></td><td><a href='$link'>20.00</a></td>" +
                "<td><a href='$link'>Konzert</a><br>Ort: Speiche</td><td></td><td><a href='$link'>$text</a></td></tr></table>"
        return SpeichesOverviewPageScraper(clock).scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
    }

    private fun actsOfRow(text: String): List<String> = concertRow(text).artists.map { it.name }

    // Event 21371 billed the whole title as one act.
    @Test
    fun `parts the names a bracketed instrument note follows`() {
        actsOfRow("Leo Pogodda (g,voc) Ori Davidson (b) Carlos Längert (dr)") shouldContainExactly
            listOf("Leo Pogodda", "Ori Davidson", "Carlos Längert")
    }

    @Test
    fun `keeps a name written all lower case whole`() {
        // Event 12518.
        actsOfRow("glass and stone - famous rock cover and best own blues mit Heinz Glass und Edward Stone<br>Eintritt frei") shouldContainExactly
            listOf("glass and stone")
    }

    @Test
    fun `cuts a leading mit off the title and the act`() {
        // Event 17578.
        val row = concertRow("mit Roman J Koschuth")

        row.title shouldBe "Roman J Koschuth"
        row.artists.map { it.name } shouldContainExactly listOf("Roman J Koschuth")
    }

    @Test
    fun `a Lesung label makes a Konzert row a reading that bills its authors`() {
        // Event 12519.
        val reading = concertRow("Lesung: Martin Puttke, Bastienne Voss - Vater und Tochter lesen aus ihren Debüts -Vier Irre - auf verschlungenen Wegen-")

        reading.eventType shouldBe EventType.READING.name
        reading.artists.map { it.name } shouldContainExactly listOf("Martin Puttke", "Bastienne Voss")
    }

    @Test
    fun `cuts a genre list glued to the last act or its country tag`() {
        actsOfRow("Emiliano Degl´Innocenti & Tom Blacksmith (ITA/D )- Blues, Soul, Rock´n´Roll - Eintritt frei") shouldContainExactly
            listOf("Emiliano Degl'Innocenti", "Tom Blacksmith")
        actsOfRow("Kurt Buschmann ( USA / D )- Blues - Eintritt frei") shouldContainExactly listOf("Kurt Buschmann")
        actsOfRow("Kurt Buschmann- Blues, Folk") shouldContainExactly listOf("Kurt Buschmann")
    }

    @Test
    fun `cuts a Christmas label after the last act (event 18876)`() {
        actsOfRow("Jürgen Gehrhardt, Carlos Dalelane X-Mas Groove- Blues, Soul, Rock´n´Roll - Eintritt immer frei") shouldContainExactly
            listOf("Jürgen Gehrhardt", "Carlos Dalelane")
    }

    @Test
    fun `a house series names its band before spielt, and the repeat note leaves the subtitle`() {
        val jazz = on("2026-10-11")
        jazz.title shouldBe "Jazz am Sonntag"
        jazz.subtitle shouldBe "Roamer Street Rag Band spielt Oldtime Jazz, Ragtime, Swing"
        jazz.artists.map { it.name } shouldContainExactly listOf("Roamer Street Rag Band")

        on("2026-10-19", "19:00").artists.shouldBeEmpty()
    }

    @Test
    fun `bills the host an open stage names after mit (event 22605)`() {
        actsOfRow("Speiches Open Stage mit Steffen Siegmund - Musicians Welcome! Folk,Blues,Soul") shouldContainExactly listOf("Steffen Siegmund")
        actsOfRow("Speiches Open Stage - mit Martin Rose + Very Special Guest, Musicians Welcome!") shouldContainExactly listOf("Martin Rose")
        actsOfRow("Speiches Open Stage mit Gästen - Musicians Welcome!").shouldBeEmpty()
    }

    @Test
    fun `cuts an entry note inside a segment, and folds the venue's acute apostrophes`() {
        val shallaras = on("2026-10-16")
        shallaras.subtitle shouldBe "50's-60's Rock'n'roll and Rhythm'n'Blues"
        shallaras.free shouldBe true

        on("2026-10-12", "19:00").subtitle shouldBe "mit Martin Rose + Very Special Guest, Musicians Welcome!"
        shallaras.genre shouldBe "Rock'n'Roll"
    }

    @Test
    fun `a concert row without the entry note is free, and a broadcast without it is not`() {
        events.single { it.sourceId == "speiches:48150" }.free shouldBe true
        events.single { it.sourceId == "speiches:41176" }.free shouldBe false
        // Event 12519, a reading the table files as `Konzert`.
        concertRow("Lesung: Martin Puttke, Bastienne Voss - Vater und Tochter lesen aus ihren Debüts").free shouldBe true
    }

    @Test
    fun `a concert row that names a euro amount is free only with the entry note`() {
        concertRow("Proud Fools - Blues - Eintritt 10 €").free shouldBe false
        concertRow("Proud Fools - Blues - Eintritt frei, Spende ab 5 €").free shouldBe true
    }

    @Test
    fun `a rockradio broadcast is OTHER and names no act`() {
        val talk = on("2026-10-11", "16:00")
        talk.title shouldBe "Wahl zum Abgeordnetenhaus von Berlin"
        talk.eventType shouldBe EventType.OTHER.name
        talk.artists.shouldBeEmpty()
    }

    @Test
    fun `links a broadcast to its sendung_info page and keeps the number as the key (#7145)`() {
        val talk = on("2026-10-11", "16:00")
        talk.sourceUrl shouldBe "http://www.rockradio.de/sendung_info.php?auswahl_lfdnr=41176"
        talk.sourceId shouldBe "speiches:41176"
    }

    @Test
    fun `a rockradio broadcast that names an interview is a reading`() {
        val link = "javascript:va_info1(\"veranstaltungen_info.php?auswahl_lfdnr=48311\")"
        val html =
            "<table><tr><td><a href='$link'>Di&nbsp;27.10.</a></td><td><a href='$link'>19.00</a></td>" +
                "<td><a href='$link'>rockradio.de-live</a><br>Ort: Speiche</td><td></td>" +
                "<td><a href='$link'>im Gespräch mit Lutz Schramm, RadioMacher</a></td></tr></table>"

        val talk = SpeichesOverviewPageScraper(clock).scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        talk.eventType shouldBe EventType.READING.name
        talk.artists.shouldBeEmpty()
    }

    @Test
    fun `reads a year-end row into the next year by its weekday`() {
        on("2027-01-26", "19:00").title shouldBe "Speiches Open Stage"
    }

    @Test
    fun `cuts a style list glued with commas out of the subtitle and keeps it for the genre`() {
        // Event 13037.
        val stage =
            concertRow("Speiches Open Stage - mit Martin Rose + Very Special Guest, Musicians Welcome! Folk,Blues,Soul,Jazz,Country,SingerSongwriter...")

        stage.subtitle shouldBe "mit Martin Rose + Very Special Guest, Musicians Welcome!"
        stage.genre?.contains("Blues") shouldBe true
        concertRow("Proud Fools - Americana, Country, Folk, Blues, Rock").subtitle shouldBe "Americana, Country, Folk, Blues, Rock"
    }

    @Test
    fun `reads a row that names its line-up first as the band and its style`() {
        // Event 12888, verbatim.
        val row =
            concertRow(
                "Pad Schneider u. Wille Borchert = Brother Loui (Pad Schneider & Wille Borchert) " +
                    "Rhythm&Blues, Rock´n´Roll, Beat, Rocksongs - immer Eintritt frei"
            )

        row.title shouldBe "Brother Loui"
        row.subtitle shouldBe "Rhythm&Blues, Rock'n'Roll, Beat, Rocksongs"
        row.artists.map { it.name } shouldContainExactly listOf("Brother Loui")
        row.free shouldBe true
        row.genre shouldBe "Blues, Rock'n'Roll"
        row.eventType shouldBe EventType.CONCERT.name
    }

    @Test
    fun `keeps the band of a row that names the band first`() {
        val row = on("2026-10-16")

        row.title shouldBe "The Shallaras = Angela Cory + Mauro Pandolfino"
        row.subtitle shouldBe "50's-60's Rock'n'roll and Rhythm'n'Blues"
        row.artists.map { it.name } shouldContainExactly listOf("The Shallaras")
    }

    @Test
    fun `reads the line-up first with a dash before the style, with no style, and with a long line-up`() {
        val dashed = concertRow("Ann Lee u. Bo Kay = Duo Nord (Ann Lee & Bo Kay) - Blues, Soul - Eintritt frei")
        dashed.title shouldBe "Duo Nord"
        dashed.subtitle shouldBe "Blues, Soul"
        dashed.artists.map { it.name } shouldContainExactly listOf("Duo Nord")

        val bare = concertRow("Ann Lee u. Bo Kay = Duo Nord (Ann Lee & Bo Kay)")
        bare.title shouldBe "Duo Nord"
        bare.subtitle shouldBe null

        concertRow("Ann Lee, Bo Kay und Cy Dean = Trio Ost (Ann Lee & Bo Kay + Cy Dean) Folk").title shouldBe "Trio Ost"
    }

    @Test
    fun `keeps the band first when the brackets do not repeat the names before the equals sign`() {
        val row = concertRow("The Shallaras = Angela Cory + Mauro Pandolfino (USA) Blues - Eintritt frei")

        row.title shouldBe "The Shallaras = Angela Cory + Mauro Pandolfino (USA) Blues"
        row.artists.map { it.name } shouldContainExactly listOf("The Shallaras")
    }

    @Test
    fun `bills the name of a tribute band, not the act it plays`() {
        // Event 13039.
        val row = concertRow("Van Morrison Tribute Band  Madame George - Eintritt immer frei")

        row.title shouldBe "Van Morrison Tribute Band Madame George"
        row.artists.map { it.name } shouldContainExactly listOf("Madame George")
        actsOfRow("Dirty Work - The Real Rolling Stones Tribute Band unplugged Show") shouldContainExactly listOf("Dirty Work")
    }
}
