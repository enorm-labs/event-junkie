package de.norm.events.event

/** The slug of date, venue and title is taken: the event the request describes is already stored. */
class DuplicateEventSlugException(
    slug: String,
    existingId: Long
) : RuntimeException("An event with slug '$slug' already exists (id $existingId)")
