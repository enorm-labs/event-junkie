package de.norm.events.scraper.buergerhausneuenhagen

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [BuergerhausNeuenhagenListingPageScraper], against the saved listing of 76 tiles. */
class BuergerhausNeuenhagenListingPageScraperTest {
    private val events =
        BuergerhausNeuenhagenListingPageScraper().scrape(fixtureDocument("buergerhausneuenhagen/buergerhaus-neuenhagen-veranstaltungen.html", LISTING), LISTING)

    @Test
    fun `a tile gives the date, both clocks, the image and the id`() {
        val kunze = events.single { it.title == "Heinz Rudolf Kunze - Konzert" }

        kunze.eventDate shouldBe LocalDate.of(2026, 12, 20)
        kunze.startTime shouldBe LocalTime.of(18, 0)
        kunze.endTime shouldBe LocalTime.of(20, 30)
        kunze.endDate shouldBe LocalDate.of(2026, 12, 20)
        kunze.sourceId shouldBe "buergerhaus_neuenhagen:2859195"
        kunze.sourceUrl shouldBe "https://www.buergerhaus-neuenhagen.de/veranstaltungen/2859195/2026/12/20/heinz-rudolf-kunze-konzert"
        kunze.imageUrl shouldBe "https://fotos.verwaltungsportal.de/events/2/8/5/9/1/9/5/250701-Heinz-Rudolf-Kunze-Creator-Rene-Gaens.webp"
    }

    @Test
    fun `a tile without an end clock has only a start`() {
        val tile = events.single { it.title == "Stern-Combo Meissen" }

        tile.startTime shouldBe LocalTime.of(19, 0)
        tile.endTime shouldBe null
        tile.endDate shouldBe null
    }

    @Test
    fun `the classical concerts, markets, fairs, lectures, dance-along, blood drive and rehearsal are dropped`() {
        events shouldHaveSize 58
        val dropped = listOf("Kammerkonzerte", "Staatsorchester", "Flohmarkt", "Hochzeitsmesse", "Senioren-Universität", "MITMACH", "Blutspende", "Chorprobe")
        dropped.forEach { word -> events.none { word in it.title } shouldBe true }
    }

    @Test
    fun `the tax office's session for pensioners is dropped (event 19014)`() {
        val tile =
            """
            <div class="event-entry-new-1">
              <div class="event-entry-new-1-time"><time datetime="2027-01-21">21. Jan 2027</time></div>
              <div class="event-entry-new-1-daytime"><time>14:00</time> Uhr</div>
              <div class="event-entry-new-1-headline"><h2><a href="/veranstaltungen/3031984/2027/01/21/finanzamt">Finanzamt vor Ort: Steuererklärung von Senioren</a></h2></div>
            </div>
            """.trimIndent()

        BuergerhausNeuenhagenListingPageScraper().scrape(Jsoup.parse(tile, LISTING), LISTING) shouldBe emptyList()
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Heinz Rudolf Kunze - Konzert|CONCERT",
            "Leipziger Pfeffermühle: „Urlaub vom Gehirn“|COMEDY",
            "Tränkler's Puppentheater – Kasper und der verzauberte Weihnachtsmann|SHOW",
            "Tabaluga und Lilli - Das drachenstarke Musical für die ganze Familie|SHOW",
            "DANCE MASTERS - Best Of Irish Dance|SHOW",
            "Magie der Travestie - Die Nacht der Ikonen|SHOW",
            "Nah dran - Der Talk im Bürgerhaus mit Egon Krenz|READING",
            "Multivisionsshow - Japan|READING",
            "Kurzfilmtag - Film ab!|SCREENING",
            "DANCE DELUXE mit DJ Thomas Lizzara|PARTY"
        ]
    )
    fun `the title types the night`(
        title: String,
        type: EventType
    ) {
        events.single { it.title == title }.eventType shouldBe type.name
    }

    private companion object {
        const val LISTING = "https://www.buergerhaus-neuenhagen.de/veranstaltungen/index.php"
    }
}
