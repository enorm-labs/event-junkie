package de.norm.events.festival

/** A 400 for a match term [FestivalLinker] cannot put into its pattern as it stands, or one too many. */
class InvalidFestivalMatchTermException(
    message: String
) : RuntimeException(message)
