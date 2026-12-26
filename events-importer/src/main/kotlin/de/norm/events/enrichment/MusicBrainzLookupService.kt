package de.norm.events.enrichment

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.artist.MusicBrainzRejectionStore
import de.norm.events.musicbrainz.MusicBrainzClient
import de.norm.events.musicbrainz.MusicBrainzMatcher
import de.norm.events.musicbrainz.MusicBrainzProperties
import de.norm.events.musicbrainz.MusicBrainzUnavailableException
import de.norm.events.musicbrainz.MusicBrainzVerdict
import de.norm.events.scraper.isStatusWord
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.filter
import org.springframework.stereotype.Service
import java.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Looks every artist an import billed up in MusicBrainz, and stores the verdict (ADR-031, step B).
 *
 * **Runs on [ArtistLookupSweep][de.norm.events.importing.ArtistLookupSweep]'s tick, never inside an import** (#2051): a verdict is derived,
 * losing one costs a retry, and a service that is slow or down must not fail a scrape or hold a
 * source in `RUNNING`. MusicBrainz not answering is a counter and the next tick's problem.
 *
 * **Every tick also drains the backfill.** The rows imports touched since the last tick come first;
 * the slice is then filled up to [MusicBrainzProperties.maxPerRun] with the oldest rows nobody has
 * looked at, then the NONE and AMBIGUOUS rows older than [MusicBrainzProperties.recheckAfter],
 * because MusicBrainz grows (#7400). An EXACT row is never looked up again by name. The tick is the
 * only caller and never overlaps itself, so no lock guards the slice (#1604), and it sets the pass a
 * deadline, so a MusicBrainz brownout cannot hold it for hours (#2896).
 *
 * **A status word is never matched** (#5569): `WIRD` or `Abgesagt` is a notice billed as an act, so it is stored
 * AMBIGUOUS without a search. AMBIGUOUS keeps it out of the enrichment, which reads EXACT, and out of the Discogs
 * sweep, which reads NONE, so it gets no links either.
 *
 * **An MBID another row holds is never stored again** (#6549): an act split off a namesake by name would otherwise
 * match the namesake's MBID and copy its picture back. The row is stored AMBIGUOUS, so `/musicbrainz-review` shows it,
 * and the older row keeps the MBID. A person can still set it by hand.
 *
 * **A row MusicBrainz did not answer for waits before it is asked again** (#5766): one tick, then twice as long after
 * each further failure, up to six hours, and a stored verdict ends the wait. See [LookupBackoff]. Only the first failure
 * counts as `error`; each later one counts as `retry` until a verdict is stored, so `ej-musicbrainz-failing` reads the
 * share of artists that failed, not of tries (#7327).
 *
 * **Nothing but the three columns is written.** The name is never rewritten from a verdict, and
 * the head pass — the part before ` - ` or `: ` of a name MusicBrainz did not know — is a log line
 * and a counter for #1145 to read, not a row.
 */
@Service
class MusicBrainzLookupService(
    private val artistRepository: ArtistRepository,
    private val client: MusicBrainzClient,
    private val rejectionStore: MusicBrainzRejectionStore,
    private val properties: MusicBrainzProperties,
    private val metrics: EnrichmentMetrics,
    timeSource: TimeSource = TimeSource.Monotonic
) {
    private val logger = KotlinLogging.logger {}
    private val backoff = LookupBackoff(timeSource)

    /**
     * Looks up what this tick owes: the touched rows without a current verdict, then the backfill.
     *
     * @return what the tick owed and stored, or [LookupPass.OFF] when the lookup is disabled. A
     *   MusicBrainz outage shows as fewer stored than owed, never as an exception.
     */
    suspend fun sweep(
        touchedArtistIds: Set<Long>,
        deadline: TimeMark = LookupPass.noDeadline()
    ): LookupPass {
        if (!properties.enabled) return LookupPass.OFF
        val staleSeconds = properties.recheckAfter.seconds
        val candidates =
            artistCandidateSlice(
                touchedArtistIds,
                limit = properties.maxPerRun,
                touchedRows = { ids -> artistRepository.findNeedingMusicBrainzLookup(ids, staleSeconds).filter { backoff.isDue(it.requiredId()) } },
                backfillRows = { room ->
                    artistRepository.findMusicBrainzLookupBackfill(staleSeconds, room + backoff.waiting).filter { backoff.isDue(it.requiredId()) }
                }
            )
        return LookupPass.drain("MusicBrainz lookup", candidates, deadline) { artist ->
            try {
                lookup(artist)
                backoff.succeeded(artist.requiredId())
                LookupPass.Row.Stored
            } catch (e: MusicBrainzUnavailableException) {
                metrics.recordMusicBrainzLookup(if (backoff.isWaiting(artist.requiredId())) STATE_RETRY else STATE_ERROR)
                val wait = backoff.failed(artist.requiredId())
                logger.info { "MusicBrainz lookup of artist ${artist.requiredId()} '${artist.name}' waits $wait before its next try" }
                LookupPass.Row.Failed(e)
            }
        }
    }

    private suspend fun lookup(artist: ArtistEntity) {
        val id = artist.requiredId()
        val verdict =
            if (isStatusWord(artist.name)) {
                logger.info { "Artist $id '${artist.name}' is a status word, not an act; stored AMBIGUOUS without a search" }
                MusicBrainzVerdict.AMBIGUOUS
            } else {
                val decided = MusicBrainzMatcher.decide(artist.name, client.search(artist.name), rejectionStore.rejectedIds(id))
                unlessHeldElsewhere(id, unlessTieBrokenOnRecheck(artist, decided))
            }
        metrics.recordMusicBrainzLookup(verdict.match.name.lowercase())
        artistRepository.storeMusicBrainzVerdict(id, verdict.match.name, verdict.musicbrainzId)
        if (verdict.match == MusicBrainzMatch.NONE) reportHead(artist.name)
    }

    /**
     * A recheck keeps its stored NONE or AMBIGUOUS verdict when only the `country = DE` tie-break would make it EXACT.
     * Such a recheck mostly finds a German namesake MusicBrainz gained since, not the act (#7400).
     */
    private fun unlessTieBrokenOnRecheck(
        artist: ArtistEntity,
        verdict: MusicBrainzVerdict
    ): MusicBrainzVerdict {
        val checkedAt = artist.musicbrainzCheckedAt
        val stored = MusicBrainzMatch.valueOf(artist.musicbrainzMatch)
        val recheck = stored in RECHECKED && checkedAt != null && checkedAt < Instant.now().minus(properties.recheckAfter)
        if (!recheck || !verdict.byTieBreak) return verdict
        logger.info { "Recheck of artist ${artist.id} '${artist.name}' matches ${verdict.musicbrainzId} by country=DE only; kept $stored" }
        return MusicBrainzVerdict(stored)
    }

    private suspend fun unlessHeldElsewhere(
        id: Long,
        verdict: MusicBrainzVerdict
    ): MusicBrainzVerdict {
        val mbid = verdict.musicbrainzId?.takeIf { verdict.match == MusicBrainzMatch.EXACT } ?: return verdict
        val holder = rejectionStore.holderOf(mbid, id) ?: return verdict
        logger.info { "Artist $id matches MusicBrainz $mbid, which artist $holder already holds; stored AMBIGUOUS for review" }
        return MusicBrainzVerdict.AMBIGUOUS
    }

    /**
     * The head pass of ADR-031: reported, counted, and not stored in this step. It runs after the
     * verdict is stored and swallows its own outage, so a burst here costs a log line, never a row.
     */
    private suspend fun reportHead(name: String) {
        val head = MusicBrainzMatcher.headOf(name) ?: return
        val candidates =
            try {
                client.search(head)
            } catch (e: MusicBrainzUnavailableException) {
                metrics.recordMusicBrainzHead(STATE_ERROR)
                logger.info(e) { "Head '$head' of '$name' not looked up" }
                return
            }
        val verdict = MusicBrainzMatcher.decide(head, candidates)
        metrics.recordMusicBrainzHead(verdict.match.name.lowercase())
        logger.info { "Head '$head' of '$name' is ${verdict.match} in MusicBrainz${verdict.musicbrainzId?.let { " ($it)" }.orEmpty()}" }
    }

    private companion object {
        const val STATE_ERROR = "error"
        const val STATE_RETRY = "retry"
        val RECHECKED = setOf(MusicBrainzMatch.NONE, MusicBrainzMatch.AMBIGUOUS)
    }
}
