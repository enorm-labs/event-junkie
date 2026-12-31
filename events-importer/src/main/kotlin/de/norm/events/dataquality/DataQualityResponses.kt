package de.norm.events.dataquality

import de.norm.events.importing.EventQualityFlag
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

/**
 * The report payload.
 *
 * Every metric carries **both a count and a percentage**, and neither is redundant: the percentage
 * is what a human scans down a column, and the count is what a test asserts and what a trend needs.
 * A percentage alone hides the denominator, and 40% of five events is a different finding from 40%
 * of five hundred.
 */
@Schema(description = "Per-source data-quality metrics, with an overall roll-up")
data class DataQualityReportResponse(
    @Schema(description = "When this report was computed. It is live, not cached — the numbers are as of this instant")
    val generatedAt: Instant,
    @Schema(description = "Every source's metrics summed. Not a second query: computed from the rows below")
    val overall: SourceQualityMetrics,
    @Schema(description = "One entry per import source, plus a synthetic 'manual' bucket for hand-created events")
    val perSource: List<SourceQualityMetrics>
)

/**
 * One source's numbers.
 *
 * `suspectNonArtistTitles` is the odd one out and is documented as such: it counts *distinct names*,
 * not events, because a placeholder that appears on forty events is one bad name to fix and not
 * forty. Its percentage is therefore deliberately absent — a percentage of `totalEvents` would be
 * comparing names to events.
 */
@Schema(description = "Data-quality metrics for one event source")
data class SourceQualityMetrics(
    @Schema(description = "Source slug, or 'manual' for events created through the admin API", example = "badehaus")
    val source: String,
    @Schema(description = "Events attributed to this source — the denominator for every percentage below", example = "92")
    val totalEvents: Long,
    @Schema(description = "CONCERT events with no artist linked. The headline gap", example = "72")
    val concertsWithoutArtist: Long,
    @Schema(description = "concertsWithoutArtist as a percentage of totalEvents", example = "78.3")
    val concertsWithoutArtistPct: Double,
    @Schema(description = "Events the classifier could not type", example = "4")
    val eventsTypedOther: Long,
    @Schema(description = "eventsTypedOther as a percentage of totalEvents", example = "4.3")
    val eventsTypedOtherPct: Double,
    @Schema(description = "Events with no genre", example = "31")
    val missingGenre: Long,
    @Schema(description = "missingGenre as a percentage of totalEvents", example = "33.7")
    val missingGenrePct: Double,
    @Schema(description = "Events with no promoter linked", example = "88")
    val missingPromoter: Long,
    @Schema(description = "missingPromoter as a percentage of totalEvents", example = "95.7")
    val missingPromoterPct: Double,
    @Schema(
        description =
            "Events with no price at all — neither presale nor box office, not marked free, and " +
                "carrying no free-form price note. A free event is not a missing price"
    )
    val missingPrice: Long,
    @Schema(description = "missingPrice as a percentage of totalEvents", example = "21.7")
    val missingPricePct: Double,
    @Schema(description = "Events with no start time", example = "12")
    val missingStartTime: Long,
    @Schema(description = "missingStartTime as a percentage of totalEvents", example = "13.0")
    val missingStartTimePct: Double,
    @Schema(
        description =
            "DISTINCT artist names on this source's events that the curated vocabulary says are " +
                "not artists — placeholders, role labels, support-act boilerplate. Counts names, " +
                "not events, which is why it has no percentage: one bad name on forty events is " +
                "one thing to fix"
    )
    val suspectNonArtistTitles: Long,
    @Schema(
        description =
            "Events whose source has never had its copyright position reviewed (#283). Counts " +
                "events rather than sources, because 200 unreviewed events and 2 are different " +
                "findings. Events created by hand have no source and are excluded",
        example = "1840"
    )
    val unreviewedLicence: Long,
    @Schema(description = "unreviewedLicence as a percentage of totalEvents", example = "100.0")
    val unreviewedLicencePct: Double,
    @Schema(
        description =
            "Events whose headliner was read off the title, is linked to no other event, and is " +
                "named exactly like the event (#1145) — the shape of a night stored as an act, " +
                "and of a touring act on its first Berlin date. A queue to read, not a defect count",
        example = "3"
    )
    val titleDerivedSingletons: Long,
    @Schema(
        description =
            "Events whose headliner was read off the title, is linked to no other event, and has " +
                "no MusicBrainz match (ADR-031). The denser half of the same queue",
        example = "2"
    )
    val titleDerivedUnmatched: Long,
    @Schema(
        description =
            "Events the import kept a value out of: an artist name it refused or held back, a genre " +
                "that repeats the title, a genre word that names no genre, or an event-feature cue no clear phrase settles. " +
                "The worklist entry names each value",
        example = "5"
    )
    val flaggedAtImport: Long,
    @Schema(
        description =
            "The flaggedAtImport events that lost a value, without those flagged only for review " +
                "(UNCERTAIN_PARTY_FEATURE). The regression alert judges this count (#3148)",
        example = "4"
    )
    val flaggedAtImportKeptOut: Long,
    @Schema(
        description =
            "Upcoming events that show no image because the image fetch refused the venue's. " +
                "The worklist entry names the cause",
        example = "2"
    )
    val imageRefused: Long,
    @Schema(
        description =
            "The metrics an accepted limitation of this source excuses: the venue does not publish the field (#5002). " +
                "Always empty for 'manual' and for the overall roll-up",
        example = "[\"missingPrice\", \"missingPromoter\"]"
    )
    val limitationAccepted: List<String>,
    @Schema(description = "concertsWithoutArtist, or 0 when limitationAccepted names it. On overall, the sum over the sources", example = "40")
    val concertsWithoutArtistUnexplained: Long,
    @Schema(description = "concertsWithoutArtistUnexplained as a percentage of totalEvents", example = "43.5")
    val concertsWithoutArtistUnexplainedPct: Double,
    @Schema(description = "eventsTypedOther, or 0 when limitationAccepted names it", example = "4")
    val eventsTypedOtherUnexplained: Long,
    @Schema(description = "eventsTypedOtherUnexplained as a percentage of totalEvents", example = "4.3")
    val eventsTypedOtherUnexplainedPct: Double,
    @Schema(description = "missingGenre, or 0 when limitationAccepted names it", example = "0")
    val missingGenreUnexplained: Long,
    @Schema(description = "missingGenreUnexplained as a percentage of totalEvents", example = "0.0")
    val missingGenreUnexplainedPct: Double,
    @Schema(description = "missingPromoter, or 0 when limitationAccepted names it", example = "0")
    val missingPromoterUnexplained: Long,
    @Schema(description = "missingPromoterUnexplained as a percentage of totalEvents", example = "0.0")
    val missingPromoterUnexplainedPct: Double,
    @Schema(description = "missingPrice, or 0 when limitationAccepted names it", example = "0")
    val missingPriceUnexplained: Long,
    @Schema(description = "missingPriceUnexplained as a percentage of totalEvents", example = "0.0")
    val missingPriceUnexplainedPct: Double,
    @Schema(description = "missingStartTime, or 0 when limitationAccepted names it", example = "12")
    val missingStartTimeUnexplained: Long,
    @Schema(description = "missingStartTimeUnexplained as a percentage of totalEvents", example = "13.0")
    val missingStartTimeUnexplainedPct: Double
)

/** One event failing one metric, in the shape a steward needs to decide whether to open it. */
@Schema(description = "An event failing one data-quality metric")
data class WorklistEntryResponse(
    @Schema(description = "Event id — the one to PUT /api/admin/events/{id}", example = "418")
    val id: Long,
    @Schema(description = "Event slug", example = "badehaus-die-nerven-2026-09-12")
    val slug: String,
    @Schema(description = "Event title", example = "Die Nerven")
    val title: String,
    @Schema(description = "Event date", example = "2026-09-12")
    val eventDate: LocalDate,
    @Schema(description = "Start time, if known — one of the things that may be missing", example = "20:00:00")
    val startTime: LocalTime?,
    @Schema(description = "Venue id", example = "7")
    val venueId: Long,
    @Schema(description = "Source slug, or 'manual'", example = "badehaus")
    val sourceSlug: String,
    @Schema(description = "What the latest import kept out of this event, and on imageRefused why its image was refused. Empty for most events")
    val flags: List<WorklistFlagResponse>,
    @Schema(
        description = "The md5 of the values the check flagged. Send it to POST .../worklist/dismissals. Null when the issue cannot be dismissed",
        example = "9e107d9d372bb6826bd81d3542a419d6",
        nullable = true
    )
    val fingerprint: String?
) {
    companion object {
        fun fromRow(
            row: WorklistRow,
            flags: List<EventQualityFlag>
        ): WorklistEntryResponse =
            WorklistEntryResponse(
                id = row.id,
                slug = row.slug,
                title = row.title,
                eventDate = row.eventDate,
                startTime = row.startTime,
                venueId = row.venueId,
                sourceSlug = row.sourceSlug,
                flags = flags.map { WorklistFlagResponse(kind = it.kind.name, value = it.value) } + listOfNotNull(imageFlag(row)),
                fingerprint = row.fingerprint
            )

        private fun imageFlag(row: WorklistRow): WorklistFlagResponse? =
            row.imageFailureKind?.let { WorklistFlagResponse(kind = "IMAGE_$it", value = row.imageFailureReason ?: it) }
    }
}

@Schema(description = "A value the import's sync gate kept out of the event, or the cause its image was refused")
data class WorklistFlagResponse(
    @Schema(
        description =
            "Why: SLUGLESS_ARTIST, NON_ARTIST_NAME, HELD_BACK_PROMOTER_NAME, GENRE_EQUALS_TITLE, NON_GENRE_TOKEN or UNCERTAIN_PARTY_FEATURE. " +
                "On imageRefused: IMAGE_TOO_LARGE, IMAGE_HTTP_ERROR, IMAGE_THROTTLED, IMAGE_NOT_AN_IMAGE, IMAGE_ROBOTS, IMAGE_URL_REFUSED " +
                "or IMAGE_FETCH_FAILED",
        example = "NON_ARTIST_NAME"
    )
    val kind: String,
    @Schema(
        description =
            "The value as the venue published it. For UNCERTAIN_PARTY_FEATURE, the feature slug, a colon and the cue in its words. " +
                "For a refused image, the refusal's text, such as HTTP 404",
        example = "Special Guest"
    )
    val value: String
)

/**
 * A page of the worklist.
 *
 * It carries the issue and the source it was built for. That looks redundant next to the request
 * that produced it and is not: this payload gets pasted into an issue or a message, and a list of
 * event ids with no statement of what is wrong with them is a list nobody can act on a week later.
 */
@Schema(description = "A page of events failing one data-quality metric")
data class WorklistResponse(
    @Schema(description = "The metric these events fail", example = "concertsWithoutArtist")
    val issue: String,
    @Schema(description = "The source filter that was applied, or null for all sources", example = "badehaus")
    val source: String?,
    @Schema(description = "Number of entries in this page", example = "20")
    val count: Int,
    @Schema(
        description = "Offending events the operator judged correct as they are, under the same source filter. They are not in entries",
        example = "12"
    )
    val dismissed: Long,
    @Schema(description = "The offending events")
    val entries: List<WorklistEntryResponse>
)

@Schema(description = "A worklist row to judge correct as it is")
data class WorklistDismissalRequest(
    @field:NotBlank(message = "issue is required")
    @Schema(description = "The metric, as GET /worklist names it", example = "titleDerivedSingletons", requiredMode = Schema.RequiredMode.REQUIRED)
    val issue: String?,
    @field:NotNull(message = "eventId is required")
    @Schema(example = "418", requiredMode = Schema.RequiredMode.REQUIRED)
    val eventId: Long?,
    @field:NotBlank(message = "fingerprint is required")
    @Schema(
        description = "The entry's fingerprint, as GET /worklist returned it. A value that has changed since is a 409",
        example = "9e107d9d372bb6826bd81d3542a419d6",
        requiredMode = Schema.RequiredMode.REQUIRED
    )
    val fingerprint: String?
)

@Schema(description = "A worklist row the operator judged correct as it is")
data class WorklistDismissalResponse(
    @Schema(description = "The id DELETE .../worklist/dismissals/{id} takes", example = "7")
    val id: Long,
    @Schema(example = "titleDerivedSingletons")
    val issue: String,
    @Schema(example = "418")
    val eventId: Long,
    @Schema(example = "badehaus-die-nerven-2026-09-12")
    val eventSlug: String,
    @Schema(example = "Die Nerven")
    val eventTitle: String,
    @Schema(example = "2026-09-12")
    val eventDate: LocalDate,
    @Schema(description = "Source slug, or 'manual'", example = "badehaus")
    val sourceSlug: String,
    @Schema(example = "operator")
    val dismissedBy: String,
    val dismissedAt: OffsetDateTime,
    @Schema(description = "False once a flagged value changed or the event stopped failing the check. The row is then back on the worklist")
    val active: Boolean
) {
    companion object {
        fun from(row: WorklistDismissalRow): WorklistDismissalResponse =
            WorklistDismissalResponse(
                id = row.id,
                issue = row.issue.key,
                eventId = row.eventId,
                eventSlug = row.eventSlug,
                eventTitle = row.eventTitle,
                eventDate = row.eventDate,
                sourceSlug = row.sourceSlug,
                dismissedBy = row.dismissedBy,
                dismissedAt = row.dismissedAt,
                active = row.active
            )
    }
}
