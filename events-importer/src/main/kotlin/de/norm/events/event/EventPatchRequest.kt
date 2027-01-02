package de.norm.events.event

import de.norm.events.common.orStored
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Optional

/**
 * Body of `PATCH /api/admin/events/{id}`: only the fields sent change (#3995).
 *
 * A field every event has is a plain nullable, where absent or `null` keeps the stored value. A field an
 * operator may clear is an [Optional]: absent keeps, an explicit JSON `null` arrives as [Optional.empty]
 * and clears. `sourceId` is absent on purpose, because the importer matches events on it.
 */
@Schema(description = "The fields of an event to change. A field left out keeps its stored value")
data class EventPatchRequest(
    val venueId: Long? = null,
    val title: String? = null,
    @Schema(type = "string", nullable = true)
    val subtitle: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val description: Optional<String>? = null,
    val eventType: EventType? = null,
    val status: EventStatus? = null,
    val eventDate: LocalDate? = null,
    @Schema(type = "string", format = "time", nullable = true)
    val doorsTime: Optional<LocalTime>? = null,
    @Schema(type = "string", format = "time", nullable = true)
    val startTime: Optional<LocalTime>? = null,
    @Schema(type = "string", nullable = true)
    val imageUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val sourceUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val ticketUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val facebookEventUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val genre: Optional<String>? = null,
    @Schema(types = ["number", "null"])
    val pricePresale: Optional<BigDecimal>? = null,
    @Schema(types = ["number", "null"])
    val priceBoxOffice: Optional<BigDecimal>? = null,
    val priceCurrency: String? = null,
    @Schema(type = "string", nullable = true)
    val priceNote: Optional<String>? = null,
    val soldOut: Boolean? = null,
    val free: Boolean? = null,
    @Schema(description = "Sent, it replaces the whole lineup")
    val artists: List<@Valid EventArtistRequest>? = null,
    @Schema(description = "Sent, it replaces every promoter")
    val promoterIds: List<Long>? = null,
    @Schema(type = "string", format = "date-time", nullable = true)
    val featuredUntil: Optional<Instant>? = null,
    @Schema(types = ["integer", "null"], format = "int64")
    val festivalId: Optional<Long>? = null,
    @Schema(type = "string", nullable = true)
    val relocatedTo: Optional<String>? = null,
    @Schema(type = "string", format = "date", nullable = true)
    val relocatedOn: Optional<LocalDate>? = null,
    @Schema(type = "string", format = "date", nullable = true, description = "The last day of a run; a change pins eventDate")
    val endDate: Optional<LocalDate>? = null,
    @Schema(
        type = "string",
        format = "time",
        nullable = true,
        description = "The time the event ends; a change pins endTime, and the importer can still move the date"
    )
    val endTime: Optional<LocalTime>? = null,
    @Schema(description = "Sent, it replaces the spoken languages; an empty list clears them")
    val spokenLanguages: List<String>? = null,
    @Schema(description = "Sent, it replaces the extra event types; an empty list clears them")
    val extraEventTypes: List<EventType>? = null,
    @Schema(description = "Field name to the value a GET returned; a stored value that differs is a 409 and writes nothing")
    val expect: Map<String, JsonNode?>? = null
) {
    /**
     * The full PUT body this patch makes of [stored]. The stored lineup goes back without its `b2b` slots,
     * which keeps them, so an untouched lineup pins nothing. The pick, the festival, the move, the end, the
     * spoken languages and the extra types pass through as sent, because [EventRequest] already reads a missing one as "keep".
     */
    fun mergedOnto(stored: EventResponse): EventRequest =
        EventRequest(
            venueId = venueId ?: stored.venueId,
            title = title ?: stored.title,
            subtitle = subtitle.orStored(stored.subtitle),
            description = description.orStored(stored.description),
            eventType = eventType ?: stored.eventType,
            status = status ?: stored.status,
            eventDate = eventDate ?: stored.eventDate,
            doorsTime = doorsTime.orStored(stored.doorsTime),
            startTime = startTime.orStored(stored.startTime),
            imageUrl = imageUrl.orStored(stored.imageUrl),
            sourceUrl = sourceUrl.orStored(stored.sourceUrl),
            sourceId = stored.sourceId,
            ticketUrl = ticketUrl.orStored(stored.ticketUrl),
            facebookEventUrl = facebookEventUrl.orStored(stored.facebookEventUrl),
            genre = genre.orStored(stored.genre),
            pricePresale = pricePresale.orStored(stored.pricePresale),
            priceBoxOffice = priceBoxOffice.orStored(stored.priceBoxOffice),
            priceCurrency = priceCurrency ?: stored.priceCurrency,
            priceNote = priceNote.orStored(stored.priceNote),
            soldOut = soldOut ?: stored.soldOut,
            free = free ?: stored.free,
            artists = artists ?: stored.artists.map { EventArtistRequest(it.artistId, it.role, it.billingOrder, it.stage) },
            promoterIds = promoterIds ?: stored.promoterIds,
            featuredUntil = featuredUntil,
            festivalId = festivalId,
            relocatedTo = relocatedTo,
            relocatedOn = relocatedOn,
            endDate = endDate,
            endTime = endTime,
            spokenLanguages = spokenLanguages,
            extraEventTypes = extraEventTypes
        )
}
