package de.norm.events.venue

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * A real-world place where events take place, e.g. "Astra Kulturhaus". An imported venue gets its
 * events from its own website; a venue we do not import has a [programmeUrl] instead.
 */
data class Venue(
    /** Database primary key, `null` before persistence. */
    val id: Long? = null,
    val name: String,
    /** URL-friendly identifier, derived from the name. Example: `"astra-kulturhaus"` */
    val slug: String,
    val address: String? = null,
    val city: String = "Berlin",
    val postalCode: String? = null,
    /** Berlin borough (Bezirk) as a canonical slug. Example: `"friedrichshain-kreuzberg"` */
    val district: String? = null,
    /** Geographic latitude for map display. Example: `52.507242` */
    val latitude: BigDecimal? = null,
    /** Geographic longitude for map display. Example: `13.451803` */
    val longitude: BigDecimal? = null,
    val websiteUrl: String? = null,
    /** The venue's Instagram profile, entered by a person and never fetched (#2839). */
    val instagramUrl: String? = null,
    /** The venue's Facebook page, entered by a person and never fetched (#2839). */
    val facebookUrl: String? = null,
    /** URL of the venue's logo or photo. */
    val imageUrl: String? = null,
    /** Who to credit for [imageUrl], worded as the archive publishes it. Null exactly when [imageUrl] is. */
    val imageAttribution: String? = null,
    /** SPDX identifier of the licence [imageUrl] is published under. Example: `"CC-BY-SA-4.0"` */
    val imageLicenceId: String? = null,
    /** The image's description page, which the rendered credit links to. */
    val imageSourceUrl: String? = null,
    /** Short prose description of the venue, shown on the detail page. */
    val description: String? = null,
    /** Language of [description]: `de` or `en`. */
    val descriptionLanguage: String? = null,
    /** The same description in the other language, written by hand rather than translated by a machine. */
    val descriptionAlt: String? = null,
    /** Language of [descriptionAlt]: `de` or `en`. Null exactly when [descriptionAlt] is. */
    val descriptionAltLanguage: String? = null,
    /** What kind of place this is, curated by hand, as `VenueType` slugs; one or more. Example: `["live-venue", "club"]` */
    val venueTypes: List<String> = emptyList(),
    /** How many visitors the largest room holds, as the venue publishes it; `null` where it does not. */
    val capacity: Int? = null,
    /** A [SizeClass] slug, curated by hand for a venue with no [capacity] (#7785). [SizeClass.effective] says which counts. */
    val sizeClass: String? = null,
    /**
     * `GenreFamily` slugs this venue mostly programmes, most frequent first. Derived from its events, never
     * written by hand. Strings, like [district], because the venue module depends on no other.
     */
    val programmeFamilies: List<String> = emptyList(),
    /** `EventType` names this venue hosts, most frequent first, derived like [programmeFamilies]. Example: `"CONCERT"` */
    val programmeEventTypes: List<String> = emptyList(),
    /** Where a visitor finds the programme of a venue we do not import; never fetched. `null` for an imported venue. */
    val programmeUrl: String? = null,
    /** When a person last confirmed the address, coordinates and opening. `null` when nobody has. Never set by an import. */
    val reviewedAt: Instant? = null,
    /** When a person last read [programmeUrl] to enter new events by hand (#2993). `null` when nobody has. Never set by an import. */
    val programmeCheckedAt: Instant? = null,
    /** The last day the venue was open, when it closed for good (ADR-046). `null` while it is open. Never set by an import. */
    val closedOn: LocalDate? = null,
    /** Set by the database. */
    val createdAt: Instant? = null,
    /** Set by the database. */
    val updatedAt: Instant? = null
) {
    fun requiredId(): Long = requireNotNull(id) { "Persisted venue must have an ID" }
}
