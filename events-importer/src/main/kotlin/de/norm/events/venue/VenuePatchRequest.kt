package de.norm.events.venue

import de.norm.events.common.orStored
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.Optional

/**
 * Body of `PATCH /api/admin/venues/{id}`: only the fields sent change (#7507).
 *
 * `name` and `city` are plain nullables, where absent or `null` keeps the stored value, because every venue has
 * both. Every other field is an [Optional]: absent keeps, an explicit JSON `null` arrives as [Optional.empty] and clears.
 */
@Schema(description = "The fields of a venue to change. A field left out keeps its stored value")
data class VenuePatchRequest(
    val name: String? = null,
    @Schema(type = "string", nullable = true)
    val address: Optional<String>? = null,
    val city: String? = null,
    @Schema(type = "string", nullable = true)
    val postalCode: Optional<String>? = null,
    @Schema(type = "string", nullable = true, description = "District as a canonical slug, as in the PUT")
    val district: Optional<District>? = null,
    @Schema(types = ["number", "null"])
    val latitude: Optional<BigDecimal>? = null,
    @Schema(types = ["number", "null"])
    val longitude: Optional<BigDecimal>? = null,
    @Schema(type = "string", nullable = true)
    val websiteUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val instagramUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val facebookUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val imageUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val imageAttribution: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val imageLicenceId: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val imageSourceUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val description: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val descriptionLanguage: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val descriptionAlt: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val descriptionAltLanguage: Optional<String>? = null,
    @Schema(description = "Sent, it replaces the venue types; an empty list clears them")
    val venueTypes: List<VenueType>? = null,
    @Schema(types = ["integer", "null"])
    val capacity: Optional<Int>? = null,
    @Schema(type = "string", nullable = true, allowableValues = ["small", "medium", "large"])
    val sizeClass: Optional<SizeClass>? = null,
    @Schema(type = "string", nullable = true)
    val programmeUrl: Optional<String>? = null,
    @Schema(type = "string", format = "date-time", nullable = true)
    val reviewedAt: Optional<Instant>? = null,
    @Schema(type = "string", format = "date", nullable = true)
    val closedOn: Optional<LocalDate>? = null,
    @Schema(description = "Field name to the value a GET returned; a stored value that differs is a 409 and writes nothing")
    val expect: Map<String, JsonNode?>? = null
) {
    /** The full PUT body this patch makes of [stored]. The derived programme is not a request field, so it stays as stored. */
    fun mergedOnto(stored: VenueResponse): VenueRequest =
        VenueRequest(
            name = name ?: stored.name,
            address = address.orStored(stored.address),
            city = city ?: stored.city,
            postalCode = postalCode.orStored(stored.postalCode),
            district = district.orStored(stored.district?.let(District::fromValue)),
            latitude = latitude.orStored(stored.latitude),
            longitude = longitude.orStored(stored.longitude),
            websiteUrl = websiteUrl.orStored(stored.websiteUrl),
            instagramUrl = instagramUrl.orStored(stored.instagramUrl),
            facebookUrl = facebookUrl.orStored(stored.facebookUrl),
            imageUrl = imageUrl.orStored(stored.imageUrl),
            imageAttribution = imageAttribution.orStored(stored.imageAttribution),
            imageLicenceId = imageLicenceId.orStored(stored.imageLicenceId),
            imageSourceUrl = imageSourceUrl.orStored(stored.imageSourceUrl),
            description = description.orStored(stored.description),
            descriptionLanguage = descriptionLanguage.orStored(stored.descriptionLanguage),
            descriptionAlt = descriptionAlt.orStored(stored.descriptionAlt),
            descriptionAltLanguage = descriptionAltLanguage.orStored(stored.descriptionAltLanguage),
            venueTypes = venueTypes ?: stored.venueTypes.mapNotNull(VenueType::fromSlug),
            capacity = capacity.orStored(stored.capacity),
            sizeClass = sizeClass.orStored(SizeClass.fromSlug(stored.sizeClass)),
            programmeUrl = programmeUrl.orStored(stored.programmeUrl),
            reviewedAt = reviewedAt.orStored(stored.reviewedAt),
            closedOn = closedOn.orStored(stored.closedOn)
        )
}
