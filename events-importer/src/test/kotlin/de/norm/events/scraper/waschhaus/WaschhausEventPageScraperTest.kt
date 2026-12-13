package de.norm.events.scraper.waschhaus

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Unit tests for [WaschhausEventPageScraper], against saved event pages. */
class WaschhausEventPageScraperTest {
    private val scraper = WaschhausEventPageScraper()

    private fun row(
        title: String,
        type: EventType
    ) = ScrapedEvent(
        title = title,
        eventType = type.name,
        eventDate = LocalDate.of(2027, 1, 13),
        sourceUrl = "https://www.waschhaus.de/veranstaltungen/x",
        sourceId = "waschhaus:1"
    )

    private fun page(name: String) = fixtureDocument("waschhaus/waschhaus-$name.html", "https://www.waschhaus.de/veranstaltungen/$name")

    @Test
    fun `the text and the presale price are read`() {
        val event = scraper.enrich(row("The Notwist", EventType.CONCERT), page("the-notwist")).shouldNotBeNull()

        event.description.shouldNotBeNull() shouldStartWith "Mit »News from Planet Zombie« kehren The Notwist"
        event.pricePresale shouldBe BigDecimal("36.00")
        event.priceBoxOffice.shouldBeNull()
        event.priceNote.shouldBeNull()
        event.free shouldBe false
    }

    @Test
    fun `a price from the cheapest tier is kept as the note`() {
        val event = scraper.enrich(row("POTSDAM BOUNCE", EventType.PARTY), page("potsdam-bounce-19-12-2026")).shouldNotBeNull()

        event.priceNote shouldBe "Ab 9,90 € (zzgl. Geb.)"
        event.pricePresale.shouldBeNull()
    }

    @Test
    fun `a sold-out night prints no price`() {
        val event = scraper.enrich(row("Eisheilige Nacht 2026", EventType.CONCERT), page("eisheilige-nacht-2026-30-12-2026")).shouldNotBeNull()

        event.pricePresale.shouldBeNull()
        event.description.shouldNotBeNull() shouldStartWith "Seit 2009 beschließen SUBWAY TO SALLY"
    }

    @Test
    fun `a comedian the title alone could not bill is billed with the text's help`() {
        val event = scraper.enrich(row("Michael Mittermeier", EventType.COMEDY), page("michael-mittermeier")).shouldNotBeNull()

        event.artists.map { it.name } shouldBe listOf("Michael Mittermeier")
    }

    @Test
    fun `a page without an Odoo event gives nothing`() {
        scraper.enrich(row("X", EventType.CONCERT), Jsoup.parse("<main></main>")).shouldBeNull()
    }
}
