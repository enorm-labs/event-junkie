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
        folded.last() shouldBe single
    }
}
