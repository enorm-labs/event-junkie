package de.norm.events.scraper.galilaeakirche

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

class GalilaeakircheEventPageScraperTest {
    private val scraper = GalilaeakircheEventPageScraper()

    private fun scrape(name: String) = scraper.scrape(fixtureDocument("galilaeakirche/galilaeakirche-event-$name.html", url(name)), url(name))!!

    @Test
    fun `reads the doors time, the box-office price and the band text`() {
        val event = scrape("zea")

        event.title shouldBe "ZEA / ZE4"
        event.sourceId shouldBe "galilaeakirche:zea"
        event.doorsTime shouldBe LocalTime.of(19, 30)
        event.priceBoxOffice shouldBe BigDecimal("20")
        event.pricePresale.shouldBeNull()
        event.priceNote.shouldBeNull()
        event.ticketUrl.shouldBeNull()
        event.description!! shouldStartWith "ZEA / ZE4\n\n- Arnold de Boer (Niederlande): Gitarre, Gesang\n- Xavier Charles: Klarinette"
        event.description shouldContain "Zea greift die Zeit"
    }

    @Test
    fun `reads both prices without the bracketed tiers and keeps the venue's words as a note`() {
        val event = scrape("aniqo")

        event.pricePresale shouldBe BigDecimal("20.00")
        event.priceBoxOffice shouldBe BigDecimal("24.00")
        event.priceNote!! shouldContain "Sozialpreis"
        event.ticketUrl shouldBe "https://rausgegangen.de/events/aniqo-featuring-love-supreme-jonny-0/"
        event.description!! shouldContain "The evening will be opened by Jonny"
    }

    @Test
    fun `keeps free entry as the price note`() {
        val event = scrape("chorlibri")

        event.doorsTime shouldBe LocalTime.of(17, 30)
        event.priceNote shouldBe "Eintritt: frei (Spenden erbeten)"
        event.priceBoxOffice.shouldBeNull()
    }

    @Test
    fun `reads the description field and leaves out the link fields`() {
        val event = scrape("mantic-mandala")

        event.description!! shouldStartWith "1 Church, 6 Live sets, 3 Hours of meditative drones"
        event.description shouldNotContain "Links"
    }

    @Test
    fun `keeps a table of paired presale and door tiers as a note only`() {
        val html =
            """<main><h1 class="entry-title">Zeralda</h1><div class="vsel-content"><div class="vsel-acf-eintrittspreis">""" +
                """<span class="acf-field-value">Tickets VVK//AK: 5€ // 8€ (Ermäßigt) 15€ // 18€ (Standard)</span></div></div></main>"""

        val event = scraper.scrape(Jsoup.parse(html), url("zeralda"))!!

        event.pricePresale.shouldBeNull()
        event.priceBoxOffice.shouldBeNull()
        event.priceNote shouldBe "Tickets VVK//AK: 5€ // 8€ (Ermäßigt) 15€ // 18€ (Standard)"
    }

    @Test
    fun `gives an unlabelled amount to the field's own column`() {
        val event = inline(eintritt = "Tickets: 15 €")

        event.priceBoxOffice shouldBe BigDecimal("15")
        event.pricePresale.shouldBeNull()
        event.priceNote.shouldBeNull()
    }

    @Test
    fun `gives an unlabelled presale field's amount to presale`() {
        val event = inline(vorverkauf = "Tickets: 12 €")

        event.pricePresale shouldBe BigDecimal("12")
        event.priceBoxOffice.shouldBeNull()
    }

    @Test
    fun `stores the lowest of several unlabelled amounts`() {
        inline(eintritt = "Tickets: 18 € / 15 € / 25 €").priceBoxOffice shouldBe BigDecimal("15")
    }

    @Test
    fun `stores the low end of an unlabelled price range`() {
        inline(eintritt = "Tickets: 15–20 €").priceBoxOffice shouldBe BigDecimal("15")
    }

    @Test
    fun `reads a labelled presale field and an unlabelled door field each into its own column`() {
        val event = inline(vorverkauf = "Vorverkauf: 20 €", eintritt = "Tickets: 15 €")

        event.pricePresale shouldBe BigDecimal("20")
        event.priceBoxOffice shouldBe BigDecimal("15")
        event.priceNote.shouldBeNull()
    }

    @Test
    fun `keeps the labelled amount of a field that also has an unlabelled one`() {
        val event = inline(eintritt = "Tickets: 15 € / VVK 12 €")

        event.pricePresale shouldBe BigDecimal("12")
        event.priceBoxOffice.shouldBeNull()
    }

    @Test
    fun `leaves out an unlabelled concession amount`() {
        inline(eintritt = "Tickets: 15 € / ermäßigt 10 €").priceBoxOffice shouldBe BigDecimal("15")
    }

    @Test
    fun `keeps an unlabelled free night as the note`() {
        val event = inline(eintritt = "Eintritt frei")

        event.priceBoxOffice.shouldBeNull()
        event.pricePresale.shouldBeNull()
        event.priceNote shouldBe "Eintritt frei"
    }

    @Test
    fun `returns null for a page without the event fields`() {
        scraper.scrape(Jsoup.parse("<main><h1 class=\"entry-title\">X</h1></main>"), url("x")).shouldBeNull()
    }

    private fun inline(
        vorverkauf: String? = null,
        eintritt: String? = null
    ): ScrapedEvent {
        val fields =
            listOfNotNull(
                vorverkauf?.let { "vorverkauf_preis" to it },
                eintritt?.let { "eintrittspreis" to it }
            ).joinToString("") { (field, value) -> """<div class="vsel-acf-$field"><span class="acf-field-value">$value</span></div>""" }
        val html = """<main><h1 class="entry-title">Inline</h1><div class="vsel-content">$fields</div></main>"""
        return scraper.scrape(Jsoup.parse(html), url("inline"))!!
    }

    private fun url(name: String) = "https://galilaea-kirche.de/event/$name/"
}
