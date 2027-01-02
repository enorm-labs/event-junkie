package de.norm.events.scraper.showfenster

import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class ShowfensterEventPageScraperTest {
    private val scraper = ShowfensterEventPageScraper()

    private val listed =
        ScrapedEvent(
            title = "A Life In Colour - Konzert",
            eventType = "CONCERT",
            eventDate = LocalDate.of(2026, 11, 18),
            sourceUrl = "https://www.showfenster-show.de/event-details/a-life-in-colour-konzert",
            sourceId = "showfenster:119cd77f-e565-4df8-9a7f-385c37255174",
            artists = listOf(ScrapedArtist(name = "A Life In Colour", titleDerived = true))
        )

    @Test
    fun `bills the players under Es spielen in place of the work's title`() {
        // Event 12296: the title names a work, the life of a painter set to music, and the page lists who plays it.
        val document = fixtureDocument("showfenster/showfenster-event-a-life-in-colour.html", listed.sourceUrl)

        val event = scraper.enrich(listed, document)

        event?.artists?.map { it.name } shouldBe listOf("Jonathan Bratoëff", "Richard Maegraith", "Marcel Krömker")
        event?.artists?.none { it.titleDerived } shouldBe true
    }

    @Test
    fun `keeps the title's act when the page names no players`() {
        scraper.enrich(listed, pageOf("Jazz aus Berlin.")) shouldBe listed.copy(description = "Jazz aus Berlin.")
    }

    @Test
    fun `reads a presale and a box-office price, and the page's text`() {
        // Event 22613: the calendar gives 32 characters.
        val night = enrichFixture("winter-bellydance-night", night("SHOW", "Bauchtanz in all seinen Facetten"))

        assertSoftly {
            night.pricePresale shouldBe BigDecimal("15")
            night.priceBoxOffice shouldBe BigDecimal("20")
            night.priceNote.shouldBeNull()
            night.description.orEmpty().length shouldBeGreaterThan 500
            night.description shouldEndWith "\n\nEintritt 15 € im Vorverkauf und 20 € an der Abendkasse"
        }
    }

    @Test
    fun `reads a full price with its concession as the note`() {
        // Event 22619.
        val night = enrichFixture("die-brauseboys", night("COMEDY", "ab heute jeden 1. Donnerstag im Monat im Showfenster Theater"))

        assertSoftly {
            night.pricePresale.shouldBeNull()
            night.priceBoxOffice shouldBe BigDecimal("16")
            night.priceNote shouldBe "Eintritt 16 €, ermäßigt 12 €"
        }
    }

    @Test
    fun `reads the lowest amount of an entry the visitor chooses, with the line as the note`() {
        // Event 22614.
        val night = enrichFixture("westbesuch", night("COMEDY", "Gerd Normann und Lina Lärche flunkern sich als West-Ost Paar"))

        assertSoftly {
            night.pricePresale.shouldBeNull()
            night.priceBoxOffice shouldBe BigDecimal("10")
            night.priceNote shouldBe "Die Höhe des Eintritts ist frei bestimmbar zwischen 20/15 und 10 €"
            night.free shouldBe false
        }
    }

    @Test
    fun `keeps the calendar's price and its longer text when the page names no price`() {
        // Event 22639: only the calendar prints the price.
        val calendar =
            night("SHOW", "Ein Theaterstück rund um das erste Date\nEintritt 18 €, ermäßigt 15 €")
                .copy(priceBoxOffice = BigDecimal("18"), priceNote = "Eintritt 18 €, ermäßigt 15 €")

        scraper.enrich(calendar, pageOf("Improtheater")) shouldBe calendar
    }

    @Test
    fun `names no price on a night the calendar calls free`() {
        val calendar = night("CONCERT", "Eintritt frei").copy(free = true)

        scraper.enrich(calendar, pageOf("Open Stage für alle Genres.", "Getränke ab 3 €"))?.priceBoxOffice.shouldBeNull()
    }

    @Test
    fun `changes no act of a comedy night, whatever its page lists`() {
        val comedy = listed.copy(eventType = "COMEDY")

        scraper.enrich(comedy, pageOf("Es spielen:", "Anna Beispiel: Gesang"))?.artists shouldBe comedy.artists
    }

    @Test
    fun `a page without the Wix payload yields nothing, so the stored lineup stays`() {
        scraper.enrich(listed, Jsoup.parse("<html><body></body></html>")).shouldBeNull()
    }

    @Test
    fun `reads players up to the first line of another shape`() {
        val players =
            playersOf(
                listOf(
                    "Die Musik zeigt den Weg: durch ihr Leben.",
                    "",
                    "Es spielen:",
                    "Anna Beispiel: Gesang",
                    "Jean-Luc de la Test : Kontrabass",
                    "Karten an der Abendkasse.",
                    "Noch Jemand: Klavier"
                )
            )

        players shouldBe listOf("Anna Beispiel", "Jean-Luc de la Test")
    }

    @Test
    fun `reads no players without the heading`() {
        playersOf(listOf("Anna Beispiel: Gesang")).shouldBeEmpty()
    }

    private fun night(
        eventType: String,
        description: String
    ) = listed.copy(eventType = eventType, description = description)

    private fun enrichFixture(
        name: String,
        event: ScrapedEvent
    ): ScrapedEvent = scraper.enrich(event, fixtureDocument("showfenster/showfenster-event-$name.html", event.sourceUrl)).shouldNotBeNull()

    private fun pageOf(vararg lines: String): Document =
        Jsoup.parse(page(lines.joinToString(",") { """{"type":"PARAGRAPH","nodes":[{"type":"TEXT","textData":{"text":"$it"}}]}""" }))

    private fun page(paragraphs: String): String =
        """<html><head><script type="application/json" id="wix-warmup-data">""" +
            """{"appsWarmupData":{"140603ad-af8d-84a5-2c80-a0f60cb47351":{"EventsPageInitialState":{"event":{"event":""" +
            """{"id":"e1","title":"Max Stramm Quintett - Konzert","longDescription":{"nodes":[$paragraphs]}}}}}}}""" +
            """</script></head><body></body></html>"""
}
