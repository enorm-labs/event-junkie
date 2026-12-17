package de.norm.events.scraper.stadthallefalkensee

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [StadthalleFalkenseeOverviewPageScraper], against the saved listing of 24 cards. */
class StadthalleFalkenseeOverviewPageScraperTest {
    private val scraper = StadthalleFalkenseeOverviewPageScraper()
    private val events =
        scraper.scrape(fixtureDocument("stadthallefalkensee/stadthallefalkensee-veranstaltungen.html", LISTING), LISTING)

    @Test
    fun `a card gives the date, the doors and start, the price, the shop, the image and the id`() {
        val kunze = events.single { it.title == "Heinz Rudolf Kunze" }

        kunze.eventDate shouldBe LocalDate.of(2026, 12, 19)
        kunze.doorsTime shouldBe LocalTime.of(19, 0)
        kunze.startTime shouldBe LocalTime.of(20, 0)
        kunze.pricePresale shouldBe BigDecimal("65.75")
        kunze.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.eventim.de/event/heinz-rudolf-kun"
        kunze.imageUrl.shouldNotBeNull() shouldStartWith "https://stadthalle-falkensee.de/fileadmin/"
        kunze.sourceId shouldBe "stadthalle_falkensee:372"
        kunze.sourceUrl shouldBe "$LISTING#event-372"
    }

    @Test
    fun `the network breakfast and the tax session are dropped`() {
        events shouldHaveSize 22
        events.none { it.title == "Netzwerkfrühstück" || it.title == "Einfach Elster" } shouldBe true
    }

    @Test
    fun `the text loses its quotes and the organiser's trailing tag`() {
        val tarzan = events.single { it.title == "Tarzan" }.description.shouldNotBeNull()

        tarzan shouldStartWith "Aufeinandertreffen zweier Welten"
        tarzan shouldEndWith "ab vier Jahren."
    }

    @Test
    fun `a doors time equal to the start is no doors time`() {
        events.single { it.title == "Ü30-Party" }.doorsTime.shouldBeNull()
    }

    @Test
    fun `the act is billed only where the organiser links the act's own site`() {
        events.single { it.title == "Heinz Rudolf Kunze" }.artists shouldBe listOf(ScrapedArtist("Heinz Rudolf Kunze", ArtistRole.HEADLINER))
        events.single { it.title == "Paul Potts" }.artists shouldBe listOf(ScrapedArtist("Paul Potts", ArtistRole.HEADLINER))
        events.single { it.title == "Bridgerton" }.artists shouldBe emptyList()
        events.single { it.title == "Loriot" }.artists shouldBe emptyList()
    }

    @Test
    fun `a tribute bills the act its text names where the organiser links that act's site (events 19035, 19036)`() {
        events.single { it.title == "Udo Jürgens" }.artists shouldBe listOf(ScrapedArtist("Alex Parker", ArtistRole.HEADLINER))
        events.single { it.title == "Frank Sinatra" }.artists shouldBe listOf(ScrapedArtist("Roger Pabst", ArtistRole.HEADLINER))
        events.single { it.title == "Elvis - Die Story" }.artists.map { it.name } shouldBe listOf("Oliver Steinhoff")
    }

    @Test
    fun `a card with no text takes the act from its ticket link where the organiser links that act's site (event 19031)`() {
        events.single { it.title == "Overbeck Reloaded" }.artists shouldBe listOf(ScrapedArtist("Roland Jankowsky", ArtistRole.HEADLINER))
    }

    @Test
    fun `a card moved here from an earlier date stays scheduled, a card moved away is postponed`() {
        events.single { it.title == "Ü30-Party" }.status shouldBe "SCHEDULED"

        val moved =
            scraper.scrape(
                Jsoup.parse(
                    """<div class="event-outer" date="2027-01-10" id="event-9"><div class="event-title">Show</div>""" +
                        """<div class="event-info"><p>Verschoben auf den 12.06.2027</p></div></div>""",
                    LISTING
                ),
                LISTING
            )
        moved.single().status shouldBe "POSTPONED"
    }

    @ParameterizedTest(name = "{0} is {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Heinz Rudolf Kunze|CONCERT",
            "Tarzan|SHOW",
            "Die Schlümpfe|SHOW",
            "Die Große Heinz-Erhardt-Show|SHOW",
            "Loriot|SHOW",
            "Cornamusa|SHOW",
            "Professor und Professora Bummbastic|SHOW",
            "Wahre Verbrechen und absurde Fälle|READING",
            "Ü30-Party|PARTY",
            "Silvester 2026|PARTY",
            "Frohes Fest w. KaaCee Komacasper & Taktstörer|PARTY",
            "Country-Linedance|PARTY",
            "Markus Krebs|COMEDY",
            "Udo Jürgens|CONCERT",
            "Bridgerton|CONCERT"
        ]
    )
    fun `the title, then the text, types the night`(
        title: String,
        type: String
    ) {
        events.single { it.title == title }.eventType shouldBe type
    }

    @Test
    fun `a family musical or a show for children is for children, a concert is not`() {
        listOf("Tarzan", "Die Schlümpfe", "Die Schneekönigin", "Professor und Professora Bummbastic").forEach { title ->
            events.single { it.title == title }.features.map { it.feature } shouldBe listOf(EventFeature.FOR_CHILDREN)
        }
        events.single { it.title == "Heinz Rudolf Kunze" }.features shouldBe emptyList()
        events.single { it.title == "Silvester 2026" }.features shouldBe emptyList()
    }

    @Test
    fun `free entry is free`() {
        val free =
            scraper.scrape(
                Jsoup.parse(
                    """<div class="event-outer" date="2027-01-10" id="event-9"><div class="event-title">Konzert</div>""" +
                        """<div class="event-price"><div>VVK: Eintritt Frei</div></div></div>""",
                    LISTING
                ),
                LISTING
            )
        free.single().free shouldBe true
    }

    private companion object {
        const val LISTING = "https://stadthalle-falkensee.de/veranstaltungen/"
    }
}
