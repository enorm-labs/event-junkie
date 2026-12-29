package de.norm.events.scraper.parkdeck

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class ParkdeckApiScraperTest {
    private val events = ParkdeckApiScraper().scrape(fixtureText("parkdeck/parkdeck-events.json"))

    private fun event(
        date: String,
        title: String
    ): ScrapedEvent = events.single { it.eventDate == LocalDate.parse(date) && it.title == title }

    @Test
    fun `every row of the feed is a party`() {
        events shouldHaveSize 16
        events.map { it.eventType }.distinct() shouldContainExactly listOf(EventType.PARTY.name)
        events.map { it.sourceUrl }.distinct() shouldContainExactly listOf(EVENTS_PAGE_URL)
    }

    @Test
    fun `a night carries its time, ticket shop, DJ and text`() {
        val night = event("2026-12-19", "IMMER WIEDER SCHLAGER")

        night.subtitle shouldBe "mit DJ Onkel Jensen"
        night.startTime shouldBe LocalTime.of(21, 0)
        night.sourceId shouldBe "parkdeck:2026-12-19-immer-wieder-schlager"
        night.ticketUrl shouldBe "https://www.eventim-light.com/de/a/64b13cbb18723c0dbb36b843/e/6ae05e72e83e64e66f3a55fe"
        night.artists shouldContainExactly listOf(ScrapedArtist(name = "Onkel Jensen", role = ArtistRole.DJ))
        night.description!! shouldContain "Happy Hour auf alle Drinks bis 22 Uhr"
        night.description shouldNotContain "<br>"
        night.features.shouldBeEmpty()
    }

    @Test
    fun `a title that names Schlager is a Schlager night`() {
        event("2026-12-19", "IMMER WIEDER SCHLAGER").genre shouldBe "Schlager"
        titleGenre("APRÈS SKI & SCHLAGER PARTY") shouldBe "Schlager"
        titleGenre("APRÈS SKI PARTY").shouldBeNull()
        titleGenre("Ü60 ROCKT").shouldBeNull()
    }

    @Test
    fun `the same series on another date is its own night`() {
        event("2027-01-30", "IMMER WIEDER SCHLAGER").sourceId shouldBe "parkdeck:2027-01-30-immer-wieder-schlager"
    }

    @Test
    fun `a night without a ticket shop links none and stays not free when entry is free only early`() {
        val night = event("2026-12-18", "HAPPY FRIDAY NIGHT – The Best of the 80s, 90s, 2000s & All-Time Party Hits")

        night.ticketUrl.shouldBeNull()
        night.free shouldBe false
        night.artists shouldContainExactly listOf(ScrapedArtist(name = "Dog Rock", role = ArtistRole.DJ))
    }

    @Test
    fun `the DJ after a longer subtitle is read from its tail`() {
        event("2026-12-25", "PARKDECK X-MAS PARTY").artists.map { it.name } shouldContainExactly listOf("Onkel Jensen")
        event("2027-01-16", "FRÜHTANZ - FEIERN BEVOR DIE NACHT BEGINNT!").artists.map { it.name } shouldContainExactly listOf("DeeNoeRee")
    }

    @Test
    fun `a subtitle without a DJ bills no one`() {
        event("2026-12-31", "SILVESTERPARTY IM PARKDECK").artists.shouldBeEmpty()
        event("2027-05-21", "DARK PLANET").artists.shouldBeEmpty()
    }

    @Test
    fun `the Kinderdisco is marked for children`() {
        val disco = event("2026-12-13", "PARTYKIDS")

        disco.startTime shouldBe LocalTime.of(15, 0)
        disco.features.map { it.feature } shouldContainExactly listOf(EventFeature.FOR_CHILDREN)
    }

    @Test
    fun `two DJs in one tail are both billed`() {
        partyDjs("mit DJ Rossi BM & DJ Nik Page").map { it.name } shouldContainExactly listOf("Rossi BM", "Nik Page")
    }

    @Test
    fun `a sold-out banner around the title sets the flag and moves the box-office notice to the price note`() {
        val json =
            """{"data":[{"date":"31.12.2026","time":"19:00","title":"- AUSVERKAUFT - SILVESTERPARTY IM PARKDECK - TICKETS AN DER ABENDKASSE VORAUSSICHTLICH AB CA. 01:00 UHR ERHÄLTLICH, WENN GÄSTE DIE VERANSTALTUNG VERLASSEN!"}]}"""

        val night = ParkdeckApiScraper().scrape(json).single()

        night.title shouldBe "SILVESTERPARTY IM PARKDECK"
        night.soldOut shouldBe true
        night.priceNote shouldBe "TICKETS AN DER ABENDKASSE VORAUSSICHTLICH AB CA. 01:00 UHR ERHÄLTLICH, WENN GÄSTE DIE VERANSTALTUNG VERLASSEN!"
        night.sourceId shouldBe "parkdeck:2026-12-31-silvesterparty-im-parkdeck"
    }

    @Test
    fun `a title without a banner keeps its dashes and stays available`() {
        parkdeckTitle("FRÜHPARTY - FEIERN BEVOR DIE NACHT BEGINNT!") shouldBe ParkdeckTitle("FRÜHPARTY - FEIERN BEVOR DIE NACHT BEGINNT!", false, null)
        parkdeckTitle("Ü30 - DATE NIGHT POTSDAM") shouldBe ParkdeckTitle("Ü30 - DATE NIGHT POTSDAM", false, null)
    }

    @Test
    fun `a row without a date is skipped and the others are kept`() {
        val json = """{"data":[{"date":"","title":"A"},{"date":"02.01.2027","time":"","title":"B"}]}"""

        val parsed = ParkdeckApiScraper().scrape(json)

        parsed.map { it.title } shouldContainExactly listOf("B")
        parsed.single().startTime.shouldBeNull()
    }

    @Test
    fun `a payload without events is empty`() {
        ParkdeckApiScraper().scrape("""{"timestamp":1}""").shouldBeEmpty()
        ParkdeckApiScraper().scrape("not json").shouldBeEmpty()
    }
}
