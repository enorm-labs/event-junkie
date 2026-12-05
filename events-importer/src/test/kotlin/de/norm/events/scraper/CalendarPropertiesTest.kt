package de.norm.events.scraper

import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

class CalendarPropertiesTest {
    @Test
    fun `siteTime reads a VALUE=DATE property as all-day`() {
        CalendarProperty("20261017", mapOf("VALUE" to "DATE")).siteTime() shouldBe SiteTime(LocalDate.of(2026, 10, 17), null)
    }

    @Test
    fun `siteTime reads a bare eight-digit value as all-day without a VALUE parameter`() {
        CalendarProperty("20261017").siteTime() shouldBe SiteTime(LocalDate.of(2026, 10, 17), null)
    }

    @Test
    fun `siteTime moves a UTC time to Berlin, summer and winter`() {
        CalendarProperty("20260715T180000Z").siteTime() shouldBe SiteTime(LocalDate.of(2026, 7, 15), LocalTime.of(20, 0))
        CalendarProperty("20261215T230000Z").siteTime() shouldBe SiteTime(LocalDate.of(2026, 12, 16), LocalTime.of(0, 0))
    }

    @Test
    fun `siteTime moves a UTC time to the zone it is given`() {
        CalendarProperty("20260715T180000Z").siteTime(ZoneOffset.ofHours(1)) shouldBe SiteTime(LocalDate.of(2026, 7, 15), LocalTime.of(19, 0))
    }

    @Test
    fun `siteTime reads a TZID wall-clock time as printed`() {
        CalendarProperty(" 20261017T213000 ", mapOf("TZID" to "Europe/Berlin")).siteTime() shouldBe
            SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(21, 30))
    }

    @Test
    fun `dateTime is midnight for an all-day value`() {
        SiteTime(LocalDate.of(2026, 10, 17), null).dateTime shouldBe LocalDateTime.of(2026, 10, 17, 0, 0)
        SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(21, 30)).dateTime shouldBe LocalDateTime.of(2026, 10, 17, 21, 30)
    }

    @Test
    fun `an all-day value sorts before a timed one on the same day`() {
        SiteTime(LocalDate.of(2026, 10, 17), null) shouldBeLessThan SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(9, 0))
    }

    @Test
    fun `endOf reads an all-day DTEND as the day after the last day`() {
        val start = SiteTime(LocalDate.of(2026, 12, 4), null)

        endOf(start, SiteTime(LocalDate.of(2026, 12, 6), null)) shouldBe SiteTime(LocalDate.of(2026, 12, 5), null)
        endOf(start, SiteTime(LocalDate.of(2026, 12, 5), null)).shouldBeNull()
        endOf(start, SiteTime(LocalDate.of(2026, 12, 4), null)).shouldBeNull()
    }

    @Test
    fun `endOf carries an all-day run over the turn of the year`() {
        endOf(SiteTime(LocalDate.of(2026, 12, 30), null), SiteTime(LocalDate.of(2027, 1, 2), null)) shouldBe
            SiteTime(LocalDate.of(2027, 1, 1), null)
    }

    @Test
    fun `endOf keeps a timed end after a timed start, also past midnight and over several days`() {
        val start = SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(21, 0))

        endOf(start, SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(23, 45))) shouldBe SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(23, 45))
        endOf(start, SiteTime(LocalDate.of(2026, 10, 18), LocalTime.of(4, 0))) shouldBe SiteTime(LocalDate.of(2026, 10, 18), LocalTime.of(4, 0))
        endOf(start, SiteTime(LocalDate.of(2026, 10, 20), LocalTime.of(2, 0))) shouldBe SiteTime(LocalDate.of(2026, 10, 20), LocalTime.of(2, 0))
    }

    @Test
    fun `endOf drops a timed end that is not after the start, or that follows an all-day start`() {
        val start = SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(21, 0))

        endOf(start, start).shouldBeNull()
        endOf(start, SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(20, 0))).shouldBeNull()
        endOf(SiteTime(LocalDate.of(2026, 10, 17), null), SiteTime(LocalDate.of(2026, 10, 17), LocalTime.of(23, 0))).shouldBeNull()
    }
}
