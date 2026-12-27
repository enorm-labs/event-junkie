package de.norm.events.artist

import de.norm.events.common.orStored
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.util.Optional

/**
 * Body of `PATCH /api/admin/artists/{id}`: only the fields sent change (#7507).
 *
 * `name` is a plain nullable, where absent or `null` keeps the stored name. Every other field is an [Optional]:
 * absent keeps, an explicit JSON `null` arrives as [Optional.empty] and clears. `musicbrainzId` is the exception
 * that is never read from the stored artist: a non-null id in the PUT stores an EXACT match, so only a sent one goes through.
 */
@Schema(description = "The fields of an artist to change. A field left out keeps its stored value")
data class ArtistPatchRequest(
    val name: String? = null,
    @Schema(type = "string", nullable = true)
    val description: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val imageUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val imageAttribution: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val imageLicenceId: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val imageSourceUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val websiteUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val facebookUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val instagramUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val youtubeUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val bandcampUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val soundcloudUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val discogsUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val wikidataUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val residentAdvisorUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val spotifyUrl: Optional<String>? = null,
    @Schema(type = "string", nullable = true)
    val deezerUrl: Optional<String>? = null,
    @Schema(description = "A MusicBrainz id to store as the EXACT match, as in the PUT. Left out, the stored verdict stays")
    val musicbrainzId: String? = null,
    @Schema(description = "Field name to the value a GET returned; a stored value that differs is a 409 and writes nothing")
    val expect: Map<String, JsonNode?>? = null
) {
    /** The full PUT body this patch makes of [stored]. */
    fun mergedOnto(stored: ArtistResponse): ArtistRequest =
        ArtistRequest(
            name = name ?: stored.name,
            description = description.orStored(stored.description),
            imageUrl = imageUrl.orStored(stored.imageUrl),
            imageAttribution = imageAttribution.orStored(stored.imageAttribution),
            imageLicenceId = imageLicenceId.orStored(stored.imageLicenceId),
            imageSourceUrl = imageSourceUrl.orStored(stored.imageSourceUrl),
            websiteUrl = websiteUrl.orStored(stored.websiteUrl),
            facebookUrl = facebookUrl.orStored(stored.facebookUrl),
            instagramUrl = instagramUrl.orStored(stored.instagramUrl),
            youtubeUrl = youtubeUrl.orStored(stored.youtubeUrl),
            bandcampUrl = bandcampUrl.orStored(stored.bandcampUrl),
            soundcloudUrl = soundcloudUrl.orStored(stored.soundcloudUrl),
            discogsUrl = discogsUrl.orStored(stored.discogsUrl),
            wikidataUrl = wikidataUrl.orStored(stored.wikidataUrl),
            residentAdvisorUrl = residentAdvisorUrl.orStored(stored.residentAdvisorUrl),
            spotifyUrl = spotifyUrl.orStored(stored.spotifyUrl),
            deezerUrl = deezerUrl.orStored(stored.deezerUrl),
            musicbrainzId = musicbrainzId
        )
}
