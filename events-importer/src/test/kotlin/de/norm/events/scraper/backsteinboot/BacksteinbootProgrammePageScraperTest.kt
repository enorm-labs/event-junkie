package de.norm.events.scraper.backsteinboot

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class BacksteinbootProgrammePageScraperTest {
    private val programmeUrl = "https://backsteinboot.org/program-(landing-page)-1"

    private fun scrape(
        fixture: String,
        today: String
    ) = BacksteinbootProgrammePageScraper(Clock.fixed(LocalDate.parse(today).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC))
        .scrape(fixtureDocument("backsteinboot/$fixture", programmeUrl), programmeUrl)

    @Test
    fun `the programme page keeps the concert and the club night, and drops the market, the workshops and the weekly card`() {
        val events = scrape("backsteinboot-programme.html", "2026-12-10")

        events.map { it.title } shouldContainExactly listOf("Gong Bath on the Island", "Climate 27")
    }

    @Test
    fun `a club night that runs into the next day keeps its range, its DJs, its collaborator and its ticket link`() {
        val climate = scrape("backsteinboot-programme.html", "2026-12-10").single { it.title == "Climate 27" }

        climate.eventType shouldBe EventType.PARTY.name
        climate.eventDate shouldBe LocalDate.of(2027, 1, 1)
        climate.startTime shouldBe LocalTime.of(17, 0)
        climate.endDate shouldBe LocalDate.of(2027, 1, 2)
        climate.endTime shouldBe LocalTime.of(20, 0)
        climate.sourceId shouldBe "backsteinboot:2027-01-01-climate-27"
        climate.sourceUrl shouldBe programmeUrl
        climate.ticketUrl shouldBe "https://ra.co/events/2563961"
        climate.priceNote.shouldBeNull()
        climate.promoters shouldContainExactly listOf("Climate of Fear")
        climate.artists shouldHaveSize 11
        climate.artists.first().name shouldBe "Audrey Danza"
        climate.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.DJ)
        climate.artists.last().name shouldBe "XDB"
    }

    @Test
    fun `a concert bills its artist as headliner and reads a donation as not free`() {
        val gong = scrape("backsteinboot-programme.html", "2026-12-10").single { it.title == "Gong Bath on the Island" }

        gong.eventType shouldBe EventType.CONCERT.name
        gong.eventDate shouldBe LocalDate.of(2026, 12, 16)
        gong.startTime shouldBe LocalTime.of(19, 0)
        gong.endDate shouldBe LocalDate.of(2026, 12, 16)
        gong.endTime shouldBe LocalTime.of(20, 0)
        gong.artists.map { it.name to it.role } shouldContainExactly listOf("Kimi Recor" to ArtistRole.HEADLINER)
        gong.priceNote shouldBe "donation based"
        gong.free shouldBe false
        gong.promoters shouldBe emptyList()
    }

    @Test
    fun `the archive maps each format, keeps an exhibition as a run and moves a mistyped year forward`() {
        val events = scrape("backsteinboot-2026.html", "2026-01-01")
        val byTitle = events.associateBy { it.title }

        events.map { it.eventType } shouldNotContain null
        events.map { it.title } shouldNotContain "Experimental Drawing Class"
        byTitle.getValue("FUGUE").run {
            eventType shouldBe EventType.EXHIBITION.name
            eventDate shouldBe LocalDate.of(2026, 2, 9)
            endDate shouldBe LocalDate.of(2026, 2, 15)
            endTime.shouldBeNull()
            artists shouldBe emptyList()
        }
        byTitle.getValue("last Tuesday monthly noodle: untangling artistic thinking").eventType shouldBe EventType.READING.name
        events.single { it.title == "Climate of Fear" && it.eventDate.monthValue == 8 }.run {
            eventDate shouldBe LocalDate.of(2026, 8, 15)
            endDate shouldBe LocalDate.of(2026, 8, 16)
            artists.single { it.name == "Lolo" }.b2bWithPrevious shouldBe true
        }
        byTitle.getValue("HyperrTerra").eventType shouldBe EventType.PARTY.name
        byTitle.getValue("Appendix.files (Sunday Sessions)").run {
            artists.map { it.name } shouldContainExactly listOf("Maude Vôs", "sleepdial", "DJ Strawberry", "clima", "Slowfoam", "Lint.")
            promoters shouldContainExactly listOf("Appendix.files")
        }
        byTitle.getValue("V E S S E L").artists.map { it.name } shouldContainExactly
            listOf(
                "Dominique Savitri Bonarjee",
                "The Sarod Mystics",
                "Kobakant",
                "Ulrike Buck",
                "crys cole",
                "Werner Durand",
                "Uli Hohmann"
            )
    }
}
