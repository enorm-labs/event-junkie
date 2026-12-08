package de.norm.events.artist

import de.norm.events.common.AttributableImage
import de.norm.events.common.AttributedImage
import de.norm.events.common.IMAGE_ATTRIBUTION_DESCRIPTION
import de.norm.events.common.IMAGE_ATTRIBUTION_EXAMPLE
import de.norm.events.common.IMAGE_ATTRIBUTION_MAX_LENGTH
import de.norm.events.common.IMAGE_LICENCE_ID_DESCRIPTION
import de.norm.events.common.IMAGE_LICENCE_ID_EXAMPLE
import de.norm.events.common.IMAGE_LICENCE_ID_MAX_LENGTH
import de.norm.events.common.IMAGE_SOURCE_URL_DESCRIPTION
import de.norm.events.common.IMAGE_SOURCE_URL_EXAMPLE
import de.norm.events.common.URL_MAX_LENGTH
import de.norm.events.common.toNfc
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * Request body for creating or updating an artist.
 *
 * Only includes user-provided fields — `id`, `createdAt`, and `updatedAt`
 * are managed by the database. For updates, the `id` is taken from the path parameter.
 * Slugs are a server-side concern computed by the service layer, so they are not
 * part of the request DTO.
 */
@Schema(description = "Request body for creating or updating an artist")
@AttributedImage
data class ArtistRequest(
    @field:NotBlank(message = "Artist name must not be blank")
    @field:Size(max = 255, message = "Artist name must not exceed 255 characters")
    @Schema(description = "Stage name or band name", example = "The Adicts", requiredMode = Schema.RequiredMode.REQUIRED)
    val name: String,
    @field:Size(max = 10000, message = "Description must not exceed 10000 characters")
    @Schema(description = "Biography or description text", example = "Formed in Ipswich in the late 1970s…")
    val description: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Image URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's photo or band logo", example = "https://example.com/adicts.jpg")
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
    @field:Size(max = URL_MAX_LENGTH, message = "Website URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's official homepage", example = "https://theadicts.net/")
    val websiteUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Facebook URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's Facebook page", example = "https://www.facebook.com/theadicts")
    val facebookUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Instagram URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's Instagram profile", example = "https://www.instagram.com/theadictsofficial/")
    val instagramUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "YouTube URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's YouTube channel", example = "https://www.youtube.com/@theadictsofficial")
    val youtubeUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Bandcamp URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's Bandcamp page", example = "https://theadicts.bandcamp.com/")
    val bandcampUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "SoundCloud URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's SoundCloud profile", example = "https://soundcloud.com/theadicts")
    val soundcloudUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Discogs URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's Discogs page", example = "https://www.discogs.com/artist/252143")
    val discogsUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Wikidata URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's Wikidata item", example = "https://www.wikidata.org/wiki/Q1414437")
    val wikidataUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Resident Advisor URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's Resident Advisor page", example = "https://ra.co/dj/theadicts")
    val residentAdvisorUrl: String? = null,
    @field:Size(max = URL_MAX_LENGTH, message = "Spotify URL must not exceed 2048 characters")
    @Schema(description = "URL of the artist's Spotify page", example = "https://open.spotify.com/artist/5dqOB8KIVGgFxbELxDfJcz")
    val spotifyUrl: String? = null,
    @field:Pattern(regexp = MBID_PATTERN, message = "MusicBrainz id must be a lowercase UUID")
    @Schema(
        description =
            "MusicBrainz artist id (MBID), set by hand for a name MusicBrainz gives several artists. It stores an EXACT match, " +
                "which the sweep keeps; null leaves the stored verdict as it is",
        example = "06e3bce0-c612-4a5f-b095-9ffed1e4a656"
    )
    val musicbrainzId: String? = null
) : AttributableImage {
    /**
     * Copies every field of this request onto [base] under [slug]: the one mapping `create` and `update` share (#3409).
     * [musicbrainzId] is not among them, because the service stores it as a separate write. The name is composed to NFC, as
     * the import stores it (#6175).
     */
    fun applyTo(
        base: Artist,
        slug: String
    ): Artist =
        base.copy(
            name = name.toNfc(),
            slug = slug,
            description = description,
            imageUrl = imageUrl,
            imageAttribution = imageAttribution,
            imageLicenceId = imageLicenceId,
            imageSourceUrl = imageSourceUrl,
            websiteUrl = websiteUrl,
            facebookUrl = facebookUrl,
            instagramUrl = instagramUrl,
            youtubeUrl = youtubeUrl,
            bandcampUrl = bandcampUrl,
            soundcloudUrl = soundcloudUrl,
            discogsUrl = discogsUrl,
            wikidataUrl = wikidataUrl,
            residentAdvisorUrl = residentAdvisorUrl,
            spotifyUrl = spotifyUrl
        )
}

/** A MusicBrainz id as the API writes it: a lowercase UUID. */
internal const val MBID_PATTERN = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"
