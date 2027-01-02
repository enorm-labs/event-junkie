package de.norm.events.event

import de.norm.events.slug.SlugGenerator
import de.norm.events.venue.VenueEntity
import org.springframework.web.server.ServerWebInputException
import java.time.LocalDate
import java.time.LocalTime

/**
 * This update with the columns [EventRequest] does not carry taken from [existing]: the identity,
 * the audit date, the pins, and what the importer derives from the source, the licence or the translator.
 * The spoken languages are the request's; [EventService.update] keeps the stored ones when the body leaves them out.
 * The translation stays only while the description is unchanged, and the end only while it is not
 * before the new date, which `event_end_after_start` would refuse.
 */
internal fun EventEntity.keepingDerivedFrom(existing: EventEntity): EventEntity {
    val sameDescription = description == existing.description
    val endStillValid = existing.endDate?.let { !it.isBefore(eventDate) } ?: false
    return copy(
        id = existing.id,
        eventSourceId = existing.eventSourceId,
        createdAt = existing.createdAt,
        contentHash = existing.contentHash,
        contentChangedAt = existing.contentChangedAt,
        pinnedFields = existing.pinnedFields,
        room = existing.room,
        relocatedTo = existing.relocatedTo,
        relocatedOn = existing.relocatedOn,
        lineupSourceUrl = existing.lineupSourceUrl,
        festivalHint = existing.festivalHint,
        descriptionWithheld = existing.descriptionWithheld,
        subtitleLanguage = existing.subtitleLanguage,
        imageWithheld = existing.imageWithheld,
        descriptionAlt = existing.descriptionAlt.takeIf { sameDescription },
        descriptionAltLanguage = existing.descriptionAltLanguage.takeIf { sameDescription },
        descriptionAltOrigin = existing.descriptionAltOrigin.takeIf { sameDescription },
        descriptionAltEngine = existing.descriptionAltEngine.takeIf { sameDescription },
        descriptionAltSourceHash = existing.descriptionAltSourceHash.takeIf { sameDescription },
        descriptionAltRefusedHash = existing.descriptionAltRefusedHash.takeIf { sameDescription },
        endDate = existing.endDate.takeIf { endStillValid },
        endTime = existing.endTime.takeIf { endStillValid }
    )
}

/**
 * This lineup row as an [EventArtistEntity] of event [eventId], with the importer-owned columns
 * (`title_derived`, `set_start`, `set_end`, and `slot` and `slot_join` unless the request sends a slot) taken from the row of the same
 * artist in [previousLineup] (#3026). An artist listed twice there is matched on its role as well; one not
 * in it gets the column defaults.
 */
internal fun EventArtistRequest.toEventArtistEntity(
    eventId: Long,
    previousLineup: List<EventArtistEntity>
): EventArtistEntity {
    val sameArtist = previousLineup.filter { it.artistId == artistId }
    val previous = sameArtist.singleOrNull() ?: sameArtist.firstOrNull { it.role == role.name }
    return EventArtistEntity(
        eventId = eventId,
        artistId = artistId,
        role = role.name,
        billingOrder = billingOrder,
        stage = stage,
        titleDerived = previous?.titleDerived ?: false,
        setStart = previous?.setStart,
        setEnd = previous?.setEnd,
        slot = if (slot == null) previous?.slot else slot.orElse(null),
        // A slot the request names keeps its stored join only where it is the stored slot; [pairedSlots] makes the rest `B2B`.
        slotJoin = previous?.slotJoin.takeIf { slot == null || slot.orElse(null) == previous?.slot }
    )
}

/** The slug of this event at [venue]. The venue slug keeps "Open Decks" at two venues on one date apart. */
internal fun EventRequest.slugAt(venue: VenueEntity): String = SlugGenerator.slugify("$eventDate-${venue.slug}-$title")

/**
 * Maps an [EventRequest] and pre-computed [slug] onto a new [EventEntity]: the one request-to-
 * entity mapping, shared by [EventService.create] and [EventService.update]. Monetary values
 * are normalized to scale 2 here.
 */
internal fun EventRequest.toEventEntity(slug: String): EventEntity {
    val detected = DescriptionLanguage.classify(description)
    return EventEntity(
        venueId = venueId,
        title = title,
        subtitle = subtitle,
        description = description,
        // Detected here as well as in the scraper path, so a hand-created event is marked the same way.
        descriptionLanguage = detected?.language?.code,
        descriptionLanguageConfidence = detected?.confidence,
        eventType = eventType.name,
        status = status.name,
        slug = slug,
        eventDate = eventDate,
        doorsTime = doorsTime,
        startTime = startTime,
        imageUrl = imageUrl,
        sourceUrl = sourceUrl,
        sourceId = sourceId,
        ticketUrl = ticketUrl,
        facebookEventUrl = facebookEventUrl,
        genre = genre,
        pricePresale = pricePresale?.normalizeMoneyScale(),
        priceBoxOffice = priceBoxOffice?.normalizeMoneyScale(),
        priceCurrency = priceCurrency,
        priceNote = priceNote,
        soldOut = soldOut,
        free = free,
        featuredUntil = featuredUntil?.orElse(null),
        festivalId = festivalId?.orElse(null),
        spokenLanguages = spokenLanguageCodes(),
        extraEventTypes = extraEventTypeNames().orEmpty()
    ).withRelocationFrom(this)
}

/** The statuses whose row may name where the show went (ADR-030). */
private val MOVED_STATUSES = setOf(EventStatus.RELOCATED, EventStatus.POSTPONED)

/** A destination or a new date on a show that did not move is a 400, not a silent drop. */
internal fun EventRequest.requireRelocationFitsStatus() {
    if (status !in MOVED_STATUSES && (relocatedTo?.isPresent == true || relocatedOn?.isPresent == true)) {
        throw ServerWebInputException("relocatedTo and relocatedOn need status RELOCATED or POSTPONED, not $status")
    }
}

/**
 * A description over [DESCRIPTION_MAX_LENGTH] characters is a 400, unless it is the [stored] one. An imported text can be
 * longer, and an edit of another field sends it back (#6057).
 */
internal fun EventRequest.requireDescriptionFits(stored: String? = null) {
    val text = description ?: return
    if (text.length > DESCRIPTION_MAX_LENGTH && text != stored) {
        throw ServerWebInputException("description: Description must not exceed $DESCRIPTION_MAX_LENGTH characters")
    }
}

/**
 * An end before the start is a 400, not the database's `event_end_after_start` refusal as a 500. So is an end time
 * with an end day the same request clears, which `event_end_time_has_date` would refuse.
 */
internal fun EventRequest.requireEndNotBeforeStart() {
    if (endDate?.isPresent == false && endTime?.isPresent == true) {
        throw ServerWebInputException("endTime ${endTime.get()} needs an end day, and endDate null clears it")
    }
    val end = endDate?.orElse(null) ?: return
    if (end.isBefore(eventDate)) throw ServerWebInputException("endDate $end is before eventDate $eventDate")
}

/**
 * Whether a row ends on its start day at a time before its start. A venue that prints the end's date
 * can print the start's date twice, as Kater's `Fr. 04.12 22:00 — Fr. 04.12 08:00` did.
 */
fun endsBeforeStartSameDay(
    eventDate: LocalDate,
    start: LocalTime?,
    endDate: LocalDate?,
    endTime: LocalTime?
): Boolean = endDate == eventDate && start != null && endTime != null && endTime < start

/**
 * A row that ends on its start day before its start is a 400, not the database's refusal as a 500. A request
 * that leaves the end time out keeps it, so a new start can fall after the stored one; a new end date clears that time.
 */
internal fun EventEntity.requireEndTimeNotBeforeStart() {
    if (endsBeforeStartSameDay(eventDate, startTime, endDate, endTime)) {
        throw ServerWebInputException("startTime $startTime is after the stored endTime $endTime on $eventDate; set endDate to move the end")
    }
}

/**
 * This row with the end [request] sets: left out keeps the row's end, an explicit null clears it and the end time with it.
 * A new end day keeps the stored end time only on the same day. A sent end time needs a day: the end day, or else the
 * start day, and the next day when the time is before the start on it, as [endsBeforeStartSameDay] reads an overnight end.
 * The doors stand in for a start nobody stored.
 */
internal fun EventEntity.withEndFrom(request: EventRequest): EventEntity {
    val dated =
        request.endDate?.let { requested ->
            val end = requested.orElse(null)
            copy(endDate = end, endTime = endTime.takeIf { end != null && end == endDate })
        } ?: this
    val time = request.endTime ?: return dated
    val at = time.orElse(null) ?: return dated.copy(endTime = null)
    val day = dated.endDate ?: eventDate
    val overnight = endsBeforeStartSameDay(eventDate, startTime ?: doorsTime, day, at)
    return dated.copy(endDate = if (overnight) day.plusDays(1) else day, endTime = at)
}

/**
 * This row with the destination and new date [request] sets: a field left out keeps the row's value,
 * an explicit null clears it. An edit that changes [storedStatus] to one that is not a move clears both,
 * so no stale destination stays. An edit that leaves the status alone keeps what the import stored.
 */
internal fun EventEntity.withRelocationFrom(
    request: EventRequest,
    storedStatus: String? = null
): EventEntity =
    when {
        EventStatus.valueOf(status) in MOVED_STATUSES -> {
            copy(
                relocatedTo =
                    if (request.relocatedTo == null) {
                        relocatedTo
                    } else {
                        request.relocatedTo
                            .orElse(null)
                            ?.trim()
                            ?.ifBlank { null }
                    },
                relocatedOn = if (request.relocatedOn == null) relocatedOn else request.relocatedOn.orElse(null)
            )
        }

        status != storedStatus -> {
            copy(relocatedTo = null, relocatedOn = null)
        }

        else -> {
            this
        }
    }
