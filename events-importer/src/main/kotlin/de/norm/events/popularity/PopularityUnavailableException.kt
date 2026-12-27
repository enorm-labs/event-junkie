package de.norm.events.popularity

/** ListenBrainz did not answer, or answered an error. The pass counts it and reads the rest. */
class PopularityUnavailableException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)
