package de.norm.events.dataquality

import de.norm.events.scraper.LimitedAspect
import java.time.LocalDate

/**
 * The Pillar 2 gate (#2604): which of today's [QualityIssue] shares got worse than the source's own
 * recent history.
 *
 * **The baseline is the snapshot table, not a stored file.** Each source and metric is compared with
 * the median of its own share over the [BASELINE_DAYS] days before today. Nobody maintains a
 * baseline, and a fix that lowers a share lowers the baseline a week later on its own.
 *
 * **A median, not a mean or yesterday's value.** One bad day in the window does not move a median.
 *
 * Four guards keep the gate from firing on noise:
 * - [MIN_EVENTS]: a source with five events moves twenty points when one event changes.
 * - [MIN_EXCESS_EVENTS]: at 13 events two new gaps pass the points gate, and nothing was lost (#4794).
 * - [MIN_BASELINE_DAYS]: the median of one or two days is that day, not a baseline. A new source
 *   is therefore not judged in its first three days.
 * - [MAX_WORSENING_POINTS]: a share measured in percentage points, so the gate reads the same for a
 *   source at 2 % and one at 60 %.
 *
 * Every metric in [QualityIssue] counts something bad, so a rise is always the worse direction.
 * `totalEvents` and `suspectNonArtistTitles` are in the table too and are skipped: the first is the
 * denominator, and the second counts names rather than events. The [NOT_JUDGED] review queues are
 * skipped as well.
 *
 * Two metrics are judged on a narrower series under their own name: `flaggedAtImport` on
 * [FLAGGED_AT_IMPORT_KEPT_OUT], as a review flag costs the event nothing (#3148), and `missingPrice`
 * on [MISSING_PRICE_UPCOMING], as a far-ahead night rarely has a presale yet (#4420).
 *
 * A series whose metric maps to an aspect the source declares in its `VenueLimitations` is measured
 * but never [Verdict.regressed] (#3195). The source does not publish that field reliably, so its share
 * has no baseline worth an alert. [excuses] holds the rule, and the report's unexplained shares use it too.
 */
object DataQualityRegressionCheck {
    /** How far back the baseline reaches, today excluded. */
    private const val BASELINE_DAYS = 7L

    /** The least number of days with a row that makes a median a baseline. */
    private const val MIN_BASELINE_DAYS = 3

    /** The least number of events today for a source to be judged at all. */
    const val MIN_EVENTS = 10L

    /** A rise of more than this many percentage points over the baseline is a regression. */
    private const val MAX_WORSENING_POINTS = 10.0

    /**
     * The least number of affected events above what the median share implies for today's event count.
     * A share must pass this and [MAX_WORSENING_POINTS] both to regress.
     */
    const val MIN_EXCESS_EVENTS = 3.0

    /** The snapshot series of `flaggedAtImport` without the events flagged only for review. */
    const val FLAGGED_AT_IMPORT_KEPT_OUT = "flaggedAtImportKeptOut"

    /**
     * The snapshot series of `missingPrice` over the events dated in the next [PRICE_WINDOW_DAYS] days,
     * today included (#4420). Its `totalEvents` counts those events alone, so [MIN_EVENTS] does too. A
     * venue that announces far-ahead nights without a presale must not read as a scraper that lost its
     * prices. The snapshot keeps the full `missingPrice` series for the dashboard.
     */
    const val MISSING_PRICE_UPCOMING = "missingPriceUpcoming"

    /**
     * How far ahead a missing price counts as a gap: events dated from today up to, not including,
     * today plus this many days. A threshold, not a product rule: change it if the alert stays noisy or goes quiet.
     */
    const val PRICE_WINDOW_DAYS = 30L

    private const val PERCENT = 100.0

    /** Absorbs the rounding of a share times a count, so exactly [MIN_EXCESS_EVENTS] passes. */
    private const val EPSILON = 1e-9

    /**
     * The declared aspect that takes a metric out of the gate and out of the unexplained shares. For
     * `missingPrice`, [PRICE_PARTS] together count as `PRICE` too; see [excuses].
     */
    val ACCEPTED_ASPECT: Map<QualityIssue, LimitedAspect> =
        mapOf(
            QualityIssue.CONCERTS_WITHOUT_ARTIST to LimitedAspect.ARTISTS,
            QualityIssue.EVENTS_TYPED_OTHER to LimitedAspect.EVENT_TYPE,
            QualityIssue.MISSING_GENRE to LimitedAspect.GENRE,
            QualityIssue.MISSING_PROMOTER to LimitedAspect.PROMOTERS,
            QualityIssue.MISSING_PRICE to LimitedAspect.PRICE,
            QualityIssue.MISSING_START_TIME to LimitedAspect.START_TIME
        )

    /**
     * The two price aspects that excuse `missingPrice` only together (#5002). `missingPrice` counts an
     * event with no figure at all, and a source that publishes neither price has none to lose. One of
     * the two alone does not excuse it: a source without a presale price can still lose its box-office price.
     */
    val PRICE_PARTS: Set<LimitedAspect> = setOf(LimitedAspect.PRICE_BOX_OFFICE, LimitedAspect.PRICE_PRESALE)

    /** The metrics no declaration can excuse: each counts work of ours or a gate's verdict, not a field the venue publishes. */
    internal val ALWAYS_JUDGED: Set<QualityIssue> =
        setOf(
            QualityIssue.UNREVIEWED_LICENCE,
            QualityIssue.FLAGGED_AT_IMPORT
        )

    /**
     * The review queues the gate never judges (#3314). A new act MusicBrainz does not know is a name
     * to read in `/musicbrainz-review`, not a defect, and three of them move a small venue past the threshold.
     * One dead image URL on a recurring night does the same (#7294).
     */
    val NOT_JUDGED: Set<QualityIssue> =
        setOf(
            QualityIssue.TITLE_DERIVED_SINGLETONS,
            QualityIssue.TITLE_DERIVED_UNMATCHED,
            QualityIssue.IMAGE_REFUSED
        )

    /** The metric each judged snapshot series is reported as. */
    private val METRIC_OF_SERIES =
        QualityIssue.KEYS.associateWith { it } - NOT_JUDGED.map { it.key }.toSet() - QualityIssue.FLAGGED_AT_IMPORT.key -
            QualityIssue.MISSING_PRICE.key + (FLAGGED_AT_IMPORT_KEPT_OUT to QualityIssue.FLAGGED_AT_IMPORT.key) +
            (MISSING_PRICE_UPCOMING to QualityIssue.MISSING_PRICE.key)

    /**
     * One judged source and metric.
     *
     * [baselinePct] is `null` when the source had too few days of history or too few events today to
     * be judged; [regressed] is then false. [limitationAccepted] is true when the source declares the
     * metric's aspect; the share can then get [worse] without being [regressed]. A share that is [worse]
     * by fewer than [MIN_EXCESS_EVENTS] [excessEvents] is not [regressed] either. [windowDays] is set
     * when the share counts only the events of that many days ahead, and [totalEvents] then counts them alone.
     */
    data class Verdict(
        val source: String,
        val metric: String,
        val todayPct: Double,
        val baselinePct: Double?,
        val totalEvents: Long,
        val limitationAccepted: Boolean = false,
        val windowDays: Long? = null
    ) {
        val worse: Boolean
            get() = baselinePct != null && todayPct - baselinePct > MAX_WORSENING_POINTS

        /** Today's affected events less the number the baseline share implies for [totalEvents]; `null` when not judged. */
        val excessEvents: Double?
            get() = baselinePct?.let { (todayPct - it) * totalEvents / PERCENT }

        /** True when the share is [worse] by at least [MIN_EXCESS_EVENTS] events. */
        val enoughEvents: Boolean
            get() = (excessEvents ?: 0.0) >= MIN_EXCESS_EVENTS - EPSILON

        val regressed: Boolean
            get() = worse && enoughEvents && !limitationAccepted
    }

    /** The first day of the baseline window for [today]. The last day is the day before [today]. */
    fun baselineStart(today: LocalDate): LocalDate = today.minusDays(BASELINE_DAYS)

    /**
     * One [Verdict] per judged [QualityIssue] row in [today], in the order of [today].
     *
     * [history] can hold any rows; only those of the [BASELINE_DAYS] days before the date of each
     * [today] row count. A row with zero events has no share and is ignored on both sides.
     * [declaredAspects] maps a source slug to the aspects its `VenueLimitations` declare.
     */
    fun check(
        today: List<DataQualitySnapshotEntity>,
        history: List<DataQualitySnapshotEntity>,
        declaredAspects: Map<String, Set<LimitedAspect>> = emptyMap()
    ): List<Verdict> {
        val shares =
            judged(history).groupBy { it.sourceSlug to it.metric }

        return judged(today)
            .map { row ->
                val window = baselineStart(row.snapshotDate)..row.snapshotDate.minusDays(1)
                val past =
                    shares[row.sourceSlug to row.metric]
                        .orEmpty()
                        .filter { it.snapshotDate in window }
                        .map { share(it) }
                val judged = row.totalEvents >= MIN_EVENTS && past.size >= MIN_BASELINE_DAYS
                Verdict(
                    source = row.sourceSlug,
                    metric = row.metric,
                    todayPct = share(row),
                    baselinePct = if (judged) median(past) else null,
                    totalEvents = row.totalEvents,
                    limitationAccepted = accepts(declaredAspects[row.sourceSlug].orEmpty(), row.metric),
                    windowDays = PRICE_WINDOW_DAYS.takeIf { row.metric == QualityIssue.MISSING_PRICE.key }
                )
            }
    }

    /** The rows of a judged series with a share, each renamed to the metric it is reported as. */
    private fun judged(rows: List<DataQualitySnapshotEntity>): List<DataQualitySnapshotEntity> =
        rows.mapNotNull { row ->
            METRIC_OF_SERIES[row.metric]?.takeIf { row.totalEvents > 0 }?.let { row.copy(metric = it) }
        }

    /**
     * Whether the [declared] aspects of a source excuse [issue]. The gate and the report's unexplained
     * shares both call this, so the two cannot disagree on what a declaration excuses (#5002).
     */
    fun excuses(
        declared: Set<LimitedAspect>,
        issue: QualityIssue
    ): Boolean {
        val aspect = ACCEPTED_ASPECT[issue] ?: return false
        return aspect in declared || (aspect == LimitedAspect.PRICE && declared.containsAll(PRICE_PARTS))
    }

    /** The [ACCEPTED_ASPECT] metrics the [declared] aspects excuse, in the map's order. */
    fun excusedIssues(declared: Set<LimitedAspect>): List<QualityIssue> = ACCEPTED_ASPECT.keys.filter { excuses(declared, it) }

    private fun accepts(
        declared: Set<LimitedAspect>,
        metric: String
    ): Boolean = QualityIssue.byKey(metric)?.let { excuses(declared, it) } == true

    private fun share(row: DataQualitySnapshotEntity): Double = row.metricCount * PERCENT / row.totalEvents

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }
}
