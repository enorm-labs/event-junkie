package de.norm.events.scraper.kugelbar

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [KugelbarOverviewPageScraper], against the `/neues/` page captured on 2026-12-22. */
class KugelbarOverviewPageScraperTest {
    private val scraper = KugelbarOverviewPageScraper()
    private val baseUrl = "https://kugelbar.berlin/neues/"

    private val events by lazy { scraper.scrape(fixtureDocument("kugelbar/kugelbar-overview.html", baseUrl), baseUrl) }

    private fun on(
        date: String,
        title: String
    ) = events.single { it.eventDate == LocalDate.parse(date) && it.title == title }

    @Test
    fun `reads every card but the holiday, the open call and the running club`() {
        events shouldHaveSize 29
        events.map { it.title }.forEach { title ->
            listOf("holiday", "open call", "running club").forEach { title.contains(it) shouldBe false }
        }
    }

    @Test
    fun `maps a quiz night keyed on the post id`() {
        val quiz = on("2026-12-15", "kugelquiz with yvonne nightstand")

        quiz.eventType shouldBe EventType.QUIZ.name
        quiz.typeIsFallback shouldBe false
        quiz.startTime shouldBe LocalTime.of(19, 0)
        quiz.endTime.shouldBeNull()
        quiz.sourceUrl shouldBe "https://kugelbar.berlin/events/kugelquiz-with-yvonne-nightstand-15-12-26/"
        quiz.sourceId shouldBe "${EventSource.KUGELBAR.sourceIdPrefix}515"
    }

    @Test
    fun `reads a time range as start and end`() {
        val decks = on("2026-12-13", "slow decks christmas edition")

        decks.eventType shouldBe EventType.PARTY.name
        decks.startTime shouldBe LocalTime.of(17, 0)
        decks.endTime shouldBe LocalTime.of(22, 0)
    }

    @Test
    fun `types bingo and board games as game nights, the world cup as a screening and the barbecue as other`() {
        on("2026-11-10", "drag bingo night").eventType shouldBe EventType.QUIZ.name
        on("2026-12-27", "fireside sunday").eventType shouldBe EventType.QUIZ.name
        on("2026-06-25", "world cup ecuador – germany").eventType shouldBe EventType.SCREENING.name
        on("2026-06-21", "kiezgrillen").eventType shouldBe EventType.OTHER.name
    }

    @Test
    fun `an untyped special is a party by fallback`() {
        val oddball = on("2026-12-31", "oddball new year’s eve")

        oddball.eventType shouldBe EventType.PARTY.name
        oddball.typeIsFallback shouldBe true
        oddball.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `takes the post title where the poster only drops a space`() {
        on("2026-11-24", "pubquiz with clue’s brothers").startTime shouldBe LocalTime.of(19, 30)
        events.map { it.title } shouldNotContain "pubquizwith clue's brothers"
    }

    @Test
    fun `a card without a time keeps its date`() {
        on("2026-10-26", "pup quiz with clues brothers").startTime.shouldBeNull()
    }

    @Test
    fun `a page without the event list yields no events`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl) shouldHaveSize 0
    }
}
