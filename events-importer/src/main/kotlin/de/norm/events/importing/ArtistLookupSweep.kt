package de.norm.events.importing

import de.norm.events.common.runCatchingCancellable
import de.norm.events.common.runScheduled
import de.norm.events.enrichment.DiscogsLookupService
import de.norm.events.enrichment.MusicBrainzDiscogsLinkService
import de.norm.events.enrichment.MusicBrainzEnrichmentService
import de.norm.events.enrichment.MusicBrainzLookupService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.toKotlinDuration

/**
 * Runs the artist lookups on their own tick: the MusicBrainz lookup, then its enrichment, then the
 * translation of the Wikipedia leads it stored (#1861), then the Discogs lookup (#2051) and the MusicBrainz lookup by the
 * Discogs page it found (#7420). Then the
 * Wikidata occupations, then a comedian search by name for an act without a match (ADR-063), and the
 * comedy retype they feed (ADR-039), and the Wikidata genres (ADR-060).
 *
 * **Separate from the import on purpose.** Run after each import, the three passes turned a
 * one-second scrape into minutes, concurrent imports raced for the backfill, and a rollout killed
 * them mid-pass. Here one caller drains them at the pace the APIs allow, and a rollout loses at most
 * one tick. The order stays: a verdict reached in a tick is enriched, or asked of Discogs, in it.
 *
 * **Imports hand over the artists they touched.** A new row is queued by its `UNCHECKED` verdict
 * anyway, but a renamed one only by this hand-off. The set lives in memory, so a restart loses it
 * and a renamed row waits for its next import.
 *
 * **Each pass has a time budget**, counted from its own start (#2896). A MusicBrainz brownout
 * answers some requests, so no pass stops on failures alone; the budget ends it, and the rows it
 * owes wait for the next tick. The lead translation has a short budget of its own, because its backlog drains in a few
 * ticks and then owes a lead or two. The three Wikidata reads share one budget, so four budgets, the short one and the delay stay under
 * the stale alert's hour.
 */
@Service
@Suppress("LongParameterList") // One service per pass of the tick, run in a fixed order.
class ArtistLookupSweep(
    private val musicBrainzLookupService: MusicBrainzLookupService,
    private val musicBrainzEnrichmentService: MusicBrainzEnrichmentService,
    private val leadTranslationService: ArtistLeadTranslationService,
    private val discogsLookupService: DiscogsLookupService,
    private val discogsLinkService: MusicBrainzDiscogsLinkService,
    private val artistOccupationService: ArtistOccupationService,
    private val artistComedianByNameService: ArtistComedianByNameService,
    private val artistGenreService: ArtistGenreService,
    private val performerTyping: PerformerTyping,
    private val metrics: ImporterMetrics,
    @Value($$"${app.artists.lookup-enabled:true}")
    private val enabled: Boolean = true,
    @Value($$"${app.artists.lookup-pass-budget:12m}")
    passBudget: java.time.Duration = DEFAULT_PASS_BUDGET,
    private val timeSource: TimeSource = TimeSource.Monotonic
) {
    private val passBudget: Duration = passBudget.toKotlinDuration()

    private val logger = KotlinLogging.logger {}
    private val touched: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Queues the artists an import touched for the next tick. Nothing is queued while the tick is off. */
    fun queue(artistIds: Set<Long>) {
        if (enabled) touched.addAll(artistIds)
    }

    /**
     * `fixedDelay`, so a slow tick delays the next rather than overlapping it: the passes need no lock.
     * Spring blocks a scheduler thread for the whole tick, which is why the pool has more than one.
     * The first tick waits until the first scrape has read the lookup counters at zero (#7444).
     */
    @Scheduled(
        initialDelayString = $$"${app.artists.lookup-initial-delay-millis:180000}",
        fixedDelayString = $$"${app.artists.lookup-tick-millis:300000}"
    )
    suspend fun tick() {
        if (!enabled) return
        runScheduled(logger, "Artist lookup tick failed") { sweep() }
    }

    /**
     * One tick's work. Each pass is guarded alone, so MusicBrainz being down does not stop Discogs.
     * The closing line is written on every tick, one that owed nothing included, so a quiet log
     * never stands for a stopped tick (#2059).
     */
    suspend fun sweep() {
        val ids = takeQueued()
        val lookup = pass("MusicBrainz lookup") { musicBrainzLookupService.sweep(ids, it) }
        val enrichment = pass("MusicBrainz enrichment") { musicBrainzEnrichmentService.sweep(ids, it) }
        val translated = pass("Lead translation", timeSource.markNow() + LEAD_TRANSLATION_BUDGET) { leadTranslationService.sweep(it) }
        val discogs = pass("Discogs lookup") { discogsLookupService.sweep(ids, it) }
        val byDiscogsLink = pass("MusicBrainz lookup by Discogs link") { discogsLinkService.sweep(it) }
        val wikidataDeadline = timeSource.markNow() + passBudget
        val occupations = pass("Occupation read", wikidataDeadline) { artistOccupationService.sweep(it) }
        val byName = pass("Comedian name read", wikidataDeadline) { artistComedianByNameService.sweep(it) }
        val retyped = pass("Comedy retype") { performerTyping.retypeStored() }
        val genres = pass("Genre read", wikidataDeadline) { artistGenreService.sweep(it) }
        logger.info {
            "Artist lookup tick: ${ids.size} touched · MusicBrainz $lookup · enrichment $enrichment · leads translated $translated · " +
                "Discogs $discogs · by Discogs link $byDiscogsLink · " +
                "occupations $occupations · by name $byName · retyped $retyped · genres $genres"
        }
        metrics.markArtistLookupTickSucceeded()
    }

    /** The pass's outcome, or `failed` after its `WARN`. [block] gets [deadline], by default a budget from now. */
    private suspend fun pass(
        name: String,
        deadline: TimeMark? = null,
        block: suspend (TimeMark) -> Any
    ): String =
        runCatchingCancellable { block(deadline ?: (timeSource.markNow() + passBudget)).toString() }
            .onFailure { logger.warn(it) { "$name pass failed" } }
            .getOrElse { FAILED }

    private fun takeQueued(): Set<Long> = touched.toSet().also { touched.removeAll(it) }

    private companion object {
        const val FAILED = "failed"
        val DEFAULT_PASS_BUDGET: java.time.Duration = java.time.Duration.ofMinutes(12)
        val LEAD_TRANSLATION_BUDGET = 3.minutes
    }
}
