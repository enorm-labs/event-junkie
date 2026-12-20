package de.norm.events.event

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Read-only R2DBC entity mapped to the `event` table; the importer owns it. Associations load via
 * the join-table entities below.
 */
@Table("event")
data class EventEntity(
    @Id val id: Long? = null,
    val venueId: Long,
    /** The room the whole event is in, as the venue names it (#316). */
    val room: String? = null,
    /**
     * The source that produced this event, or `null` where it has been deleted (`ON DELETE SET
     * NULL`). Read only for the per-source licence gate (#283).
     */
    val eventSourceId: Long? = null,
    val title: String,
    val subtitle: String? = null,
    val description: String? = null,
    /** `de` or `en` as detected by the importer, null when unknown. Written only by the importer (ADR-026). */
    val descriptionLanguage: String? = null,
    /** The description in the other locale, with its language and whether the publisher or a machine wrote it. */
    val descriptionAlt: String? = null,
    val descriptionAltLanguage: String? = null,
    val descriptionAltOrigin: String? = null,
    /** Set by the importer when the source's licence kept a description out; nothing of it is stored (#2130). */
    val descriptionWithheld: Boolean = false,
    val eventType: String = "CONCERT",
    /** `EventType` names the event is besides [eventType], set by an operator (#6753) or by the source (#6982). The type filter matches either. */
    val extraEventTypes: List<String> = emptyList(),
    /** ISO 639-1 codes of what is said on stage, where the source states it (#2523). */
    val spokenLanguages: List<String>? = null,
    /** ISO 639-1 code of a screening's subtitles. */
    val subtitleLanguage: String? = null,
    val status: String = "SCHEDULED",
    /** Where a `RELOCATED` event moved to, as the venue's note names it (#1551). */
    val relocatedTo: String? = null,
    /** The new date of a moved show — of house, of date, or both — as the venue's note states it (#3613, #4334). */
    val relocatedOn: LocalDate? = null,
    val slug: String,
    val eventDate: LocalDate,
    val doorsTime: LocalTime? = null,
    val startTime: LocalTime? = null,
    val endDate: LocalDate? = null,
    val endTime: LocalTime? = null,
    val imageUrl: String? = null,
    /** Set by the importer when the source's licence kept an image out (#2130). */
    val imageWithheld: Boolean = false,
    val sourceUrl: String? = null,
    /** The page the line-up was taken from when that is not [sourceUrl] (ADR-036). */
    val lineupSourceUrl: String? = null,
    val ticketUrl: String? = null,
    val facebookEventUrl: String? = null,
    val genre: String? = null,
    val pricePresale: BigDecimal? = null,
    val priceBoxOffice: BigDecimal? = null,
    val priceCurrency: String = "EUR",
    val priceNote: String? = null,
    val soldOut: Boolean = false,
    val free: Boolean = false,
    /** The festival an operator linked the event to (#3273), or null. */
    val festivalId: Long? = null,
    /** Until when an operator features the event (#1262), or null. */
    val featuredUntil: Instant? = null,
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null
) {
    fun requiredId(): Long = requireNotNull(id) { "Persisted event must have an ID" }
}

/**
 * Read-only R2DBC entity mapped to the `event_artist` join table.
 */
@Table("event_artist")
data class EventArtistEntity(
    @Id val id: Long? = null,
    val eventId: Long,
    val artistId: Long,
    val role: String = "HEADLINER",
    val billingOrder: Int = 0,
    /** The room or floor the act plays (e.g. "Panorama Bar") when the lineup is split across rooms. A whole event's room is [EventEntity.room] (#316). */
    val stage: String? = null,
    /** When the act's set starts, where the venue publishes a running order. */
    val setStart: Instant? = null,
    /** When the act's set ends. */
    val setEnd: Instant? = null,
    /** The slot the act shares with the acts of the same number, or null for a solo set (#5745). */
    val slot: Int? = null,
    /** How the acts of [slot] share their set, a `SlotJoin` name; null where [slot] is (#5751). */
    val slotJoin: String? = null
)

/**
 * Read-only R2DBC entity mapped to the `event_promoter` join table.
 */
@Table("event_promoter")
data class EventPromoterEntity(
    @Id val id: Long? = null,
    val eventId: Long,
    val promoterId: Long
)
