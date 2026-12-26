package de.norm.events.enrichment

import de.norm.events.artist.ArtistDiscogsRepository
import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.artist.MusicBrainzRejectionStore
import de.norm.events.musicbrainz.MusicBrainzClient
import de.norm.events.musicbrainz.MusicBrainzMatcher
import de.norm.events.musicbrainz.MusicBrainzProperties
import de.norm.events.musicbrainz.MusicBrainzUnavailableException
import de.norm.events.musicbrainz.MusicBrainzVerdict
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import kotlin.time.TimeMark

/**
 * Finds the MusicBrainz artist of a NONE row through its EXACT Discogs match (#7420, ADR-031).
 *
 * The name search misses an act that MusicBrainz lists under another spelling: a Japanese or a Hebrew primary name, a
 * joined one. Many MusicBrainz artists link their Discogs page, so `GET url?resource=<page>` names them. This runs after
 * the Discogs lookup on the [ArtistLookupSweep][de.norm.events.importing.ArtistLookupSweep]'s tick.
 *
 * - **One artist links the page**: [MusicBrainzMatcher.decideByLink] reads its names, which takes one more request.
 *   EXACT when a name agrees, AMBIGUOUS for review when none does, because a Discogs match is wrong now and then (#2054).
 *   An MBID the row rejected leaves it NONE; one that another row holds makes it AMBIGUOUS.
 * - **None, or several**: the row stays NONE.
 *
 * Every outcome stores the verdict, and its `musicbrainz_checked_at` ends the row's place in the queue until a new
 * Discogs verdict.
 */
@Service
class MusicBrainzDiscogsLinkService(
    private val discogsRepository: ArtistDiscogsRepository,
    private val artistRepository: ArtistRepository,
    private val client: MusicBrainzClient,
    private val rejectionStore: MusicBrainzRejectionStore,
    private val properties: MusicBrainzProperties,
    private val metrics: EnrichmentMetrics
) {
    private val logger = KotlinLogging.logger {}

    /** Looks up the rows this tick owes, at most [MusicBrainzProperties.discogsLinkMaxPerRun]; [LookupPass.OFF] when MusicBrainz is off. */
    suspend fun sweep(deadline: TimeMark = LookupPass.noDeadline()): LookupPass {
        if (!properties.enabled) return LookupPass.OFF
        val rows = discogsRepository.findOwedMusicBrainzLookupByDiscogsLink(properties.discogsLinkMaxPerRun).toList()
        return LookupPass.drain("MusicBrainz lookup by Discogs link", rows, deadline) { artist ->
            try {
                lookup(artist)
                LookupPass.Row.Stored
            } catch (e: MusicBrainzUnavailableException) {
                metrics.recordMusicBrainzByDiscogsLink(STATE_ERROR)
                LookupPass.Row.Failed(e)
            }
        }
    }

    private suspend fun lookup(artist: ArtistEntity) {
        val id = artist.requiredId()
        val page = discogsArtistPage(artist.discogsUrl)
        val linked = page?.let { client.artistsLinkedTo(it) }.orEmpty()
        val candidate = linked.singleOrNull()?.let { client.candidate(it) }
        val verdict = candidate?.let { unlessTaken(id, MusicBrainzMatcher.decideByLink(artist.name, it)) } ?: MusicBrainzVerdict.NONE
        if (verdict.match != MusicBrainzMatch.NONE) {
            logger.info { "Artist $id '${artist.name}' is ${verdict.match} by its Discogs page $page: MusicBrainz ${candidate?.id} '${candidate?.name}'" }
        }
        metrics.recordMusicBrainzByDiscogsLink(verdict.match.name.lowercase())
        artistRepository.storeMusicBrainzVerdict(id, verdict.match.name, verdict.musicbrainzId)
    }

    /** An MBID the row rejected stays out, NONE; one another row holds goes to review, AMBIGUOUS. */
    private suspend fun unlessTaken(
        id: Long,
        verdict: MusicBrainzVerdict
    ): MusicBrainzVerdict {
        val mbid = verdict.musicbrainzId ?: return verdict
        if (mbid in rejectionStore.rejectedIds(id)) return MusicBrainzVerdict.NONE
        val holder = rejectionStore.holderOf(mbid, id) ?: return verdict
        logger.info { "Artist $id links MusicBrainz $mbid by Discogs, which artist $holder already holds; stored AMBIGUOUS for review" }
        return MusicBrainzVerdict.AMBIGUOUS
    }

    companion object {
        private const val STATE_ERROR = "error"
        private val DISCOGS_ARTIST = Regex("^https?://(?:www\\.)?discogs\\.com/(?:[a-z]{2}/)?artist/(\\d+)")

        /**
         * The page as MusicBrainz stores it, `https://www.discogs.com/artist/<id>`. The stored link carries the name after
         * the id (`/artist/4286040-LCAO`), which MusicBrainz does not. Null for a link that is not an artist page.
         */
        fun discogsArtistPage(url: String?): String? = url?.let { DISCOGS_ARTIST.find(it) }?.let { "https://www.discogs.com/artist/${it.groupValues[1]}" }
    }
}
