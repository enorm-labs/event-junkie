package de.norm.events.scraper.kulturhausbabelsberg

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [KulturhausBabelsbergListingPageScraper], against the saved first page of twelve cards. */
class KulturhausBabelsbergListingPageScraperTest {
    private val events =
        KulturhausBabelsbergListingPageScraper().scrape(fixtureDocument("kulturhausbabelsberg/kulturhausbabelsberg-veranstaltungen.html", LISTING), LISTING)

    @Test
    fun `a card gives the date, the clock range, the room, the price and the slug`() {
        val jazz = events.single { it.sourceId == "kulturhaus_babelsberg:jazzreihe-babelsberg-feat-laura-grandy" }

        jazz.title shouldBe "Jazzreihe Babelsberg feat. Laura Grandy"
        jazz.subtitle shouldBe "Konzert"
        jazz.eventDate shouldBe LocalDate.of(2026, 12, 17)
        jazz.startTime shouldBe LocalTime.of(20, 0)
        jazz.endDate shouldBe LocalDate.of(2026, 12, 17)
        jazz.endTime shouldBe LocalTime.of(23, 0)
        jazz.room shouldBe "Saal"
        jazz.pricePresale shouldBe BigDecimal("10.00")
        jazz.sourceUrl shouldBe "https://kulturhausbabelsberg.de/de/veranstaltung/jazzreihe-babelsberg-feat-laura-grandy/"
        jazz.artists shouldBe listOf(ScrapedArtist("Laura Grandy", ArtistRole.HEADLINER))
    }

    @Test
    fun `the classical soiree is dropped`() {
        events shouldHaveSize 11
        events.none { "Soireen" in it.title } shouldBe true
    }

    @Test
    fun `a free card is free and a card without an end has only a start`() {
        val turm = events.single { it.title == "Traditionelles Turmblasen im Advent" }
        turm.free shouldBe true
        turm.pricePresale shouldBe null

        val blues = events.single { it.sourceId == "kulturhaus_babelsberg:harro-hübner-konzert" }
        blues.endTime shouldBe null
        blues.artists shouldBe listOf(ScrapedArtist("Harro Hübner", ArtistRole.HEADLINER))
    }

    @Test
    fun `the reading salon bills its author from the subtitle, and a puppet show is for children`() {
        events.single { it.sourceId == "kulturhaus_babelsberg:babelsberger-lesesalon-andrea-maluga" }.artists shouldBe
            listOf(ScrapedArtist("Andrea Maluga", ArtistRole.HEADLINER))
        events.single { it.sourceId == "kulturhaus_babelsberg:puppentheater-die-drei-schweinchen" }.features.map { it.feature } shouldBe
            listOf(EventFeature.FOR_CHILDREN)
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "jazzreihe-babelsberg-feat-laura-grandy|CONCERT",
            "traditionelles-turmblasen-im-advent|CONCERT",
            "impro-potsdam-weihnachten|COMEDY",
            "babelsberger-lesesalon-andrea-maluga|READING",
            "babelsberger-köpfe-öpnv|READING",
            "puppentheater-die-drei-schweinchen|SHOW",
            "quermann-nachmittag-tochter-petra-erinnert|SHOW",
            "vernissage-ausstellung-ultraschallkunst-tatjana-ranglack|EXHIBITION"
        ]
    )
    fun `the subtitle, then the house's words, type the night`(
        slug: String,
        type: String
    ) {
        events.single { it.sourceId == "kulturhaus_babelsberg:$slug" }.eventType shouldBe type
    }

    private companion object {
        const val LISTING = "https://kulturhausbabelsberg.de/de/veranstaltungen/"
    }
}
