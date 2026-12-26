package de.norm.events.enrichment

import de.norm.events.account.WatchCounts
import de.norm.events.artist.ArtistService
import de.norm.events.musicbrainz.CandidateNameMatch
import de.norm.events.musicbrainz.MusicBrainzCandidate
import de.norm.events.musicbrainz.MusicBrainzClient
import de.norm.events.musicbrainz.MusicBrainzMatcher
import de.norm.events.musicbrainz.MusicBrainzUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The MusicBrainz candidates for one artist's name, for a person who decides an AMBIGUOUS verdict (#2946).
 *
 * The importer asks MusicBrainz through [MusicBrainzClient], so the request keeps the client's pace,
 * retries and `User-Agent`, and the browser never calls MusicBrainz. Nothing is stored: the choice
 * goes back through `PUT /api/admin/artists/{id}/musicbrainz-id`. Every request is one search on a
 * queue the sweep shares, so a reply can wait behind a running sweep.
 *
 * A candidate visitors watch carries their count, and comes first among the equal names (#5214): it is likely the act they
 * wait for. [WatchCounts] answers counts only, never which account watches.
 *
 * A row with a Discogs page also gets the artists that link that page, first and marked [MusicBrainzCandidateResponse.linkedFromDiscogs]
 * (#7420). The name search misses such an artist when MusicBrainz spells the name another way, and the lookup by Discogs
 * link sends exactly these rows to review. One request more for such a row, and one per linked artist the search did not return.
 */
@RestController
@RequestMapping("/api/admin/artists")
@Tag(name = "Admin: Artists", description = "Admin CRUD endpoints for managing artists")
class MusicBrainzCandidateController(
    private val artistService: ArtistService,
    private val client: MusicBrainzClient,
    private val watchCounts: WatchCounts
) {
    private val logger = KotlinLogging.logger {}

    @GetMapping("/{id}/musicbrainz-candidates")
    @Operation(
        summary = "The MusicBrainz artists the search returns for the artist's name, those whose name is equal first",
        description = "Calls MusicBrainz at its rate limit; 503 when MusicBrainz does not answer."
    )
    suspend fun candidates(
        @Parameter(description = "Database ID of the artist.", example = "1")
        @PathVariable id: Long
    ): List<MusicBrainzCandidateResponse> {
        val artist = artistService.findById(id)
        val name = artist.name
        val searched = client.search(name)
        val linked =
            MusicBrainzDiscogsLinkService
                .discogsArtistPage(artist.discogsUrl)
                ?.let { client.artistsLinkedTo(it) }
                .orEmpty()
                .take(MAX_LINKED)
        val unsearched = linked.filter { mbid -> searched.none { it.id == mbid } }.mapNotNull { client.candidate(it) }
        val found = searched + unsearched
        val watched = watchCounts.byMbid(found.map { it.id })
        return found
            .map { MusicBrainzCandidateResponse.of(it, MusicBrainzMatcher.nameMatch(name, it), watched[it.id] ?: 0, it.id in linked) }
            .sortedWith(compareBy({ !it.linkedFromDiscogs }, { it.nameMatch.ordinal }, { -it.watchers }))
    }

    private companion object {
        /** A Discogs page that more artists link is rare; a few are enough to show, and each costs a request. */
        const val MAX_LINKED = 3
    }

    /** MusicBrainz did not answer, after the client's retries: its outage, not the request's fault. */
    @ExceptionHandler(MusicBrainzUnavailableException::class)
    fun handleUnavailable(ex: MusicBrainzUnavailableException): ProblemDetail {
        logger.warn(ex) { "MusicBrainz candidates unavailable" }
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "MusicBrainz did not answer. Try again in a minute.")
    }
}

/**
 * One MusicBrainz candidate as the review shows it.
 *
 * A person's `life-span` is a birth date, which the privacy notice promises not to hold, so the
 * dates are passed on for an ensemble only, as [ArtistEnrichment] reads them. Tags are the
 * CC BY-NC-SA half and are never requested (ADR-031).
 */
@Schema(description = "A MusicBrainz artist the search returned for an artist's name")
data class MusicBrainzCandidateResponse(
    @Schema(description = "MusicBrainz artist id (MBID)", example = "06e3bce0-c612-4a5f-b095-9ffed1e4a656")
    val musicbrainzId: String,
    @Schema(description = "The primary name on MusicBrainz", example = "Accept")
    val name: String,
    @Schema(description = "Which of the candidate's names equals the artist's after folding case and accents", example = "NAME")
    val nameMatch: CandidateNameMatch,
    @Schema(description = "`Person`, `Group`, `Orchestra`, `Choir`, `Character` or `Other`; null when MusicBrainz has not typed it", example = "Group")
    val type: String?,
    @Schema(description = "MusicBrainz's note that tells namesakes apart", example = "German heavy metal band")
    val disambiguation: String?,
    @Schema(description = "ISO 3166-1 code of the country the artist is from", example = "DE")
    val country: String?,
    @Schema(description = "The area the artist is most associated with", example = "Solingen")
    val area: String?,
    @Schema(description = "When the ensemble formed, MusicBrainz's partial date; always null for a person", example = "1976")
    val founded: String?,
    @Schema(description = "When the ensemble dissolved; always null for a person", example = "1989")
    val dissolved: String?,
    @Schema(description = "The candidate's page on musicbrainz.org", example = "https://musicbrainz.org/artist/06e3bce0-c612-4a5f-b095-9ffed1e4a656")
    val url: String,
    @Schema(description = "How many visitors watch this MBID before it has an artist row (#5214); 0 when nobody does", example = "2")
    val watchers: Int = 0,
    @Schema(description = "Whether this MusicBrainz artist links the artist's Discogs page (#7420)", example = "false")
    val linkedFromDiscogs: Boolean = false
) {
    companion object {
        private const val PERSON = "Person"

        fun of(
            candidate: MusicBrainzCandidate,
            nameMatch: CandidateNameMatch,
            watchers: Int = 0,
            linkedFromDiscogs: Boolean = false
        ): MusicBrainzCandidateResponse {
            val lifeSpan = candidate.lifeSpan.takeIf { candidate.type != null && candidate.type != PERSON }
            return MusicBrainzCandidateResponse(
                musicbrainzId = candidate.id,
                name = candidate.name,
                nameMatch = nameMatch,
                type = candidate.type,
                disambiguation = candidate.disambiguation?.takeIf { it.isNotBlank() },
                country = candidate.country,
                area = candidate.area?.name,
                founded = lifeSpan?.begin?.takeIf { it.isNotBlank() },
                dissolved = lifeSpan?.end?.takeIf { it.isNotBlank() },
                url = "https://musicbrainz.org/artist/${candidate.id}",
                watchers = watchers,
                linkedFromDiscogs = linkedFromDiscogs
            )
        }
    }
}
