package de.norm.events.artist

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant

/**
 * Read-only R2DBC entity mapped to the `artist` table.
 *
 * Lean projection for the BFF's read paths. The table is owned and written by the importer.
 */
@Table("artist")
data class ArtistEntity(
    @Id val id: Long? = null,
    val name: String,
    val slug: String,
    val description: String? = null,
    val descriptionLanguage: String? = null,
    val descriptionAttribution: String? = null,
    val descriptionLicenceId: String? = null,
    val descriptionSourceUrl: String? = null,
    val descriptionAlt: String? = null,
    val descriptionAltLanguage: String? = null,
    val descriptionAltAttribution: String? = null,
    val descriptionAltLicenceId: String? = null,
    val descriptionAltSourceUrl: String? = null,
    val descriptionAltOrigin: String? = null,
    val imageUrl: String? = null,
    val imageAttribution: String? = null,
    val imageLicenceId: String? = null,
    val imageSourceUrl: String? = null,
    val websiteUrl: String? = null,
    val facebookUrl: String? = null,
    val instagramUrl: String? = null,
    val youtubeUrl: String? = null,
    val bandcampUrl: String? = null,
    val soundcloudUrl: String? = null,
    val discogsUrl: String? = null,
    val wikidataUrl: String? = null,
    val residentAdvisorUrl: String? = null,
    val spotifyUrl: String? = null,
    val deezerUrl: String? = null,
    /** [ArtistType] by name, or null until the importer read the entity (ADR-031, step C). */
    val artistType: String? = null,
    val musicbrainzId: String? = null,
    val musicbrainzMatch: String = MusicBrainzMatch.UNCHECKED.name,
    val musicbrainzCheckedAt: Instant? = null,
    /** [DiscogsMatch] by name. EXACT means the Discogs link came from Discogs itself, which asks for a credit beside it. */
    val discogsMatch: String = DiscogsMatch.UNCHECKED.name,
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null
) {
    fun requiredId(): Long = requireNotNull(id) { "Persisted artist must have an ID" }
}
