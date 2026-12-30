package de.norm.events.venue

import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.Id
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * R2DBC entity mapped to the `venue` table.
 *
 * Kept separate from the core [Venue] domain class so that `events-core` remains
 * free of Spring Data annotations. Conversion functions [toDomain] and [fromDomain]
 * bridge the two representations.
 */
@Table("venue")
data class VenueEntity(
    @Id val id: Long? = null,
    val name: String,
    val slug: String,
    val address: String? = null,
    val city: String = "Berlin",
    val postalCode: String? = null,
    val district: String? = null,
    val latitude: BigDecimal? = null,
    val longitude: BigDecimal? = null,
    val websiteUrl: String? = null,
    val instagramUrl: String? = null,
    val facebookUrl: String? = null,
    val imageUrl: String? = null,
    val imageAttribution: String? = null,
    val imageLicenceId: String? = null,
    val imageSourceUrl: String? = null,
    val description: String? = null,
    val descriptionLanguage: String? = null,
    val descriptionAlt: String? = null,
    val descriptionAltLanguage: String? = null,
    val venueTypes: List<String> = emptyList(),
    val capacity: Int? = null,
    val sizeClass: String? = null,
    val programmeFamilies: List<String> = emptyList(),
    val programmeEventTypes: List<String> = emptyList(),
    val programmeUrl: String? = null,
    val reviewedAt: Instant? = null,
    val programmeCheckedAt: Instant? = null,
    val closedOn: LocalDate? = null,
    @CreatedDate val createdAt: Instant? = null,
    @LastModifiedDate val updatedAt: Instant? = null
) {
    fun toDomain(): Venue =
        Venue(
            id = id,
            name = name,
            slug = slug,
            address = address,
            city = city,
            postalCode = postalCode,
            district = district,
            latitude = latitude,
            longitude = longitude,
            websiteUrl = websiteUrl,
            instagramUrl = instagramUrl,
            facebookUrl = facebookUrl,
            imageUrl = imageUrl,
            imageAttribution = imageAttribution,
            imageLicenceId = imageLicenceId,
            imageSourceUrl = imageSourceUrl,
            description = description,
            descriptionLanguage = descriptionLanguage,
            descriptionAlt = descriptionAlt,
            descriptionAltLanguage = descriptionAltLanguage,
            venueTypes = venueTypes,
            capacity = capacity,
            sizeClass = sizeClass,
            programmeFamilies = programmeFamilies,
            programmeEventTypes = programmeEventTypes,
            programmeUrl = programmeUrl,
            reviewedAt = reviewedAt,
            programmeCheckedAt = programmeCheckedAt,
            closedOn = closedOn,
            createdAt = createdAt,
            updatedAt = updatedAt
        )

    companion object {
        fun fromDomain(venue: Venue): VenueEntity =
            VenueEntity(
                id = venue.id,
                name = venue.name,
                slug = venue.slug,
                address = venue.address,
                city = venue.city,
                postalCode = venue.postalCode,
                district = venue.district,
                latitude = venue.latitude,
                longitude = venue.longitude,
                websiteUrl = venue.websiteUrl,
                instagramUrl = venue.instagramUrl,
                facebookUrl = venue.facebookUrl,
                imageUrl = venue.imageUrl,
                imageAttribution = venue.imageAttribution,
                imageLicenceId = venue.imageLicenceId,
                imageSourceUrl = venue.imageSourceUrl,
                description = venue.description,
                descriptionLanguage = venue.descriptionLanguage,
                descriptionAlt = venue.descriptionAlt,
                descriptionAltLanguage = venue.descriptionAltLanguage,
                venueTypes = venue.venueTypes,
                capacity = venue.capacity,
                sizeClass = venue.sizeClass,
                programmeFamilies = venue.programmeFamilies,
                programmeEventTypes = venue.programmeEventTypes,
                programmeUrl = venue.programmeUrl,
                reviewedAt = venue.reviewedAt,
                programmeCheckedAt = venue.programmeCheckedAt,
                closedOn = venue.closedOn,
                createdAt = venue.createdAt,
                updatedAt = venue.updatedAt
            )
    }
}
