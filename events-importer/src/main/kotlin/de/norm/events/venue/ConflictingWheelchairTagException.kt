package de.norm.events.venue

/** A second wheelchair level on a venue that already carries one (#7094). The operator removes the old tag first. */
class ConflictingWheelchairTagException(
    venueId: Long,
    requested: String,
    existing: String
) : RuntimeException("Venue $venueId already carries '$existing'. Remove it before setting '$requested': a venue has one wheelchair level.")
