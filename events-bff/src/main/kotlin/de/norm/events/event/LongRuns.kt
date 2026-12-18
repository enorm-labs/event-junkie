package de.norm.events.event

/**
 * The long runs a day list folds into its "Running for weeks" block (#2594, #6906). The frontend's `lib/longRuns.ts` holds
 * the same two numbers for the lists it folds itself, and `LongRunsTest` pins them here.
 */
internal object LongRuns {
    /** A run longer than this many calendar days, `event_date` to `end_date` inclusive, is a long run. */
    const val LONG_RUN_DAYS = 7

    /** On this many last days a long run is a card again, so it does not fold. */
    const val CLOSING_DAYS = 3

    const val DAY_PARAM = "foldOn"

    /**
     * True when the row folds on `:foldOn`: a long run that opened before the day and has [CLOSING_DAYS] or more left. A null
     * `end_date` is false before any arithmetic, so `NOT` keeps the row.
     */
    const val FOLDS_ON =
        "(e.end_date IS NOT NULL AND e.event_date < :$DAY_PARAM AND e.end_date - e.event_date + 1 > $LONG_RUN_DAYS " +
            "AND e.end_date - CAST(:$DAY_PARAM AS date) >= $CLOSING_DAYS)"
}
