package de.norm.events.artist

import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.Id
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant

/**
 * R2DBC entity mapped to the `artist` table.
 *
 * Kept separate from the core [Artist] domain class so that `events-core` remains
 * free of Spring Data annotations.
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
    /** The hash of the [description] the translation engine refused, so the next tick skips it (V108's rule, #1861). */
    val descriptionAltRefusedHash: String? = null,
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
    /** [ArtistType] by name, a String for the same reason as [musicbrainzMatch]. */
    val artistType: String? = null,
    val founded: String? = null,
    val foundedIn: String? = null,
    val country: String? = null,
    val musicbrainzId: String? = null,
    /** [MusicBrainzMatch] by name; a String so R2DBC needs no converter, as `event.status` does it. */
    val musicbrainzMatch: String = MusicBrainzMatch.UNCHECKED.name,
    val musicbrainzCheckedAt: Instant? = null,
    val musicbrainzEnrichedAt: Instant? = null,
    val discogsId: Long? = null,
    /** [DiscogsMatch] by name, a String for the same reason as [musicbrainzMatch]. */
    val discogsMatch: String = DiscogsMatch.UNCHECKED.name,
    val discogsCheckedAt: Instant? = null,
    /** Whether an operator fixed [name] by hand, so the MusicBrainz enrichment keeps it (ADR-042). */
    val namePinned: Boolean = false,
    @CreatedDate val createdAt: Instant? = null,
    @LastModifiedDate val updatedAt: Instant? = null
) {
    fun requiredId(): Long = requireNotNull(id) { "Persisted artist must have an ID" }

    fun toDomain(): Artist =
        Artist(
            id = id,
            name = name,
            slug = slug,
            description = description,
            descriptionLanguage = descriptionLanguage,
            descriptionAttribution = descriptionAttribution,
            descriptionLicenceId = descriptionLicenceId,
            descriptionSourceUrl = descriptionSourceUrl,
            descriptionAlt = descriptionAlt,
            descriptionAltLanguage = descriptionAltLanguage,
            descriptionAltAttribution = descriptionAltAttribution,
            descriptionAltLicenceId = descriptionAltLicenceId,
            descriptionAltSourceUrl = descriptionAltSourceUrl,
            descriptionAltOrigin = descriptionAltOrigin,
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
            spotifyUrl = spotifyUrl,
            deezerUrl = deezerUrl,
            artistType = artistType?.let { ArtistType.valueOf(it) },
            founded = founded,
            foundedIn = foundedIn,
            country = country,
            musicbrainzId = musicbrainzId,
            musicbrainzMatch = MusicBrainzMatch.valueOf(musicbrainzMatch),
            musicbrainzCheckedAt = musicbrainzCheckedAt,
            musicbrainzEnrichedAt = musicbrainzEnrichedAt,
            discogsId = discogsId,
            discogsMatch = DiscogsMatch.valueOf(discogsMatch),
            discogsCheckedAt = discogsCheckedAt,
            namePinned = namePinned,
            createdAt = createdAt,
            updatedAt = updatedAt
        )

    companion object {
        fun fromDomain(artist: Artist): ArtistEntity =
            ArtistEntity(
                id = artist.id,
                name = artist.name,
                slug = artist.slug,
                description = artist.description,
                descriptionLanguage = artist.descriptionLanguage,
                descriptionAttribution = artist.descriptionAttribution,
                descriptionLicenceId = artist.descriptionLicenceId,
                descriptionSourceUrl = artist.descriptionSourceUrl,
                descriptionAlt = artist.descriptionAlt,
                descriptionAltLanguage = artist.descriptionAltLanguage,
                descriptionAltAttribution = artist.descriptionAltAttribution,
                descriptionAltLicenceId = artist.descriptionAltLicenceId,
                descriptionAltSourceUrl = artist.descriptionAltSourceUrl,
                descriptionAltOrigin = artist.descriptionAltOrigin,
                imageUrl = artist.imageUrl,
                imageAttribution = artist.imageAttribution,
                imageLicenceId = artist.imageLicenceId,
                imageSourceUrl = artist.imageSourceUrl,
                websiteUrl = artist.websiteUrl,
                facebookUrl = artist.facebookUrl,
                instagramUrl = artist.instagramUrl,
                youtubeUrl = artist.youtubeUrl,
                bandcampUrl = artist.bandcampUrl,
                soundcloudUrl = artist.soundcloudUrl,
                discogsUrl = artist.discogsUrl,
                wikidataUrl = artist.wikidataUrl,
                residentAdvisorUrl = artist.residentAdvisorUrl,
                spotifyUrl = artist.spotifyUrl,
                deezerUrl = artist.deezerUrl,
                artistType = artist.artistType?.name,
                founded = artist.founded,
                foundedIn = artist.foundedIn,
                country = artist.country,
                musicbrainzId = artist.musicbrainzId,
                musicbrainzMatch = artist.musicbrainzMatch.name,
                musicbrainzCheckedAt = artist.musicbrainzCheckedAt,
                musicbrainzEnrichedAt = artist.musicbrainzEnrichedAt,
                discogsId = artist.discogsId,
                discogsMatch = artist.discogsMatch.name,
                discogsCheckedAt = artist.discogsCheckedAt,
                namePinned = artist.namePinned,
                createdAt = artist.createdAt,
                updatedAt = artist.updatedAt
            )
    }
}
