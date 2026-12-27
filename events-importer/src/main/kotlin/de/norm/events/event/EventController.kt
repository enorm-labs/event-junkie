package de.norm.events.event

import de.norm.events.common.PageResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.format.annotation.DateTimeFormat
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
import java.time.LocalDate

/**
 * Admin REST controller for managing events.
 *
 * Events are the core entity linking venues, artists, and promoters.
 * Create and update operations accept artist/promoter IDs and manage
 * the join-table associations transactionally.
 */
@RestController
@RequestMapping("/api/admin/events")
@Tag(name = "Admin: Events", description = "Admin CRUD endpoints for managing events")
class EventController(
    private val eventService: EventService,
    private val eventPinService: EventPinService,
    private val eventPatchService: EventPatchService,
    private val eventTimetableService: EventTimetableService,
    private val descriptionLanguageBackfill: DescriptionLanguageBackfillService
) {
    /**
     * Lists events with pagination, optionally narrowed to a venue, a date, an artist, a title, a first date, a
     * festival and the current picks (#347, #3005, #3269, #3273, #3064). Returns a [List] instead of a `Flow` because
     * batch loading artist/promoter/genre tag associations requires all events in memory
     * to avoid N+1 queries (4 queries per page regardless of event count).
     */
    @GetMapping
    @Suppress("LongParameterList") // One request parameter per filter, each documented in the OpenAPI listing.
    @Operation(
        summary = "List events with pagination; `venueId`, `date`, `artistId`, `q`, `from`, `festivalId` and `featured` narrow the list, alone or together"
    )
    suspend fun findAll(
        @ParameterObject
        @PageableDefault(size = 20, sort = ["eventDate"]) pageable: Pageable,
        @Parameter(
            description = "Database ID of a venue. An unknown ID gives an empty page, not a 404. Omit it to list every venue.",
            example = "1"
        )
        @RequestParam(required = false) venueId: Long?,
        @Parameter(
            description =
                "ISO date (`yyyy-MM-dd`) the event's `eventDate` must equal. An event over midnight matches the date it starts on. " +
                    "Omit it to list every date.",
            example = "2026-10-10"
        )
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate?,
        @Parameter(
            description =
                "Database ID of an artist: only the events that bill it. An unknown ID gives an empty page, not a 404. " +
                    "Omit it to list every event.",
            example = "7"
        )
        @RequestParam(required = false) artistId: Long?,
        @Parameter(
            description =
                "A part of the title, in any case. `%` and `_` match only themselves. Blank or omitted lists every title.",
            example = "open stage"
        )
        @RequestParam(required = false) q: String?,
        @Parameter(
            description =
                "ISO date (`yyyy-MM-dd`): only events whose `eventDate` is on or after it. An event over midnight counts on the date " +
                    "it starts on. Omit it to list past events too.",
            example = "2026-10-14"
        )
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @Parameter(
            description = "Database ID of a festival: only the events linked to it. An unknown ID gives an empty page, not a 404.",
            example = "1"
        )
        @RequestParam(required = false) festivalId: Long?,
        @Parameter(
            description =
                "`true`: only the current picks, the events whose `featuredUntil` is still ahead. A passed or null `featuredUntil` is no pick. " +
                    "`false` or omitted lists every event.",
            example = "true"
        )
        @RequestParam(defaultValue = "false") featured: Boolean
    ): PageResponse<EventResponse> =
        eventService.findAll(
            pageable,
            EventListFilter(venueId = venueId, date = date, artistId = artistId, title = q, from = from, festivalId = festivalId, featured = featured)
        )

    @GetMapping("/{id}")
    @Operation(summary = "Get a single event by ID")
    suspend fun findById(
        @Parameter(description = "Database ID of the event.", example = "1")
        @PathVariable id: Long
    ): EventResponse = eventService.findById(id)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new event")
    suspend fun create(
        @Valid @RequestBody request: EventRequest
    ): EventResponse = eventService.create(request)

    /** Changes only the fields sent, and pins each one whose value changes, as a PUT does (#3995). */
    @PatchMapping("/{id}")
    @Operation(summary = "Change some fields of an event, pinning each one the edit changes")
    suspend fun patch(
        @Parameter(description = "Database ID of the event.", example = "1")
        @PathVariable id: Long,
        @Valid @RequestBody patch: EventPatchRequest,
        @Parameter(description = "Answer what the write would return, pins included, and store nothing (#7511)", example = "true")
        @RequestParam(defaultValue = "false") dryRun: Boolean
    ): EventResponse = eventPatchService.patch(id, patch, dryRun)

    /** Replaces the event. Each field whose value changes is pinned, and the importer keeps it (ADR-042). */
    @PutMapping("/{id}")
    @Operation(summary = "Update an existing event, pinning each field the edit changes")
    suspend fun update(
        @Parameter(description = "Database ID of the event.", example = "1")
        @PathVariable id: Long,
        @Valid @RequestBody request: EventRequest
    ): EventResponse = eventService.update(id, request)

    /** Sets the lineup's set times from Berlin clock times, and pins `lineup` when one changes. */
    @PutMapping("/{id}/timetable")
    @Operation(summary = "Set the set times of an event's lineup, pinning the lineup when a time changes")
    suspend fun replaceTimetable(
        @Parameter(description = "Database ID of the event.", example = "1")
        @PathVariable id: Long,
        @Valid @RequestBody request: TimetableRequest
    ): EventResponse = eventTimetableService.replace(id, request)

    /**
     * Replays language detection over stored descriptions that carry no language.
     *
     * A one-off for the rows that predate detection (#470). Every import classifies what it writes,
     * so this endpoint finds nothing on a database that has imported since.
     */
    @PostMapping("/detect-languages")
    @Operation(summary = "Classify the language of stored descriptions that carry none")
    suspend fun detectLanguages(): DescriptionLanguageBackfill = descriptionLanguageBackfill.classifyStoredDescriptions()

    /**
     * Removes the pin a hand edit set on one field (ADR-042). The next import that reads the event's
     * page writes the source's value; a one-page source whose page is unchanged answers 304 until
     * `?force=true`.
     */
    @DeleteMapping("/{id}/pins/{field}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a pin, so the next import writes the source's value of that field")
    suspend fun unpin(
        @Parameter(description = "Database ID of the event.", example = "1")
        @PathVariable id: Long,
        @Parameter(description = "The pinned field, as `pinnedFields` names it.", example = "title")
        @PathVariable field: String
    ) {
        eventPinService.unpin(id, field)
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete an event by ID")
    suspend fun delete(
        @Parameter(description = "Database ID of the event.", example = "1")
        @PathVariable id: Long
    ) {
        eventService.delete(id)
    }
}
