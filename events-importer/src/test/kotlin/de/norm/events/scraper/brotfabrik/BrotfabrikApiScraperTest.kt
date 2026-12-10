package de.norm.events.scraper.brotfabrik

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.isForChildren
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class BrotfabrikApiScraperTest {
    private val scraper = BrotfabrikApiScraper()

    private val fixture = fixtureText("brotfabrik/brotfabrik-events.json")

    private val page by lazy { scraper.scrapePage(fixture) }

    private fun event(path: String) = page.events.single { it.sourceId == "brotfabrik:$path" }

    /** The fixture's `glanz` event alone, priced at [cost] with [amounts] as its `cost_details`. */
    private fun pricedAs(
        cost: String,
        vararg amounts: String
    ): ScrapedEvent =
        JsonMapper().let { mapper ->
            val root = mapper.readTree(fixture) as ObjectNode
            val events = root.withArray("events")
            val night = events.first { it.path("slug").asString() == "glanz" } as ObjectNode
            night.put("cost", cost)
            night.withObject("cost_details").putArray("values").apply { amounts.forEach(::add) }
            events.removeAll()
            events.add(night)
            scraper.scrapePage(mapper.writeValueAsString(root)).events.single()
        }

    /** The fixture's `glanz` night alone, with [category] as its only category and [title] in place of its own. */
    private fun glanzAs(
        category: String,
        title: String = "Glanz"
    ) = JsonMapper().let { mapper ->
        val root = mapper.readTree(fixture) as ObjectNode
        val events = root.withArray("events")
        val night = events.first { it.path("slug").asString() == "glanz" } as ObjectNode
        night.put("title", title)
        night.withArray("categories").apply {
            removeAll()
            addObject().put("name", category)
        }
        events.removeAll()
        events.add(night)
        scraper.scrapePage(mapper.writeValueAsString(root)).events
    }

    @Test
    fun `reads the stage and the readings, and marks the children's shows`() {
        page.events shouldHaveSize 26
        page.nextPageUrl.shouldBeNull()
        page.events.filterNot { it.isForChildren } shouldHaveSize 18
        page.events
            .filter { it.isForChildren }
            .map { it.title }
            .shouldContainAll("Die Wimpernzwerge", "Weihnachten im Hexenwald", "Es wird Ernst! Puppe besetzt Brotfabrik//KINDERSHOWS!")
    }

    @Test
    fun `maps a theatre night`() {
        val glanz = event("glanz")

        glanz.title shouldBe "Glanz"
        glanz.eventType shouldBe "SHOW"
        glanz.eventDate shouldBe LocalDate.of(2026, 10, 22)
        glanz.startTime shouldBe LocalTime.of(20, 0)
        glanz.endDate.shouldBeNull()
        glanz.endTime.shouldBeNull()
        glanz.sourceUrl shouldBe "https://brotfabrik-berlin.de/veranstaltung/glanz/"
        glanz.imageUrl shouldBe "https://brotfabrik-berlin.de/wp-content/uploads/2026/09/Glanz–Copyright.Johanna_Maria_Dietz_011.jpg"
        glanz.ticketUrl shouldBe "https://www.eventbrite.de/e/glanz-tickets-2000411933944?aff=oddtdtcreator"
        glanz.pricePresale shouldBe BigDecimal("12")
        glanz.priceNote shouldBe "€12 – €18"
        glanz.free shouldBe false
        glanz.artists.shouldBeEmpty()
        // The date line is a paragraph of its own (#4778).
        glanz.description!!.startsWith("22.10.26 | 20 Uhr\n\nEin Vorsprechen") shouldBe true
    }

    @Test
    fun `keys each date of a run on its own path`() {
        page.events.map { it.sourceId } shouldContainAll
            listOf(
                "brotfabrik:frankenstein-ein-fest-zu-haloween/2026-10-29",
                "brotfabrik:frankenstein-ein-fest-zu-haloween/2026-10-30",
                "brotfabrik:frankenstein-ein-fest-zu-haloween/2026-10-31"
            )
        page.events.map { it.sourceId }.distinct() shouldHaveSize page.events.size
    }

    @Test
    fun `types a reading by its category`() {
        val reading = event("berliner-literaturwerkstatt-queer-vol-3")

        reading.eventType shouldBe "READING"
        reading.free shouldBe true
        reading.pricePresale.shouldBeNull()
        page.events.single { it.title.startsWith("»Jüdisches Weißensee«") }.eventType shouldBe "READING"
    }

    @Test
    fun `keeps a donation as the price note and a show for teenagers`() {
        val night = event("einer-von-euch-sein/2026-11-10")

        night.priceNote shouldBe "Spende"
        night.pricePresale.shouldBeNull()
    }

    @Test
    fun `drops every category but the stage and literature`() {
        glanzAs("Kino").shouldBeEmpty()
        glanzAs("Kurs").shouldBeEmpty()
        glanzAs("Galerie").shouldBeEmpty()
        glanzAs("Literatur").single().eventType shouldBe "READING"
    }

    @Test
    fun `types a stage night by a format its title names`() {
        glanzAs("Bühne", "Poetry Slam im Herbst").single().eventType shouldBe "READING"
    }

    // Events 17494 and 17495: the house files its concerts under `Bühne` too.
    @Test
    fun `types a stage night as a concert by the house's concert words`() {
        glanzAs("Bühne", "Groundcontrol to Major Tom // Neujahreskonzert der Band Komponistenviertel").single().eventType shouldBe "CONCERT"
        glanzAs("Bühne", "ANNA MARGOLINA TRIO präsentiert vom Jazz am Helmholzplatz").single().eventType shouldBe "CONCERT"
        glanzAs("Bühne", "Jazz am Helmholzplatz: Das Lustige Komponistinnen Quartett").single().eventType shouldBe "CONCERT"
    }

    @Test
    fun `stores the lowest tier as a from price and keeps the tiers as the note`() {
        pricedAs("€15", "15").run {
            pricePresale shouldBe BigDecimal("15")
            priceNote.shouldBeNull()
            free shouldBe false
        }
        pricedAs("€10 – €15", "10", "15").run {
            pricePresale shouldBe BigDecimal("10")
            priceNote shouldBe "€10 – €15"
            free shouldBe false
        }
        pricedAs("Free", "0").run {
            pricePresale.shouldBeNull()
            priceNote.shouldBeNull()
            free shouldBe true
        }
        pricedAs("€8 – €20", "12", "8", "20").run {
            pricePresale shouldBe BigDecimal("8")
            priceNote shouldBe "€8 – €20"
        }
        pricedAs("€0 – €10", "0", "10").run {
            pricePresale.shouldBeNull()
            priceNote shouldBe "€0 – €10"
            free shouldBe false
        }
    }
}
