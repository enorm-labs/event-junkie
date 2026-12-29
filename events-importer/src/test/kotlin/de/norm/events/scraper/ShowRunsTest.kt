package de.norm.events.scraper

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class ShowRunsTest {
    private fun performance(
        date: LocalDate,
        page: String = "show",
        time: LocalTime? = null
    ) = ScrapedEvent(
        title = page,
        eventType = "SHOW",
        eventDate = date,
        startTime = time,
        sourceUrl = "https://example.de/$page",
        sourceId = "test:$page-$date",
        ticketUrl = "https://example.de/shop/$page-$date"
    )

    @Test
    fun `folds a show of many performances over weeks and keeps a short series apart`() {
        val d = LocalDate.of(2027, 1, 5)
        val run = (0L until 12L).map { performance(d.plusDays(it * 2), time = LocalTime.of(20, 0)) }
        val short = (0L until 12L).map { performance(d.plusDays(it), page = "short") }
        val single = performance(d, page = "gala", time = LocalTime.of(21, 0))

        val folded = (run + short + single).collapseShowRuns { it.sourceUrl }

        folded.size shouldBe 14
        val show = folded.first()
        show.sourceId shouldBe "https://example.de/show"
        show.eventDate shouldBe d
        show.endDate shouldBe d.plusDays(22)
        show.startTime.shouldBeNull()
        show.ticketUrl.shouldBeNull()
        folded.last() shouldBe single.copy(storedRunId = "https://example.de/gala")
    }

    @Test
    fun `a show listed too short for a run names its key as the stored run`() {
        val d = LocalDate.of(2027, 1, 5)
        val few = (0L until 9L).map { performance(d.plusDays(it * 3), time = LocalTime.of(14, 0)) }

        val listed = few.collapseShowRuns { it.sourceUrl }

        listed shouldBe few.map { it.copy(storedRunId = "https://example.de/show") }
        listOf(performance(d))
            .collapseShowRuns { null }
            .single()
            .storedRunId
            .shouldBeNull()
    }

    @Test
    fun `performances of a stored show run fold into it however few are listed`() {
        val d = LocalDate.of(2026, 12, 29)
        val few =
            (0L until 9L).map {
                performance(d.plusDays(it * 3), time = LocalTime.of(11, 0)).copy(eventType = "CONCERT", storedRunId = "test:show", soldOut = true)
            }
        val other = performance(d, page = "gala", time = LocalTime.of(21, 0)).copy(storedRunId = "test:gala")

        val folded = (few + other).foldIntoRuns(runIds = emptySet(), showRunIds = setOf("test:show"))

        folded.size shouldBe 2
        val run = folded.first()
        run.sourceId shouldBe "test:show"
        run.eventType shouldBe "SHOW"
        run.eventDate shouldBe d
        run.endDate shouldBe d.plusDays(24)
        run.startTime.shouldBeNull()
        run.ticketUrl.shouldBeNull()
        run.soldOut shouldBe false
        folded.last() shouldBe other
    }

    @Test
    fun `the last listed performance of a stored show run folds into a run with no end`() {
        val last = performance(LocalDate.of(2027, 1, 24), time = LocalTime.of(14, 0)).copy(storedRunId = "test:show")

        val run = listOf(last).foldIntoRuns(runIds = emptySet(), showRunIds = setOf("test:show")).single()

        run.sourceId shouldBe "test:show"
        run.eventDate shouldBe last.eventDate
        run.endDate.shouldBeNull()
        run.startTime.shouldBeNull()
    }
}
