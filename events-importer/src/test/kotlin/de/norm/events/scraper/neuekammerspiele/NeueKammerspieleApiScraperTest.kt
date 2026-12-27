package de.norm.events.scraper.neuekammerspiele

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.collections.shouldNotContainAnyOf
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.time.LocalDate
import java.time.LocalTime

class NeueKammerspieleApiScraperTest {
    private val scraper = NeueKammerspieleApiScraper()

    private val firstPage by lazy { scraper.scrapePage(fixtureText("neuekammerspiele/neuekammerspiele-events.json")) }
    private val secondPage by lazy { scraper.scrapePage(fixtureText("neuekammerspiele/neuekammerspiele-events-2.json")) }
    private val events by lazy { firstPage.events + secondPage.events }

    private fun event(key: String) = events.single { it.sourceId == "neue_kammerspiele:$key" }

    /** The fixture's first theatre night alone, with [categories] in place of its own and [title] in place of its title. */
    private fun theatreNightAs(
        title: String,
        vararg categories: String
    ) = JsonMapper().let { mapper ->
        val root = mapper.readTree(fixtureText("neuekammerspiele/neuekammerspiele-events-2.json")) as ObjectNode
        val rows = root.withArray("events")
        val night = rows.first { it.path("slug").asString() == "die-lieben-eltern-3714637992" } as ObjectNode
        night.put("title", title)
        night.withArray("categories").apply {
            removeAll()
            categories.forEach { addObject().put("name", it) }
        }
        rows.removeAll()
        rows.add(night)
        scraper.scrapePage(mapper.writeValueAsString(root)).events
    }

    @Test
    fun `keeps the stage and the foyer nights of two pages and drops the films`() {
        firstPage.events shouldHaveSize 4
        firstPage.nextPageUrl.shouldNotBeNull()
        secondPage.events shouldHaveSize 25
        secondPage.nextPageUrl.shouldBeNull()
        events.map { it.title } shouldNotContainAnyOf listOf("LA BOLA NEGRA", "Sneak Preview", "DREI HASELNÜSSE FÜR ASCHENBRÖDEL")
    }

    @Test
    fun `maps a theatre night with its kinoheld ticket link`() {
        val night = event("die-lieben-eltern-3714637992")

        night.title shouldBe "DIE LIEBEN ELTERN"
        night.eventType shouldBe "SHOW"
        night.eventDate shouldBe LocalDate.of(2027, 3, 4)
        night.startTime shouldBe LocalTime.of(20, 0)
        night.endTime shouldBe LocalTime.of(21, 40)
        night.endDate shouldBe LocalDate.of(2027, 3, 4)
        night.sourceUrl shouldBe "https://neuekammerspiele.de/veranstaltung/die-lieben-eltern-3714637992/"
        night.ticketUrl shouldBe "https://www.kinoheld.de/kino/kleinmachnow/neue-kammerspiele-kleinmachnow/vorstellung/3714637992"
        night.imageUrl.shouldNotBeNull()
        night.free shouldBe false
        night.artists.shouldBeEmpty()
        night.description!!.startsWith("Pierre, Julie und Louise sind Geschwister") shouldBe true
    }

    @Test
    fun `keys each date of a recurring night on its own date`() {
        val karaoke = event("karaoke-3-2-2026-12-18")

        karaoke.eventType shouldBe "PARTY"
        karaoke.free shouldBe true
        karaoke.ticketUrl.shouldBeNull()
        karaoke.artists.shouldBeEmpty()
        events.map { it.sourceId } shouldContainAll listOf("neue_kammerspiele:karaoke-3-2-2027-01-08")
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
    }

    @Test
    fun `bills the act a foyer concert names and none for the bare series`() {
        val junia = event("foyerkonzert-3-3-6")

        junia.eventType shouldBe "CONCERT"
        junia.free shouldBe true
        junia.artists.map { it.name } shouldBe listOf("JUNIA")
        event("foyerkonzert-3-3").artists.shouldBeEmpty()
        event("foyerkonzert-3-3").eventType shouldBe "CONCERT"
    }

    @Test
    fun `drops the bare foyer concert on a night whose act is posted`() {
        val night = scraper.dropAnnouncedPlaceholders(events).filter { it.eventDate == LocalDate.of(2027, 1, 26) && it.startTime == LocalTime.of(20, 0) }

        night.map { it.title } shouldBe listOf("Foyerkonzert – JUNIA")
        scraper.dropAnnouncedPlaceholders(events) shouldHaveSize events.size - 1
    }

    @Test
    fun `keeps the bare foyer concert alone on its night`() {
        val placeholder = event("foyerkonzert-3-3")

        scraper.dropAnnouncedPlaceholders(listOf(placeholder)) shouldBe listOf(placeholder)
        scraper.dropAnnouncedPlaceholders(listOf(placeholder, event("foyerkonzert-3-3-6").copy(startTime = LocalTime.of(21, 0)))) shouldHaveSize 2
    }

    @Test
    fun `keeps the jam session as a concert with no act`() {
        val jam = events.single { it.title == "Jam Session" }

        jam.eventType shouldBe "CONCERT"
        jam.artists.shouldBeEmpty()
    }

    @Test
    fun `types the readings and the talks as readings`() {
        events.single { it.title.startsWith("SCHÖNE BESCHERUNG") }.eventType shouldBe "READING"
        events.filter { it.title.startsWith("Hättest Du") }.map { it.eventType }.distinct() shouldBe listOf("READING")
    }

    @Test
    fun `bills the comedian of a comedy night`() {
        val fil = events.single { it.title.startsWith("FIL") }

        fil.eventType shouldBe "COMEDY"
        fil.artists.map { it.name.lowercase() } shouldBe listOf("fil")
    }

    @Test
    fun `keeps the game night as a quiz and drops the broadcast of the Philharmoniker`() {
        val gameNights = events.filter { "Brettspiele" in it.title }
        gameNights.shouldNotBeEmpty()
        gameNights.map { it.eventType }.toSet() shouldBe setOf(EventType.QUIZ.name)
        events.filter { "PHILHARMONIKER" in it.title }.shouldBeEmpty()
    }

    @Test
    fun `drops a film by any genre and keeps a stage category beside a premiere`() {
        theatreNightAs("Ein Film", "Western").shouldBeEmpty()
        theatreNightAs("Ein Film", "Eintritt frei", "Kinderfilm").shouldBeEmpty()
        theatreNightAs("Gesprächskreis", "Eintritt frei").shouldBeEmpty()
        theatreNightAs("Premiere", "Premiere", "Theater").single().eventType shouldBe "SHOW"
        theatreNightAs("Ein Abend", "Konzert").single().eventType shouldBe "CONCERT"
    }

    @Test
    fun `drops a concert film filed as a concert by its cinema language mark`() {
        theatreNightAs("GEORGE MICHAEL – THE FAITH TOUR (OmU)", "Konzert").shouldBeEmpty()
        theatreNightAs("EIN KONZERTFILM (OV)", "Konzert").shouldBeEmpty()
        theatreNightAs("Foyerkonzert – OMU", "Konzert").single().eventType shouldBe "CONCERT"
    }
}
