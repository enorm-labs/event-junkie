package de.norm.events.scraper

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

class WeekdayDateExtensionsTest {
    private fun clockAt(date: String) = Clock.fixed(LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    @Test
    fun `weekdayDayMonth reads the year the weekday names`() {
        // 8 August is a Saturday in 2026 and a Sunday in 2027.
        weekdayDayMonth("Sa", 8, 8, clockAt("2026-07-09")) shouldBe LocalDate.of(2026, 8, 8)
        weekdayDayMonth("So", 8, 8, clockAt("2026-07-09")) shouldBe LocalDate.of(2027, 8, 8)
    }

    @Test
    fun `weekdayDayMonth reads the weekday in any case`() {
        weekdayDayMonth("SA", 8, 8, clockAt("2026-07-09")) shouldBe LocalDate.of(2026, 8, 8)
    }

    @Test
    fun `weekdayDayMonth crosses New Year in both directions`() {
        // 2 January 2027 is a Saturday, 31 December 2026 a Thursday.
        weekdayDayMonth("Sa", 2, 1, clockAt("2026-12-20")) shouldBe LocalDate.of(2027, 1, 2)
        weekdayDayMonth("Do", 31, 12, clockAt("2027-01-05")) shouldBe LocalDate.of(2026, 12, 31)
    }

    @Test
    fun `weekdayDayMonth returns null for an impossible day`() {
        weekdayDayMonth("Mo", 31, 2, clockAt("2026-07-09")).shouldBeNull()
        weekdayDayMonth("Mo", 1, 13, clockAt("2026-07-09")).shouldBeNull()
    }

    @Test
    fun `weekdayDayMonth returns null for an unknown weekday`() {
        weekdayDayMonth("Xy", 8, 8, clockAt("2026-07-09")).shouldBeNull()
        weekdayDayMonth("Sat", 8, 8, clockAt("2026-07-09")).shouldBeNull()
    }
}
