package de.norm.events.artist

import de.norm.events.common.PageResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ServerWebInputException

@RestController
@RequestMapping("/api/admin/artists")
@Tag(name = "Admin: Artists", description = "Admin CRUD endpoints for managing artists")
class ArtistController(
    private val artistService: ArtistService,
    private val artistPatchService: ArtistPatchService,
    private val rejectionService: MusicBrainzRejectionService
) {
    @GetMapping
    @Operation(
        summary =
            "List all artists with pagination; `name` narrows to the names that contain it, ignoring case, `exactName` to " +
                "the name itself, `musicbrainzMatch` to one verdict and `upcomingWithinDays` to the artists billed soon"
    )
    suspend fun findAll(
        @ParameterObject
        @PageableDefault(size = 20, sort = ["name"]) pageable: Pageable,
        @Parameter(description = "Part of the name, any letter case. Omit it to list all.", example = "adicts")
        @RequestParam(required = false) name: String?,
        @Parameter(description = "Only the artists with this MusicBrainz verdict. Omit it for every verdict.", example = "AMBIGUOUS")
        @RequestParam(required = false) musicbrainzMatch: MusicBrainzMatch?,
        @Parameter(
            description =
                "Only the artists billed on an event from today to this many days ahead, Berlin time, from 0 to " +
                    "${ArtistService.MAX_UPCOMING_DAYS}. A festival counts on each of its days; a cancelled or postponed " +
                    "event does not count. Omit it for every artist.",
            example = "14"
        )
        @RequestParam(required = false) upcomingWithinDays: Int?,
        @Parameter(description = "The whole name, letter case included. Not together with `name`.", example = "The Adicts")
        @RequestParam(required = false) exactName: String?
    ): PageResponse<ArtistResponse> {
        if (name != null && exactName != null) throw ServerWebInputException("Send name or exactName, not both")
        if (upcomingWithinDays != null && upcomingWithinDays !in 0..ArtistService.MAX_UPCOMING_DAYS) {
            throw ServerWebInputException("upcomingWithinDays must be from 0 to ${ArtistService.MAX_UPCOMING_DAYS}")
        }
        return artistService.findAll(pageable, name, musicbrainzMatch, upcomingWithinDays, exactName)
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a single artist by ID")
    suspend fun findById(
        @Parameter(description = "Database ID of the artist.", example = "1")
        @PathVariable id: Long
    ): ArtistResponse = artistService.findById(id)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new artist")
    suspend fun create(
        @Valid @RequestBody request: ArtistRequest,
        @Parameter(description = HOMONYM_DESCRIPTION, example = "true")
        @RequestParam(defaultValue = "false") homonym: Boolean
    ): ArtistResponse = artistService.create(request, homonym)

    /** Replaces the artist. A changed name is pinned, and the MusicBrainz enrichment keeps it (ADR-042). */
    @PutMapping("/{id}")
    @Operation(summary = "Update an existing artist, pinning the name when the edit changes it")
    suspend fun update(
        @Parameter(description = "Database ID of the artist.", example = "1")
        @PathVariable id: Long,
        @Valid @RequestBody request: ArtistRequest,
        @Parameter(description = HOMONYM_DESCRIPTION, example = "true")
        @RequestParam(defaultValue = "false") homonym: Boolean
    ): ArtistResponse = artistService.update(id, request, homonym)

    /** Changes only the fields sent, as a PUT of the merged artist would: a changed name is pinned (#7507). */
    @PatchMapping("/{id}")
    @Operation(summary = "Change some fields of an artist, pinning the name when the edit changes it")
    suspend fun patch(
        @Parameter(description = "Database ID of the artist.", example = "1")
        @PathVariable id: Long,
        @Valid @RequestBody patch: ArtistPatchRequest,
        @Parameter(description = "Answer what the write would return, pins included, and store nothing (#7511)", example = "true")
        @RequestParam(defaultValue = "false") dryRun: Boolean,
        @Parameter(description = HOMONYM_DESCRIPTION, example = "true")
        @RequestParam(defaultValue = "false") homonym: Boolean
    ): ArtistResponse = artistPatchService.patch(id, patch, dryRun, homonym)

    /**
     * Stores a MusicBrainz id a person chose as the EXACT match, and changes no other field (#2946).
     * [update] replaces every field, so a body with the id alone would clear the rest.
     */
    @PutMapping("/{id}/musicbrainz-id")
    @Operation(summary = "Store a MusicBrainz id as the artist's EXACT match, leaving every other field as it is")
    suspend fun setMusicBrainzId(
        @Parameter(description = "Database ID of the artist.", example = "1")
        @PathVariable id: Long,
        @Valid @RequestBody request: MusicBrainzIdRequest
    ): ArtistResponse = artistService.setMusicBrainzId(id, requireNotNull(request.musicbrainzId))

    /**
     * Rejects a wrong EXACT MusicBrainz match: the lookup never picks that MBID for this row again, and what the
     * enrichment copied from it is cleared. The row is AMBIGUOUS afterwards, in the review queue.
     */
    @DeleteMapping("/{id}/musicbrainz-id")
    @Operation(summary = "Reject the artist's EXACT MusicBrainz match, clear what it filled, and never pick that MBID again")
    suspend fun rejectMusicBrainzMatch(
        @Parameter(description = "Database ID of the artist.", example = "1")
        @PathVariable id: Long
    ): ArtistResponse = rejectionService.reject(id)

    /**
     * Removes the pin a hand edit set on the name (ADR-042). The next enrichment reads the row again
     * and, on an EXACT match, writes MusicBrainz's letter case.
     */
    @DeleteMapping("/{id}/pins/name")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove the name's pin, so the next MusicBrainz enrichment may change its letter case")
    suspend fun unpinName(
        @Parameter(description = "Database ID of the artist.", example = "1")
        @PathVariable id: Long
    ) {
        artistService.unpinName(id)
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete an artist by ID")
    suspend fun delete(
        @Parameter(description = "Database ID of the artist.", example = "1")
        @PathVariable id: Long
    ) {
        artistService.delete(id)
    }

    private companion object {
        const val HOMONYM_DESCRIPTION =
            "Allow a name another artist already holds: this one gets the first free numbered slug, `romero-2`. Without it a taken " +
                "slug is a 409. The import still sends the bare name to the plain slug (#8000)."
    }
}
