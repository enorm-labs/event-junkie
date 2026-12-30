package de.norm.events.venue

import java.math.BigDecimal

object VenueRequestFixtures {
    fun astra(
        name: String = "Astra Kulturhaus",
        address: String? = "Revaler Str. 99",
        city: String = "Berlin",
        postalCode: String? = "10245",
        district: District? = District.FRIEDRICHSHAIN,
        latitude: BigDecimal? = null,
        longitude: BigDecimal? = null,
        websiteUrl: String? = "https://www.astra-berlin.de",
        imageUrl: String? = null,
        description: String? = "A large concert hall on the RAW-Gelände in Friedrichshain.",
        venueTypes: List<VenueType> = listOf(VenueType.LIVE_VENUE, VenueType.CLUB),
        capacity: Int? = 1500,
        sizeClass: SizeClass? = null
    ): VenueRequest =
        VenueRequest(
            name = name,
            address = address,
            city = city,
            postalCode = postalCode,
            district = district,
            latitude = latitude,
            longitude = longitude,
            websiteUrl = websiteUrl,
            imageUrl = imageUrl,
            description = description,
            venueTypes = venueTypes,
            capacity = capacity,
            sizeClass = sizeClass
        )

    fun create(
        name: String = "Test Venue",
        address: String? = null,
        city: String = "Berlin",
        postalCode: String? = null,
        district: District? = null,
        latitude: BigDecimal? = null,
        longitude: BigDecimal? = null,
        websiteUrl: String? = null,
        imageUrl: String? = null,
        description: String? = null
    ): VenueRequest =
        VenueRequest(
            name = name,
            address = address,
            city = city,
            postalCode = postalCode,
            district = district,
            latitude = latitude,
            longitude = longitude,
            websiteUrl = websiteUrl,
            imageUrl = imageUrl,
            description = description
        )
}
