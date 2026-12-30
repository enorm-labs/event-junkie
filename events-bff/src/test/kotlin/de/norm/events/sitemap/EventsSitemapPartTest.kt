package de.norm.events.sitemap

import de.norm.events.common.BERLIN
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

class EventsSitemapPartTest {
    private val today = LocalDate.of(2026, 12, 30)

    private fun month(month: Int) = EventsSitemapPart.Month(month).range(today)

    @Test
    fun `names the twelve months from this one and a part for later, in index order`() {
        assertThat(EventsSitemapPart.ALL.map { it.path })
            .containsExactly("01", "02", "03", "04", "05", "06", "07", "08", "09", "10", "11", "12", "later")
    }

    @Test
    fun `a month part covers this month or, once it is past, the same month next year`() {
        assertThat(month(12)).isEqualTo(LocalDate.of(2026, 12, 1) to LocalDate.of(2027, 1, 1))
        assertThat(month(1)).isEqualTo(LocalDate.of(2027, 1, 1) to LocalDate.of(2027, 2, 1))
        assertThat(month(11)).isEqualTo(LocalDate.of(2027, 11, 1) to LocalDate.of(2027, 12, 1))
    }

    @Test
    fun `later starts where the twelfth month ends and has no end`() {
        assertThat(EventsSitemapPart.LATER.range(today)).isEqualTo(LocalDate.of(2027, 12, 1) to null)
    }

    @Test
    fun `the month turns at midnight in Berlin, not in UTC`() {
        // 23:30 UTC on the last of December is already New Year's Day in Berlin.
        val newYear = LocalDate.now(Clock.fixed(Instant.parse("2026-12-31T23:30:00Z"), BERLIN))

        assertThat(EventsSitemapPart.Month(12).range(newYear)).isEqualTo(LocalDate.of(2027, 12, 1) to LocalDate.of(2028, 1, 1))
    }

    @Test
    fun `maps a path back to its part, and nothing else`() {
        assertThat(EventsSitemapPart.fromPath("03")).isEqualTo(EventsSitemapPart.Month(3))
        assertThat(EventsSitemapPart.fromPath("later")).isEqualTo(EventsSitemapPart.LATER)
        assertThat(listOf("3", "13", "00", "").map(EventsSitemapPart::fromPath)).containsOnlyNulls()
    }
}
