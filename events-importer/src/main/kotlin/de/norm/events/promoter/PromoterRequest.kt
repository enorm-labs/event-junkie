package de.norm.events.promoter

import de.norm.events.common.AttributableImage
import de.norm.events.common.AttributedImage
import de.norm.events.common.DESCRIPTION_MAX_LENGTH
import de.norm.events.common.IMAGE_ATTRIBUTION_DESCRIPTION
import de.norm.events.common.IMAGE_ATTRIBUTION_EXAMPLE
import de.norm.events.common.IMAGE_ATTRIBUTION_MAX_LENGTH
import de.norm.events.common.IMAGE_LICENCE_ID_DESCRIPTION
import de.norm.events.common.IMAGE_LICENCE_ID_EXAMPLE
import de.norm.events.common.IMAGE_LICENCE_ID_MAX_LENGTH
import de.norm.events.common.IMAGE_SOURCE_URL_DESCRIPTION
import de.norm.events.common.IMAGE_SOURCE_URL_EXAMPLE
import de.norm.events.common.INSTAGRAM_URL
import de.norm.events.common.URL_MAX_LENGTH
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Instant

/**
 * Request body for creating or updating a promoter.
 *
 * Only includes user-provided fields — `id`, `createdAt`, and `updatedAt`
 * are managed by the database. For updates, the `id` is taken from the path parameter.
 * Slugs are a server-side concern computed by the service layer, so they are not
 * part of the request DTO.
 */
@Schema(description = "Request body for creating or updating a promoter")
@AttributedImage
data class PromoterRequest(
    @field:NotBlank(message = "Promoter name must not be blank")
    @field:Size(max = 255, message = "Promoter name must not exceed 255 characters")
    @Schema(description = "Display name of the promoter", example = "36 Concerts", requiredMode = Schema.RequiredMode.REQUIRED)
    val name: String,
    @field:Size(max = URL_MAX_LENGTH, message = "Website URL must not exceed 2048 characters")
    @Schema(description = "URL of the promoter's website or social page", example = "https://www.facebook.com/36Concerts/")
    val websiteUrl: String? = null,
    // Pinned to the host, so a website in the Instagram field is a 400 rather than a link labelled wrong (#356).
    @field:Size(max = URL_MAX_LENGTH, message = "Instagram URL must not exceed 2048 characters")
    @field:Pattern(regexp = INSTAGRAM_URL, message = "Instagram URL must be an https://www.instagram.com/ address")
    @Schema(
        description = "URL of the promoter's Instagram profile, shown as a plain link beside the website. Entered by a person, never fetched.",
        example = "https://www.instagram.com/36concerts/"
    )
    val instagramUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Image URL must not exceed 2048 characters")
    @Schema(description = "URL of the promoter's logo image", example = "https://example.com/36-concerts-logo.jpg")
    override val imageUrl: String? = null,
    @field:Size(max = IMAGE_ATTRIBUTION_MAX_LENGTH, message = "Image attribution must not exceed 500 characters")
    @Schema(description = IMAGE_ATTRIBUTION_DESCRIPTION, example = IMAGE_ATTRIBUTION_EXAMPLE)
    override val imageAttribution: String? = null,
    @field:Size(max = IMAGE_LICENCE_ID_MAX_LENGTH, message = "Image licence identifier must not exceed 40 characters")
    @Schema(description = IMAGE_LICENCE_ID_DESCRIPTION, example = IMAGE_LICENCE_ID_EXAMPLE)
    override val imageLicenceId: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Image source URL must not exceed 2048 characters")
    @Schema(
        description = IMAGE_SOURCE_URL_DESCRIPTION,
        example = IMAGE_SOURCE_URL_EXAMPLE
    )
    override val imageSourceUrl: String? = null,
    @field:Size(max = DESCRIPTION_MAX_LENGTH, message = "Description must not exceed 4000 characters")
    @Schema(
        description = "Short prose description of the promoter, shown on the detail page",
        example = "The in-house agency of Lido, Astra and Bi Nuu, booking indie and rock in Kreuzberg since 2007."
    )
    val description: String? = null,
    @field:Pattern(regexp = "de|en", message = "Description language must be 'de' or 'en'")
    @Schema(description = "Language of `description`: `de` or `en`", example = "en")
    val descriptionLanguage: String? = null,
    @field:Size(max = DESCRIPTION_MAX_LENGTH, message = "Alternate description must not exceed 4000 characters")
    @Schema(
        description = "The same description in the other language. Hand-written, not machine-translated (ADR-027 covers event text, not this).",
        example = "Die Hausagentur von Lido, Astra und Bi Nuu, bucht seit 2007 Indie und Rock in Kreuzberg."
    )
    val descriptionAlt: String? = null,
    @field:Pattern(regexp = "de|en", message = "Alternate description language must be 'de' or 'en'")
    @Schema(description = "Language of `descriptionAlt`: `de` or `en`", example = "de")
    val descriptionAltLanguage: String? = null,
    // Typed, so an unknown kind is a 400. A PUT replaces every field: a client that leaves this out clears the kind.
    @Schema(
        description = "What the row is: a booking business, a collective, a label, a party series and so on. Null for a row nobody decided (#5080).",
        example = "collective"
    )
    val kind: PromoterKind? = null,
    @Schema(
        description =
            "When a person last reviewed this row: name as the promoter spells it, kind decided, website recorded or absent " +
                "on purpose. Null for a row nobody looked at. Set by the review, never by an import (#1336).",
        example = "2026-09-11T18:00:00Z"
    )
    val reviewedAt: Instant? = null
) : AttributableImage {
    /** Copies every field of this request onto [base] under [slug]: the one mapping `create` and `update` share (#3409). */
    fun applyTo(
        base: Promoter,
        slug: String
    ): Promoter =
        base.copy(
            name = name,
            slug = slug,
            websiteUrl = websiteUrl,
            instagramUrl = instagramUrl,
            imageUrl = imageUrl,
            imageAttribution = imageAttribution,
            imageLicenceId = imageLicenceId,
            imageSourceUrl = imageSourceUrl,
            description = description,
            descriptionLanguage = descriptionLanguage,
            descriptionAlt = descriptionAlt,
            descriptionAltLanguage = descriptionAltLanguage,
            kind = kind?.slug,
            reviewedAt = reviewedAt
        )
}
