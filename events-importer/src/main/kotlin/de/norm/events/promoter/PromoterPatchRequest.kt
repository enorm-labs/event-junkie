package de.norm.events.promoter

import de.norm.events.common.orStored
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.util.Optional

/**
 * Body of `PATCH /api/admin/promoters/{id}`: only the fields sent change (#7765).
 *
 * Each field is an [Optional]: absent keeps, an explicit JSON `null` arrives as [Optional.empty] and clears. There is no
 * `name`, so a rename is a 400: it changes the slug, and the next import creates the old row again unless
 * [PromoterNormalizer] maps the credit, so a rename stays a migration. `reviewedAt` stays as stored, because the review stamps it.
 */
@Schema(description = "The fields of a promoter to change. A field left out keeps its stored value")
data class PromoterPatchRequest(
    @Schema(type = "string", nullable = true)
    val websiteUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val instagramUrl: Optional<String>? = null,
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
    @Schema(type = "string", nullable = true, description = "A `PromoterKind` slug, such as `collective`; `null` clears it")
    val kind: Optional<PromoterKind>? = null,
    @Schema(description = "Field name to the value a GET returned; a stored value that differs is a 409 and writes nothing")
    val expect: Map<String, JsonNode?>? = null
) {
    /** The full PUT body this patch makes of [stored]. */
    fun mergedOnto(stored: PromoterResponse): PromoterRequest =
        PromoterRequest(
            name = stored.name,
            websiteUrl = websiteUrl.orStored(stored.websiteUrl),
            instagramUrl = instagramUrl.orStored(stored.instagramUrl),
            imageUrl = imageUrl.orStored(stored.imageUrl),
            imageAttribution = imageAttribution.orStored(stored.imageAttribution),
            imageLicenceId = imageLicenceId.orStored(stored.imageLicenceId),
            imageSourceUrl = imageSourceUrl.orStored(stored.imageSourceUrl),
            description = description.orStored(stored.description),
            descriptionLanguage = descriptionLanguage.orStored(stored.descriptionLanguage),
            descriptionAlt = descriptionAlt.orStored(stored.descriptionAlt),
            descriptionAltLanguage = descriptionAltLanguage.orStored(stored.descriptionAltLanguage),
            kind = kind.orStored(PromoterKind.fromSlug(stored.kind)),
            reviewedAt = stored.reviewedAt
        )
}
