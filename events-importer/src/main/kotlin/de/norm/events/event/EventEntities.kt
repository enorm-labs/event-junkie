package de.norm.events.event

import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.Id
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** `description_alt_origin` of a second language the venue wrote itself, not a machine (ADR-026 rule 2). */
const val PUBLISHER_ORIGIN = "PUBLISHER"

/**
 * R2DBC entity mapped to the `event` table.
 *
 * Stores only the event's own columns (including `venue_id` and optional
 * `event_source_id` as FKs). Artist and promoter associations are managed
 * through separate join-table entities.
 */
@Table("event")
data class EventEntity(
    @Id val id: Long? = null,
    val venueId: Long,
    /** The room the whole event is in, as the venue names it. A lineup split across rooms uses `stage` instead (#316). */
    val room: String? = null,
    /** FK to [de.norm.events.importing.EventSourceEntity] that imported this event, or null for manually created events. */
    val eventSourceId: Long? = null,
    val title: String,
    val subtitle: String? = null,
    val description: String? = null,
    /** `de` or `en`, detected from [description] at import. Null when the text is too short or mixes both (ADR-026). */
    val descriptionLanguage: String? = null,
    val descriptionLanguageConfidence: BigDecimal? = null,
    /** The description in the other locale, when the publisher wrote one or a grant allowed a translation. */
    val descriptionAlt: String? = null,
    val descriptionAltLanguage: String? = null,
    /** `PUBLISHER` or `MACHINE`. A machine translation is labelled on the page and is never the record. */
    val descriptionAltOrigin: String? = null,
    val descriptionAltEngine: String? = null,
    /** SHA-256 of the [description] the alt text was made from. A changed original invalidates it. */
    val descriptionAltSourceHash: String? = null,
    /** SHA-256 of the [description] the engine last refused to translate. That text is not sent again until it changes (#2714). */
    val descriptionAltRefusedHash: String? = null,
    /** True when the source had a description and its licence kept it out (#2130); the text itself is never stored. */
    val descriptionWithheld: Boolean = false,
    val eventType: String = EventType.CONCERT.name,
    /** True when [eventType] is the scraper's default, so a comedian headliner may retype it (#2314). */
    val typeIsFallback: Boolean = false,
    /** [EventType] names the event is besides [eventType], set by an operator (#6753) or by the source (#6982). The type filter matches either. */
    val extraEventTypes: List<String> = emptyList(),
    /** ISO 639-1 codes of what is said on stage, where the source states it; never derived from [descriptionLanguage] (#2523). */
    val spokenLanguages: List<String>? = null,
    /** ISO 639-1 code of a screening's subtitles: `de` for OmU. */
    val subtitleLanguage: String? = null,
    val status: String = EventStatus.SCHEDULED.name,
    /** Where a `RELOCATED` event moved to, as the venue's note names it; null when the note names nothing (#1551). */
    val relocatedTo: String? = null,
    /**
     * The new date of a moved show — of house, of date, or both — as the venue's note states it: a `RELOCATED` or `POSTPONED`
     * row. Null when the note names none (#3613, #4334).
     */
    val relocatedOn: LocalDate? = null,
    val slug: String,
    val eventDate: LocalDate,
    val doorsTime: LocalTime? = null,
    val startTime: LocalTime? = null,
    /** The end, only when the venue states one (ADR-029). `endTime` never without `endDate`. */
    val endDate: LocalDate? = null,
    val endTime: LocalTime? = null,
    val imageUrl: String? = null,
    /** True when the source had an image and its licence kept it out (#2130). */
    val imageWithheld: Boolean = false,
    val sourceUrl: String? = null,
    /** The page the line-up was taken from when that is not [sourceUrl], shown as its credit (ADR-036). */
    val lineupSourceUrl: String? = null,
    val sourceId: String,
    val ticketUrl: String? = null,
    val facebookEventUrl: String? = null,
    val genre: String? = null,
    val pricePresale: BigDecimal? = null,
    val priceBoxOffice: BigDecimal? = null,
    val priceCurrency: String = "EUR",
    val priceNote: String? = null,
    val soldOut: Boolean = false,
    val free: Boolean = false,
    /** The fields an operator fixed by hand, by their [PinnedField.key]. The importer keeps each one (ADR-042). */
    val pinnedFields: List<String> = emptyList(),
    /** SHA-256 of what the event page shows, by [EventContentStamp]. Null until the first import after V116. */
    val contentHash: String? = null,
    /** When [contentHash] last changed: the sitemap's `lastmod` (#2768). Unlike [updatedAt], an unchanged re-import keeps it. */
    val contentChangedAt: Instant? = null,
    /** Until when an operator features the event on the events list (#1262); null when not. An import keeps it. */
    val featuredUntil: Instant? = null,
    /** The festival an operator linked the event to (#3273); null when none. An import keeps it. */
    val festivalId: Long? = null,
    /** The festival the importer read off the page, for a title that does not name it (#7416); the linker matches it too. */
    val festivalHint: String? = null,
    @CreatedDate val createdAt: Instant? = null,
    @LastModifiedDate val updatedAt: Instant? = null
) {
    fun requiredId(): Long = requireNotNull(id) { "Persisted event must have an ID" }
}

/**
 * R2DBC entity mapped to the `event_artist` join table.
 *
 * Uses a surrogate auto-generated `id` column so that Spring Data R2DBC
 * correctly detects new entities (id = null → INSERT). A unique constraint
 * on (event_id, artist_id) preserves the logical composite key.
 */
@Table("event_artist")
data class EventArtistEntity(
    @Id val id: Long? = null,
    val eventId: Long,
    val artistId: Long,
    val role: String = ArtistRole.HEADLINER.name,
    val billingOrder: Int = 0,
    /** The room or floor the act plays (e.g. "Panorama Bar") when the lineup is split across rooms. A whole event's room is [EventEntity.room] (#316). */
    val stage: String? = null,
    /** The name was read off the event title (#1145); see `ScrapedArtist.titleDerived`. */
    val titleDerived: Boolean = false,
    /** When the act's set starts, where the venue publishes a running order (#2002). */
    val setStart: Instant? = null,
    /** When the act's set ends, where the venue publishes one. */
    val setEnd: Instant? = null,
    /** The slot the act shares with the acts of the same number, from 1; null for an act that plays alone (#5745). */
    val slot: Int? = null,
    /** How the acts of [slot] share their set, a [SlotJoin] name; null where [slot] is (#5751). */
    val slotJoin: String? = null
)

/**
 * R2DBC entity mapped to the `event_promoter` join table.
 *
 * Uses a surrogate auto-generated `id` column so that Spring Data R2DBC
 * correctly detects new entities (id = null → INSERT). A unique constraint
 * on (event_id, promoter_id) preserves the logical composite key.
 */
@Table("event_promoter")
data class EventPromoterEntity(
    @Id val id: Long? = null,
    val eventId: Long,
    val promoterId: Long
)
