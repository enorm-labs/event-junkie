package de.norm.events.sitemap

import java.time.LocalDate
import java.time.YearMonth

/**
 * One part of the events sitemap (#7727), which one file would take past Google's 50,000 URLs. A
 * part is named by calendar month, `01` to `12`, over the window from this month to 11 months
 * ahead, so each name holds one month at a time and keeps its content all month. [LATER] holds the
 * rest. The names never change, so the sitemap index stays a static file.
 */
sealed interface EventsSitemapPart {
    val path: String

    /** The dates, by an event's end or else its date, that this part covers on [today]: from inclusive, until exclusive. */
    fun range(today: LocalDate): Pair<LocalDate, LocalDate?>

    data class Month(
        val month: Int
    ) : EventsSitemapPart {
        init {
            require(month in 1..MONTHS) { "No month $month" }
        }

        override val path = month.toString().padStart(2, '0')

        override fun range(today: LocalDate): Pair<LocalDate, LocalDate?> {
            val current = YearMonth.from(today)
            val named = current.withMonth(month).let { if (it < current) it.plusYears(1) else it }
            return named.atDay(1) to named.plusMonths(1).atDay(1)
        }
    }

    data object LATER : EventsSitemapPart {
        override val path = "later"

        override fun range(today: LocalDate): Pair<LocalDate, LocalDate?> = YearMonth.from(today).plusMonths(MONTHS.toLong()).atDay(1) to null
    }

    companion object {
        private const val MONTHS = 12

        /** Every part, in the order the sitemap index lists them. */
        val ALL: List<EventsSitemapPart> = (1..MONTHS).map(::Month) + LATER

        fun fromPath(path: String): EventsSitemapPart? = ALL.firstOrNull { it.path == path }
    }
}
