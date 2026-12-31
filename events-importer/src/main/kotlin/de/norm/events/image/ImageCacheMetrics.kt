package de.norm.events.image

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Tags
import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicLong

/**
 * Every meter the image cache publishes, and the only place their names and tags are written down.
 *
 * **ADR-019 and ADR-020 shipped the subsystem with no instrumentation, and #843 paid for it.** The
 * one question a rollout turns on — is the backfill done? — had two answers available, and both were
 * accidents: counting lines in a log the node rotated mid-run, and a generic per-host HTTP counter
 * that happened to name the imgproxy sidecar. Neither is something to build an alert on.
 *
 * The split is [ImporterMetrics][de.norm.events.importing.ImporterMetrics]': **counters are recorded
 * where the thing happens, gauges read an [AtomicLong] that [ImageMetricsRefreshService] refreshes**.
 * Micrometer reads a gauge synchronously on the thread serving the actuator endpoint, and every
 * query this module can make suspends, so a supplier that asked the database would block a Netty
 * event-loop thread.
 *
 * **No `host` tag anywhere, and no timer.** A series per venue host is what pushed the importer
 * past the scrape's sample limit (#4326), and [de.norm.events.MetricsConfiguration] drops
 * `client_name` from `http.client.requests` for that reason.
 */
@Component
class ImageCacheMetrics(
    private val registry: MeterRegistry
) {
    /**
     * One holder per URL state, `failed` aside, all registered at construction so none can be absent.
     * Prometheus refuses one name with two sets of tag keys, so these carry a `reason` too.
     */
    private val urlStates =
        (UrlState.entries - UrlState.FAILED).associateWith { state -> gauge(URLS, Tags.of(TAG_STATE, state.tag, TAG_REASON, NO_REASON)) }

    /** The `failed` state, one holder per cause. */
    private val failedUrls =
        ImageFailureKind.entries.associateWith { kind -> gauge(URLS, Tags.of(TAG_STATE, UrlState.FAILED.tag, TAG_REASON, kind.tag)) }

    private val derivativeBacklog = gauge(DERIVATIVE_BACKLOG, Tags.empty())

    private val sweepCandidates = SweepKind.entries.associateWith { kind -> gauge(SWEEP_CANDIDATES, Tags.of(TAG_KIND, kind.tag)) }

    /**
     * Every counter, created at construction rather than on first increment.
     *
     * **A counter that has never incremented is absent from the exposition, and an absent series
     * cannot fire a rule.** `deploy/alerts/README.md` records what that cost: a rule summing two
     * counters was un-fireable during exactly the normal operation it watched, because one side had
     * no series yet. Registering at zero here means a rule against any of these is evaluable from
     * the first scrape after a restart.
     */
    private val fetchOutcomes = FetchOutcome.entries.associateWith { counter(FETCH, TAG_OUTCOME, it.tag) }
    private val derivativeOutcomes = DerivativeOutcomeTag.entries.associateWith { counter(DERIVATIVES, TAG_OUTCOME, it.tag) }
    private val sweepDeletions = SweepKind.entries.associateWith { counter(SWEEP_DELETED, TAG_KIND, it.tag) }

    /** Batched rather than per URL: a counter sums either way. */
    fun recordFetchPass(outcome: CacheOutcome) {
        fetchOutcomes.getValue(FetchOutcome.FETCHED).increment(outcome.fetched.toDouble())
        fetchOutcomes.getValue(FetchOutcome.UNCHANGED).increment(outcome.unchanged.toDouble())
        fetchOutcomes.getValue(FetchOutcome.FAILED).increment(outcome.failed.toDouble())
    }

    /**
     * `refused` counts a width imgproxy would not render **and** a store that would not take the
     * bytes, exactly as [DerivativeOutcome] conflates them. Neither fails the image, so a rising
     * refusal rate against a backlog that is not draining is the signal, not either one alone.
     */
    fun recordDerivativePass(outcome: DerivativeOutcome) {
        derivativeOutcomes.getValue(DerivativeOutcomeTag.WRITTEN).increment(outcome.variants.toDouble())
        derivativeOutcomes.getValue(DerivativeOutcomeTag.REFUSED).increment(outcome.refused.toDouble())
    }

    /**
     * **The gauges are published whether or not anything was deleted**, which is the whole point.
     * `app.images.sweep.enabled` exists so a rule can be watched before it is trusted, and in that
     * mode the only report was a log line every six hours. The counters move only when [deleting].
     *
     * They are as stale as the sweep's own tick, six hours, and that is the number they describe —
     * unlike the gauges above, which the one-minute refresh keeps current.
     */
    fun recordSweep(
        outcome: RemovalOutcome,
        deleting: Boolean
    ) {
        sweepCandidates.getValue(SweepKind.ROWS).set(outcome.images.toLong())
        sweepCandidates.getValue(SweepKind.STRAYS).set(outcome.strays.toLong())
        if (!deleting) return
        sweepDeletions.getValue(SweepKind.ROWS).increment(outcome.images.toDouble())
        sweepDeletions.getValue(SweepKind.OBJECTS).increment(outcome.objects.toDouble())
        sweepDeletions.getValue(SweepKind.STRAYS).increment(outcome.strays.toDouble())
    }

    /**
     * A state or a cause that [counts] does not name is at zero. A failed row with no cause counts as
     * [ImageFailureKind.FETCH_FAILED], so the causes always sum to the failed URLs.
     */
    fun updateUrlStates(counts: List<ImageUrlCountRow>) {
        val (failed, others) = counts.partition { it.state == UrlState.FAILED }
        urlStates.forEach { (state, holder) -> holder.set(others.filter { it.state == state }.sumOf { it.urls }) }
        failedUrls.forEach { (kind, holder) -> holder.set(failed.filter { (it.failureKind ?: ImageFailureKind.FETCH_FAILED) == kind }.sumOf { it.urls }) }
    }

    fun updateDerivativeBacklog(images: Long) = derivativeBacklog.set(images)

    private fun gauge(
        name: String,
        tags: Tags
    ): AtomicLong {
        val holder = AtomicLong(0)
        registry.gauge(name, tags, holder) { it.get().toDouble() }
        return holder
    }

    private fun counter(
        name: String,
        tagKey: String,
        tagValue: String
    ): Counter = registry.counter(name, tagKey, tagValue)

    /**
     * The four states a referenced image URL can be in.
     *
     * **Disjoint, and together every URL the site references**, which is what makes them stackable.
     * `withheld` is a takedown rather than outstanding work: that URL is never fetched again, so
     * counting it as pending would show a backlog that can never drain.
     */
    enum class UrlState(
        val tag: String
    ) {
        /** A live row holding a content hash — the bytes are in the bucket. */
        CACHED("cached"),

        /** Tried and refused, and inside its cooldown. The `reason` tag says why, and `failure_reason` on the row holds the text. */
        FAILED("failed"),

        /** No row, or a row that has neither succeeded nor failed. This is the backfill's queue. */
        PENDING("pending"),

        /** Tombstoned by a venue takedown (`SCRAPING_POSITION.md` §5). */
        WITHHELD("withheld")
    }

    /** What one URL did on a fetch pass, mirroring [CacheOutcome]'s three fields. */
    enum class FetchOutcome(
        val tag: String
    ) {
        FETCHED("fetched"),

        /** The venue answered 304. A working fetch, not a no-op. */
        UNCHANGED("unchanged"),

        /**
         * The URL was refused, or the bucket would not take the bytes.
         *
         * **No `reason` tag**: a bucket that would not take the bytes is not an [ImageFailureKind], and
         * leaves no row. The `images.urls` gauge splits the refused URLs by cause.
         */
        FAILED("failed")
    }

    /** What one derivative pass produced. Named for the tag values, not for [DerivativeOutcome]'s fields. */
    enum class DerivativeOutcomeTag(
        val tag: String
    ) {
        /** One variant file written to the bucket and recorded. */
        WRITTEN("written"),

        /** imgproxy declined the render, or the store declined the bytes. */
        REFUSED("refused")
    }

    /** What a sweep counts, on both the candidate gauge and the deletion counter. */
    enum class SweepKind(
        val tag: String
    ) {
        /** `cached_image` rows nothing points at any more. */
        ROWS("rows"),

        /** Objects belonging to those rows. Only ever deleted, never a candidate on its own. */
        OBJECTS("objects"),

        /** Objects in the bucket that no live row claims — the listing's answer. */
        STRAYS("strays")
    }

    companion object {
        /**
         * `images.urls{state,reason}` — the backfill seen from the database.
         *
         * **Not `images.urls.total`.** `_total` is Prometheus' reserved counter suffix and Micrometer
         * strips it silently, which is how `db.events.total` became `db_events` and broke every rule
         * written against the documented name (PLATFORM_SETUP.md §7).
         */
        const val URLS = "images.urls"

        /** `images.derivatives.backlog` — stored images still short of their variants. */
        private const val DERIVATIVE_BACKLOG = "images.derivatives.backlog"

        /** `images.sweep.candidates{kind}` — what the last sweep would delete, deleting or not. */
        private const val SWEEP_CANDIDATES = "images.sweep.candidates"

        private const val FETCH = "images.fetch"
        private const val DERIVATIVES = "images.derivatives"
        private const val SWEEP_DELETED = "images.sweep.deleted"

        const val TAG_STATE = "state"
        const val TAG_REASON = "reason"
        const val TAG_OUTCOME = "outcome"
        const val TAG_KIND = "kind"

        /** The `reason` of every state but `failed`. */
        private const val NO_REASON = "none"
    }
}
