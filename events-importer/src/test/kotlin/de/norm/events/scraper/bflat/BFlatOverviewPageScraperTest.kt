package de.norm.events.scraper.bflat

import de.norm.events.common.BERLIN
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class BFlatOverviewPageScraperTest {
    private val sourceUrl = "https://b-flat-berlin.de/events"
    private val clock = Clock.fixed(ZonedDateTime.of(2026, 12, 30, 12, 0, 0, 0, BERLIN).toInstant(), BERLIN)

    private val events by lazy { BFlatOverviewPageScraper(clock).scrape(fixtureDocument("bflat/bflat-overview.html", sourceUrl), sourceUrl) }

    private fun event(date: LocalDate) = events.single { it.eventDate == date }

    @Test
    fun `reads the upcoming concerts and drops the two nights already past`() {
        events shouldHaveSize 29
        events.minOf { it.eventDate } shouldBe LocalDate.of(2026, 12, 30)
        events.map { it.sourceId }.distinct() shouldHaveSize 29
    }

    @Test
    fun `maps a concert from the listing, leaving the blurb and the price to its page`() {
        val denim = event(LocalDate.of(2026, 12, 30))

        denim.title shouldBe "Emily Intsiful Band DENIM"
        denim.eventType shouldBe "CONCERT"
        denim.startTime shouldBe LocalTime.of(21, 0)
        denim.endDate shouldBe LocalDate.of(2026, 12, 30)
        denim.endTime shouldBe LocalTime.of(23, 0)
        denim.sourceUrl shouldBe "https://b-flat-berlin.de/events/gyb4lhmmebe89bd-5m6z2-wedje"
        denim.sourceId shouldBe "b_flat:gyb4lhmmebe89bd-5m6z2-wedje"
        denim.imageUrl!! shouldStartWith "https://images.squarespace-cdn.com/"
        denim.artists.map { it.name } shouldContainExactly listOf("DENIM")
        denim.description.shouldBeNull()
    }

    @Test
    fun `bills the act before the programme name`() {
        event(LocalDate.of(2027, 1, 24)).artists.map { it.name } shouldContainExactly listOf("Have you ever been Experienced?")
    }

    @Test
    fun `bills the act without its countries, a guest's instrument or the title's quotes`() {
        fun acts(date: LocalDate) = event(date).artists.map { it.name }

        acts(LocalDate.of(2027, 1, 3)) shouldContainExactly listOf("Ilona Damięcka Quartet")
        acts(LocalDate.of(2027, 1, 16)) shouldContainExactly listOf("Tight Lines", "Mette Nadja")
        acts(LocalDate.of(2027, 1, 2)) shouldContainExactly listOf("The B-flat All-Stars", "Ken Norris")
        acts(LocalDate.of(2027, 1, 28)) shouldContainExactly listOf("James Crutchfield")
        acts(LocalDate.of(2027, 1, 26)) shouldContainExactly listOf("Antonio Dayyani Sextet")
    }

    @Test
    fun `leaves the musicians of a jam session or a tribute to the event page`() {
        event(LocalDate.of(2027, 1, 6)).artists.shouldBeEmpty()
        event(LocalDate.of(2027, 1, 31)).artists.shouldBeEmpty()
        event(LocalDate.of(2027, 1, 22)).artists.shouldBeEmpty()
    }

    @Test
    fun `bills a band by its own name in capitals, and an ensemble without the word for what it is`() {
        fun acts(date: LocalDate) = event(date).artists.map { it.name }

        // Events 22451, 22452 and 22461.
        acts(LocalDate.of(2026, 12, 30)) shouldContainExactly listOf("DENIM")
        acts(LocalDate.of(2026, 12, 31)) shouldContainExactly listOf("DENIM")
        events
            .single { "ZAKOHANA" in it.title }
            .artists
            .first()
            .name shouldBe "ZAKOHANA"
        events.single { "Big Mama Society" in it.title }.artists.map { it.name } shouldContainExactly listOf("Big Mama Society")
    }
}
