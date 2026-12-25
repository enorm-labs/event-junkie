package de.norm.events.scraper.komoedie

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class KomoedieMonthPageScraperTest {
    private val scraper = KomoedieMonthPageScraper(KomoedieStage.KURFUERSTENDAMM)
    private val guestScraper = KomoedieMonthPageScraper(KomoedieStage.ERNST_REUTER_SAAL)
    private val may = "https://www.komoedie-berlin.de/spielplan/mai-2027.html"
    private val events = scraper.scrape(fixtureDocument("komoedie/komoedie-mai-2027.html", may), may)

    @Test
    fun `reads every performance of the month`() {
        events.size shouldBe 13
        events.map { it.sourceId }.toSet().size shouldBe 13
        events.first().eventDate shouldBe LocalDate.of(2027, 5, 14)
        events.last().eventDate shouldBe LocalDate.of(2027, 5, 30)
    }

    @Test
    fun `reads the opening night in full`() {
        val opening = events.first()

        opening.title shouldBe "Der Raub der Sabinerinnen"
        opening.startTime shouldBe LocalTime.of(19, 30)
        opening.sourceId shouldBe "komoedie_am_kurfuerstendamm:4786"
        opening.sourceUrl shouldBe "https://www.komoedie-berlin.de/produktionen/der-raub-der-sabinerinnen-2.html"
        opening.eventType shouldBe EventType.SHOW.name
        opening.typeIsFallback shouldBe true
        opening.pricePresale shouldBe BigDecimal("45")
        opening.priceNote shouldBe "45 – 85 €"
        opening.soldOut shouldBe true
        opening.ticketUrl shouldBe null
        opening.endTime shouldBe null
    }

    @Test
    fun `keeps the badge in the subtitle and reads a single price`() {
        val preview = events.first { it.sourceId == "komoedie_am_kurfuerstendamm:4857" }

        preview.subtitle?.endsWith(" · Voraufführung") shouldBe true
        preview.pricePresale shouldBe BigDecimal("35")
        preview.priceNote shouldBe null
        preview.soldOut shouldBe false
        preview.ticketUrl shouldBe "https://komoedieberlin.eventim-inhouse.de/webshop/webticket/shop?event=11350"
    }

    @Test
    fun `types a reading and a concert from the billing`() {
        val december = "https://www.komoedie-berlin.de/spielplan/dezember-2027.html"
        val rows = scraper.scrape(fixtureDocument("komoedie/komoedie-dezember-2027.html", december), december)

        rows.size shouldBe 5
        rows.first { it.title.startsWith("Das traditionelle Adventssingen") }.eventType shouldBe EventType.CONCERT.name
        rows.first { it.title == "Nussknacker und Mäusekönig" }.eventType shouldBe EventType.READING.name
    }

    @Test
    fun `gives the guest season to the Ernst-Reuter-Saal and none of it to the Kurfürstendamm`() {
        val january = "https://www.komoedie-berlin.de/spielplan/januar-2027.html"
        val document = fixtureDocument("komoedie/komoedie-januar-2027.html", january)

        scraper.scrape(document, january).shouldBeEmpty()
        val guest = guestScraper.scrape(document, january)
        guest.size shouldBe 11
        guest.map { it.sourceId }.toSet().size shouldBe 11
        guest.first().sourceId shouldBe "komoedie_ernst_reuter_saal:4665"
        guest.first().eventDate shouldBe LocalDate.of(2027, 1, 2)
    }

    @Test
    fun `gives the new house to the Kurfürstendamm and none of it to the Ernst-Reuter-Saal`() {
        guestScraper.scrape(fixtureDocument("komoedie/komoedie-mai-2027.html", may), may).shouldBeEmpty()
    }

    @Test
    fun `gives a row that names the house and the hall to the hall alone`() {
        val html =
            """
            <div id="spielplan"><a class="anchor" name="a_02-01-27"></a><div class="rahmen"><div class="tag clearfix">
            <div class="time">19.30<br /></div>
            <div class="details"><div class="productionTitle"><a href="./produktionen/x.html?ID_Vorstellung=9&amp;m=56">X</a></div>
            <p><br />Komödie am Kurfürstendamm im Ernst-Reuter-Saal</p></div></div></div></div>
            """.trimIndent()
        val document = Jsoup.parse(html, "https://www.komoedie-berlin.de/")

        scraper.scrape(document, "https://www.komoedie-berlin.de/").shouldBeEmpty()
        guestScraper.scrape(document, "https://www.komoedie-berlin.de/").single().sourceId shouldBe "komoedie_ernst_reuter_saal:9"
    }

    @Test
    fun `reads an end beside the start`() {
        val html =
            """
            <div id="spielplan"><a class="anchor" name="a_04-06-27"></a><div class="rahmen"><div class="tag clearfix">
            <div class="time">15.00 – 17.20<br /></div>
            <div class="details"><div class="productionTitle"><a href="./produktionen/x.html?ID_Vorstellung=9&amp;m=56">X</a></div>
            <p><br />Komödie am Kurfürstendamm</p></div></div></div></div>
            """.trimIndent()
        val row = scraper.scrape(Jsoup.parse(html, "https://www.komoedie-berlin.de/"), "https://www.komoedie-berlin.de/").single()

        row.startTime shouldBe LocalTime.of(15, 0)
        row.endTime shouldBe LocalTime.of(17, 20)
        row.endDate shouldBe LocalDate.of(2027, 6, 4)
    }

    // Events 21345, 21347, 21350, 21352 and 21363 billed nobody, though each teaser names its performers.
    @Test
    fun `bills the performers a special night's teaser names after mit`() {
        fun acts(
            teaser: String,
            typed: Boolean = true,
            badge: String? = null
        ) = komoedieActs(teaser, typed, badge).map { it.name }

        acts(
            "Ein musikalischer Weihnachtsspaß zwischen Engelschören und Christbaumkatastrophen, mit Oliver Mommsen und Yellow Cello",
            typed = false,
            badge = "Sonderveranstaltung"
        ) shouldBe listOf("Oliver Mommsen", "Yellow Cello")
        acts("Ein kabarettistisches Konzert mit Harald Martenstein, Musik: Yellow Cello.") shouldBe listOf("Harald Martenstein", "Yellow Cello")
        acts("Musikalische Lesung mit Katharina, Anna und Nellie Thalbach. Mit Musik von Peter Tschaikowski.") shouldBe
            listOf("Katharina Thalbach", "Anna Thalbach", "Nellie Thalbach")
        acts("mit Klaus Hoffmann und Michael Brandt") shouldBe listOf("Klaus Hoffmann", "Michael Brandt")
        acts("Geschichten, Songs und Parodien von und mit: Ami Warning, Kirsten Fuchs, Bov Bjerg, Hannes Heesch und Christoph Jungmann.") shouldBe
            listOf("Ami Warning", "Kirsten Fuchs", "Bov Bjerg", "Hannes Heesch", "Christoph Jungmann")
    }

    @Test
    fun `bills no cast of a play`() {
        komoedieActs("von Sébastien Thiéry. Mit Julia Jäger und Christoph M. Ohrt.", typed = false, badge = "Voraufführung").shouldBeEmpty()
        komoedieActs("Schwank von Franz und Paul von Schönthan. Mit Katharina Thalbach, Markus Völlenklee", typed = false, badge = null).shouldBeEmpty()
        komoedieActs("Ein Abend voller Lieder", typed = true, badge = null).shouldBeEmpty()
    }
}
