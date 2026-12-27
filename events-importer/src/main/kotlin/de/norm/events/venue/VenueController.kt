package de.norm.events.venue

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

/**
 * Admin REST controller for managing venues.
 *
 * All endpoints live under `/api/admin/venues` and use coroutine suspend
 * functions for non-blocking request handling.
 */
@RestController
@RequestMapping("/api/admin/venues")
@Tag(name = "Admin: Venues", description = "Admin CRUD endpoints for managing venues")
class VenueController(
    private val venueService: VenueService,
    private val venuePatchService: VenuePatchService
) {
    /** Lists venues with pagination and sorting. */
    @GetMapping
    @Operation(summary = "List all venues with pagination")
    suspend fun findAll(
        @ParameterObject
        @PageableDefault(size = 20, sort = ["name"]) pageable: Pageable
    ): PageResponse<VenueResponse> = venueService.findAll(pageable)

    /**
     * The open venues no event source points at, whose events a person enters by hand (#2993): never checked
     * first, then the oldest check. Each carries when its newest event was entered. A venue that holds only
     * Christmas markets and has no programme URL is left out (#5039).
     */
    @GetMapping("/manual")
    @Operation(summary = "List the open venues without an importer, the longest unchecked first")
    suspend fun findManual(): List<ManualVenueResponse> = venueService.findManual()

    /** Records that a person read the venue's programme now. Never set by an import. */
    @PutMapping("/{id}/programme-checked")
    @Operation(summary = "Mark the programme of a venue without an importer as checked now")
    suspend fun markProgrammeChecked(
        @Parameter(description = "Database ID of the venue.", example = "1")
        @PathVariable id: Long
    ): VenueResponse = venueService.markProgrammeChecked(id)

    /** Retrieves a single venue by its database ID. */
    @GetMapping("/{id}")
    @Operation(summary = "Get a single venue by ID")
    suspend fun findById(
        @Parameter(description = "Database ID of the venue.", example = "1")
        @PathVariable id: Long
    ): VenueResponse = venueService.findById(id)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new venue")
    suspend fun create(
        @Valid @RequestBody request: VenueRequest
    ): VenueResponse = venueService.create(request)

    /** Replaces an existing venue identified by [id]. */
    @PutMapping("/{id}")
    @Operation(summary = "Update an existing venue")
    suspend fun update(
        @Parameter(description = "Database ID of the venue.", example = "1")
        @PathVariable id: Long,
        @Valid @RequestBody request: VenueRequest
    ): VenueResponse = venueService.update(id, request)

    /** Changes only the fields sent, as a PUT of the merged venue would (#7507). */
    @PatchMapping("/{id}")
    @Operation(summary = "Change some fields of a venue")
    suspend fun patch(
        @Parameter(description = "Database ID of the venue.", example = "1")
        @PathVariable id: Long,
        @Valid @RequestBody patch: VenuePatchRequest,
        @Parameter(description = "Answer what the write would return, pins included, and store nothing (#7511)", example = "true")
        @RequestParam(defaultValue = "false") dryRun: Boolean
    ): VenueResponse = venuePatchService.patch(id, patch, dryRun)

    /** Deletes a venue by its database ID. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a venue by ID")
    suspend fun delete(
        @Parameter(description = "Database ID of the venue.", example = "1")
        @PathVariable id: Long
    ) {
        venueService.delete(id)
    }
}
