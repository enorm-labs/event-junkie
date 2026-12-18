package de.norm.events.scraper.capitolkw

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class CapitolKwSeriesPageScraperTest {
    private val url = "https://www.capitol-kw.de/reihe/S2/Kulturb%26uuml%3Bhne"
    private val events = CapitolKwSeriesPageScraper().scrape(fixtureDocument("capitolkw/capitol-kulturbuehne.html", url), url)

    @Test
    fun `reads every show of the embedded series`() {
        events shouldHaveSize 5
        events.map { it.eventDate.toString() } shouldBe listOf("2026-12-17", "2027-01-21", "2027-02-25", "2027-03-18", "2027-04-01")
    }

    @Test
    fun `reads a sold-out cabaret night in full`() {
        val distel = events.first()
        distel.title shouldBe "DISTEL-Jahresrückblick 2026: GUT IM ABGANG"
        distel.subtitle shouldBe "Gastspiel aus dem Berliner Kabarett-Theater DISTEL"
        distel.eventDate shouldBe LocalDate.of(2026, 12, 17)
        distel.startTime shouldBe LocalTime.of(20, 0)
        distel.eventType shouldBe EventType.COMEDY.name
        distel.typeIsFallback shouldBe false
        distel.soldOut shouldBe true
        distel.status shouldBe "SCHEDULED"
        distel.room shouldBe "Kultur & Filmbühne"
        distel.description!!.lines().first() shouldBe "GUT IM ABGANG"
        distel.imageUrl shouldBe "https://www.capitol-kw.de/images/Breite_400px_RGB/p_132440.jpg?v=1792780265"
        distel.sourceUrl shouldBe "https://www.capitol-kw.de/detail/132440/DISTEL-Jahresr%C3%BCckblick%202026%3A%20GUT%20IM%20ABGANG"
        distel.sourceId shouldBe "capitol_koenigs_wusterhausen:132440-2026-12-17"
        distel.ticketUrl.shouldBeNull()
    }

    @Test
    fun `a show with tickets left is not sold out, and song cabaret is comedy`() {
        val mts = events.single { it.title.startsWith("MTS") }
        mts.soldOut shouldBe false
        mts.eventType shouldBe EventType.COMEDY.name
        events.single { it.title.startsWith("ACADEMIXER") }.soldOut shouldBe false
    }

    @Test
    fun `a title bills its act before the colon, as the text spells it (events 19163, 19164)`() {
        events.associate { it.title to it.artists.map { act -> act.name } } shouldBe
            mapOf(
                "DISTEL-Jahresrückblick 2026: GUT IM ABGANG" to emptyList(),
                "MICHAEL RANZ: IN DER BLÜTE MEINER ABNUTZUNG" to listOf("Michael Ranz"),
                "ACADEMIXER: MEHR DAVON" to listOf("ACADEMIXER"),
                "SCHWARZE GRÜTZE: ELEGANT IM PORZELLANLADEN" to listOf("SCHWARZE GRÜTZE"),
                "MTS: 50 Jahre LP MUT TATENDRANG SCHÖNHEIT" to listOf("MTS")
            )
        CapitolKwSeriesPageScraper.titleActs("ABBA Tribute Show: Waterloo", null).shouldBeEmpty()
    }

    @Test
    fun `types a night by its title, then by the line above it`() {
        CapitolKwSeriesPageScraper.eventTypeOf("Lesung mit Katja Muster", null) shouldBe EventType.READING
        CapitolKwSeriesPageScraper.eventTypeOf("ABBA Tribute Show", null) shouldBe EventType.CONCERT
        CapitolKwSeriesPageScraper.eventTypeOf("MICHAEL RANZ", "Solo-Kabarett") shouldBe EventType.COMEDY
        CapitolKwSeriesPageScraper.eventTypeOf("Gala", null).shouldBeNull()
    }

    @Test
    fun `encodes the detail link as the page's JavaScript does`() {
        CapitolKwSeriesPageScraper.encodeUriComponent("MTS: 50 Jahre LP MUT TATENDRANG SCHÖNHEIT") shouldBe
            "MTS%3A%2050%20Jahre%20LP%20MUT%20TATENDRANG%20SCH%C3%96NHEIT"
        CapitolKwSeriesPageScraper.encodeUriComponent("Wer? (Live!)") shouldBe "Wer%3F%20(Live!)"
    }

    @Test
    fun `a page without the series script gives no events`() {
        CapitolKwSeriesPageScraper().scrape(Jsoup.parse("<html><body><script>var x = 1;</script></body></html>", url), url).shouldBeEmpty()
    }
}
