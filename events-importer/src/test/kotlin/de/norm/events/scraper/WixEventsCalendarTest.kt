package de.norm.events.scraper

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.YearMonth

class WixEventsCalendarTest {
    private fun calendar(json: String) = wixCalendarOf(SCRAPER_JSON.readTree(json))

    @Test
    fun `reads the month in Berlin time and asks for another one from local midnight`() {
        val calendar =
            calendar(
                """{"component": {"id": "comp-1"}, "calendarLayout": {"referenceDate": "2026-12-31T23:00:00.000Z"}, "instance": {"instance": "token"}}"""
            ).shouldNotBeNull()

        calendar.month shouldBe YearMonth.of(2027, 1)
        calendar.token shouldBe "token"
        calendar.monthUrl("https://www.example.de/%C3%BCbersicht", YearMonth.of(2027, 4)) shouldBe
            "https://www.example.de/_api/wix-one-events-server/web/calendar-events/viewer" +
            "?referenceDate=2027-03-31T22:00:00Z&compId=comp-1&tz=Europe/Berlin"
    }

    @Test
    fun `is null without a component or a token, and names no month for a list widget`() {
        val month = """"calendarLayout": {"referenceDate": "2026-12-31T23:00:00.000Z"}"""
        calendar("""{$month, "instance": {"instance": "token"}}""").shouldBeNull()
        calendar("""{"component": {"id": "comp-1"}, $month}""").shouldBeNull()
        listOf("""{"loadedPages": []}""", """{"referenceDate": "soon"}""").forEach { layout ->
            calendar("""{"component": {"id": "comp-1"}, "calendarLayout": $layout, "instance": {"instance": "token"}}""")
                .shouldNotBeNull()
                .month
                .shouldBeNull()
        }
    }
}
