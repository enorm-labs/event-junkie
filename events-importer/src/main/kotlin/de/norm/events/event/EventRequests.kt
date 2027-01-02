package de.norm.events.event

import com.fasterxml.jackson.annotation.JsonInclude
import de.norm.events.common.URL_MAX_LENGTH
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import org.springframework.web.server.ServerWebInputException
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Optional

/**
 * An http or https link whose host is not empty (#4288). Anything may follow the host, because an imported
 * ticket link can carry a space in its path and a PATCH re-validates the stored value.
 */
private const val LINK_WITH_HOST = "^https?://[^\\s/?#].*$"

/** The longest description a hand edit may set. The import has no limit. */
internal const val DESCRIPTION_MAX_LENGTH = 10_000

@Schema(description = "Request body for creating or updating an event")
data class EventRequest(
    @field:NotNull(message = "Venue ID must not be null")
    @Schema(description = "Database ID of the venue where this event takes place", example = "42", requiredMode = Schema.RequiredMode.REQUIRED)
    val venueId: Long,
    @field:NotBlank(message = "Event title must not be blank")
    @field:Size(max = 255, message = "Event title must not exceed 255 characters")
    @Schema(description = "Main headline or name of the event", example = "THE ADICTS", requiredMode = Schema.RequiredMode.REQUIRED)
    val title: String,
    @field:Size(max = 500, message = "Subtitle must not exceed 500 characters")
    @Schema(description = "Secondary line, often a tour name or support acts", example = "Adios Amigos Tour 2026 + Support: MAID OF ACE")
    val subtitle: String? = null,
    /** No `@Size`: [requireDescriptionFits] checks the length, because only the service knows the stored text (#6057). */
    @Schema(
        description = "Longer description or artist biography. On an update, the stored text passes unchanged whatever its length",
        maxLength = DESCRIPTION_MAX_LENGTH
    )
    val description: String? = null,
    @Schema(description = "Kind of event", example = "CONCERT")
    val eventType: EventType = EventType.CONCERT,
    @Schema(description = "Scheduling status of the event", example = "SCHEDULED")
    val status: EventStatus = EventStatus.SCHEDULED,
    @field:NotNull(message = "Event date must not be null")
    @Schema(description = "Calendar date of the event", example = "2026-06-12", requiredMode = Schema.RequiredMode.REQUIRED)
    val eventDate: LocalDate,
    @Schema(description = "Time when doors open to the public", example = "19:00")
    val doorsTime: LocalTime? = null,
    @Schema(description = "Time when the show/performance starts", example = "20:00")
    val startTime: LocalTime? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Image URL must not exceed 2048 characters")
    @Schema(description = "URL of the event's poster or flyer image", example = "https://example.com/adicts-poster.jpg")
    val imageUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Source URL must not exceed 2048 characters")
    @Schema(description = "Original URL on the source venue's website", example = "https://www.astra-berlin.de/events/2026-06-12-the-adicts")
    val sourceUrl: String? = null,
    @field:NotBlank(message = "Source ID must not be blank")
    @field:Size(max = 255, message = "Source ID must not exceed 255 characters")
    @Schema(
        description = "Unique identifier from the import source for idempotent upserts",
        example = "astra:2026-06-12-the-adicts",
        requiredMode = Schema.RequiredMode.REQUIRED
    )
    val sourceId: String,
    @field:Size(max = URL_MAX_LENGTH, message = "Ticket URL must not exceed 2048 characters")
    @field:Pattern(regexp = LINK_WITH_HOST, message = "Ticket URL must be an http or https URL with a host")
    @Schema(description = "URL to the external ticket shop", example = "https://www.eventim.de/event/...")
    val ticketUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Facebook event URL must not exceed 2048 characters")
    @field:Pattern(regexp = LINK_WITH_HOST, message = "Facebook event URL must be an http or https URL with a host")
    @Schema(description = "Direct link to the Facebook event page", example = "https://fb.me/e/60JFqXAUr")
    val facebookEventUrl: String? = null,
    @field:Size(max = 255, message = "Genre must not exceed 255 characters")
    @Schema(description = "Music genre or style tag", example = "Punk")
    val genre: String? = null,
    @Schema(description = "Presale ticket price (Vorverkauf)", example = "38.00")
    val pricePresale: BigDecimal? = null,
    @Schema(description = "Box office ticket price (Abendkasse)", example = "45.00")
    val priceBoxOffice: BigDecimal? = null,
    @field:Size(max = 10, message = "Currency code must not exceed 10 characters")
    @Schema(description = "ISO 4217 currency code for prices", example = "EUR")
    val priceCurrency: String = "EUR",
    @field:Size(max = 500, message = "Price note must not exceed 500 characters")
    @Schema(description = "Free-form pricing note for non-standard pricing", example = "donation 2-5€")
    val priceNote: String? = null,
    @Schema(description = "Whether all tickets for this event are sold out", example = "false")
    val soldOut: Boolean = false,
    @Schema(description = "Whether the event is free to attend (free entry)", example = "false")
    val free: Boolean = false,
    @Schema(description = "Artists performing at this event with their role and billing position")
    val artists: List<@Valid EventArtistRequest> = emptyList(),
    @Schema(description = "Database IDs of promoters associated with this event", example = "[3, 7]")
    val promoterIds: List<Long> = emptyList(),
    /**
     * A curated pick for the events list until this moment (#1262); an import never sets it. The
     * outer null means the body left the field out, so an update keeps the stored pick. An explicit
     * JSON `null` arrives as [Optional.empty] and clears it.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
        description =
            "Feature the event on the events list until this moment. On an update, leaving the field out keeps the " +
                "current pick, and null clears it",
        type = "string",
        format = "date-time",
        nullable = true,
        example = "2026-10-12T22:00:00Z"
    )
    val featuredUntil: Optional<Instant>? = null,
    /**
     * The festival the event belongs to (#3273); an import never sets it. Left out, an update keeps the
     * stored link; an explicit JSON `null` arrives as [Optional.empty] and clears it.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
        description =
            "Database ID of the festival the event belongs to. On an update, leaving the field out keeps the current " +
                "festival, and null clears it. An unknown ID is a 404",
        types = ["integer", "null"],
        format = "int64",
        example = "1"
    )
    val festivalId: Optional<Long>? = null,
    /**
     * Where a `RELOCATED` or `POSTPONED` show went (ADR-030). Left out, an update keeps the stored
     * destination; an explicit JSON `null` clears it. Changing the status to one that is not a move clears it.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
        description =
            "The house a RELOCATED or POSTPONED show moved to. On an update, leaving the field out keeps the current " +
                "value, and null clears it. A value on any other status is a 400, and changing to such a status clears it",
        type = "string",
        nullable = true,
        example = "Huxleys Neue Welt"
    )
    val relocatedTo: Optional<String>? = null,
    /** The new date of a show that moved, under the same rules as [relocatedTo]. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
        description =
            "The date a RELOCATED or POSTPONED show moved to. On an update, leaving the field out keeps the current " +
                "value, and null clears it. A value on any other status is a 400",
        type = "string",
        format = "date",
        nullable = true,
        example = "2027-03-12"
    )
    val relocatedOn: Optional<LocalDate>? = null,
    /**
     * The last day of a run, such as a Christmas market (#4972). Left out, an update keeps the stored end while it is not
     * before [eventDate]; an explicit JSON `null` clears it. A day before [eventDate] is a 400.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
        description =
            "The last day of an event that runs over several days. On an update, leaving the field out keeps the current " +
                "value, and null clears it. A day before eventDate is a 400",
        type = "string",
        format = "date",
        nullable = true,
        example = "2026-12-31"
    )
    val endDate: Optional<LocalDate>? = null,
    /**
     * The time the event ends (#7550), on [endDate]. Left out, an update keeps the stored end time; an explicit JSON `null`
     * clears it. A value with no end day sets [endDate] to [eventDate], and an end before the start, or else the doors, on
     * that day to the next day.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
        description =
            "The time the event ends, on endDate. On an update, leaving the field out keeps the current value, and null " +
                "clears it. With no endDate, the end is on eventDate, or on the next day when it is before startTime, " +
                "or before doorsTime when there is no startTime",
        type = "string",
        format = "time",
        nullable = true,
        example = "01:00"
    )
    val endTime: Optional<LocalTime>? = null,
    /**
     * What is said on stage or on screen (#6707), as [SpokenLanguage] codes. Left out, an update keeps the stored languages,
     * which the importer reads from the listing; an empty list clears them. An unknown code is a 400.
     */
    @Schema(
        description =
            "The languages spoken on stage or on screen, as ISO 639-1 codes: de, en, fr, es, it, tr, ru or pl. On an update, " +
                "leaving the field out keeps the current languages, and an empty list clears them. An unknown code is a 400",
        example = "[\"ru\"]"
    )
    val spokenLanguages: List<String>? = null,
    /** The types the event is besides [eventType] (#6753). Left out, an update keeps the stored ones; an empty list clears them. */
    @Schema(
        description =
            "The event types the event is besides eventType, such as COMEDY on a SHOW. On an update, leaving the field out keeps " +
                "the current ones, and an empty list clears them. eventType itself and a repeated type are dropped",
        example = "[\"COMEDY\"]"
    )
    val extraEventTypes: List<EventType>? = null
)

/**
 * The [EventRequest.extraEventTypes] as the importer stores them ([storedExtraEventTypes]), so an unchanged set pins nothing.
 * Null when the request leaves them out.
 */
internal fun EventRequest.extraEventTypeNames(): List<String>? {
    val sent = extraEventTypes ?: return null
    return storedExtraEventTypes(eventType.name, sent.map { it.name })
}

/** [names] as `event.extra_event_types` holds them: in [EventType] order, each once, and without [primary], the event's own type. */
internal fun storedExtraEventTypes(
    primary: String,
    names: Collection<String>
): List<String> = EventType.entries.map { it.name }.filter { it in names && it != primary }

/**
 * The [EventRequest.spokenLanguages] in [SpokenLanguage] order, as the importer stores them, so an unchanged set pins nothing.
 * None is null, because `event_spoken_languages_valid` refuses an empty array. An unknown code is a 400.
 */
internal fun EventRequest.spokenLanguageCodes(): List<String>? {
    val sent = spokenLanguages ?: return null
    val known = SpokenLanguage.entries.map { it.code }
    val unknown = sent.filterNot { it in known }
    if (unknown.isNotEmpty()) {
        throw ServerWebInputException("spokenLanguages: unknown code ${unknown.joinToString()}; known: ${known.joinToString()}")
    }
    return known.filter { it in sent }.ifEmpty { null }
}

/**
 * This update with the stored value of each optional field [request] leaves out: the pick (#1262), the festival link (#3273)
 * the spoken languages (#6707) and the extra types (#6753). An explicit null clears the first two, an empty list the others.
 */
internal fun EventEntity.withUnsentKeptFrom(
    request: EventRequest,
    existing: EventEntity
): EventEntity =
    copy(
        featuredUntil = if (request.featuredUntil == null) existing.featuredUntil else featuredUntil,
        festivalId = if (request.festivalId == null) existing.festivalId else festivalId,
        spokenLanguages = if (request.spokenLanguages == null) existing.spokenLanguages else spokenLanguages,
        extraEventTypes =
            if (request.extraEventTypes == null) existing.extraEventTypes.filter { it != eventType } else extraEventTypes
    )

@Schema(description = "An artist's participation in an event")
data class EventArtistRequest(
    @field:NotNull(message = "Artist ID must not be null")
    @field:Positive(message = "Artist ID must be positive")
    @Schema(description = "Database ID of the artist", example = "7", requiredMode = Schema.RequiredMode.REQUIRED)
    val artistId: Long,
    @Schema(description = "The artist's role in the event lineup", example = "HEADLINER")
    val role: ArtistRole = ArtistRole.HEADLINER,
    @Schema(description = "Position in the lineup — lower numbers appear first (0 = headliner)", example = "0")
    val billingOrder: Int = 0,
    @Schema(description = "Room / stage the artist plays (multi-room venues)", example = "Panorama Bar")
    val stage: String? = null,
    /**
     * The `b2b` slot (#5745, #6080). Left out, the act keeps its stored slot; an explicit JSON `null` arrives as [Optional.empty]
     * and clears it. [pairedSlots] clears a slot that pairs fewer than two acts or spans two stages.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(
        description =
            "The b2b slot the artist shares with the artists of the same number. On an update, leaving the field out keeps " +
                "the current slot, and null clears it. A slot with one act, or with acts on two stages, is cleared, and the " +
                "slots are numbered from 1 in billing order",
        types = ["integer", "null"],
        format = "int32",
        example = "1"
    )
    val slot: Optional<Int>? = null
)
