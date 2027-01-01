package de.norm.events.scraper

import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay

class PartyEndTest {
    @Test
    fun `endAfterTitleLength counts a length of more than a day from the start`() {
        val night = LocalDate.of(2026, 12, 31)
        val start = LocalTime.of(22, 0)
        endAfterTitleLength("LILITH x FEIERAMT NYE 35h", night, start) shouldBe LocalDateTime.of(2027, 1, 2, 9, 0)
        endAfterTitleLength("HEISSS 30 hours", night, start) shouldBe LocalDateTime.of(2027, 1, 2, 4, 0)
        listOf("33H", "33 HR", "33 hrs", "33 Hours").forEach { length ->
            withClue(length) { endAfterTitleLength("Party ($length)", night, start) shouldBe LocalDateTime.of(2027, 1, 2, 7, 0) }
        }
        // A short length before the long one does not hide it.
        endAfterTitleLength("12h club + 36h garden", night, start) shouldBe LocalDateTime.of(2027, 1, 2, 10, 0)
    }

    @Test
    fun `endAfterTitleLength reads no length from a clock, a short night or a missing start`() {
        val night = LocalDate.of(2026, 12, 31)
        val start = LocalTime.of(22, 0)
        val titles =
            listOf("after 22h: DJs", "Rave 12 hour", "24h Rave", "ab 22:30h", "ab 22.30h", "Party 2026/27", "90 Happy People", "999h", "No length")
        titles.forEach { title -> withClue(title) { endAfterTitleLength(title, night, start).shouldBeNull() } }
        endAfterTitleLength("NYE 35h", night, null).shouldBeNull()
    }

    @Test
    fun `lastDayOfParty finds the day in the week after the start, over the turn of the year`() {
        val night = LocalDate.of(2026, 12, 31)
        lastDayOfParty(night, MonthDay.of(1, 3)) shouldBe LocalDate.of(2027, 1, 3)
        lastDayOfParty(night, MonthDay.of(1, 7)) shouldBe LocalDate.of(2027, 1, 7)
        // The start day itself, a day before it and one far away state no end of a party of several days.
        listOf(MonthDay.of(12, 31), MonthDay.of(12, 30), MonthDay.of(1, 8)).forEach { day ->
            withClue(day) { lastDayOfParty(night, day).shouldBeNull() }
        }
    }
}
