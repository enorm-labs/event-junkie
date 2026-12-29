package de.norm.events.musicbrainz

/** The header MusicBrainz sets on a 503 from one of its rate limits: `global` or `search-shed`. */
const val RATE_LIMIT_WHO = "X-RateLimit-Who"

private val NOT_A_TOKEN = Regex("[^A-Za-z0-9_-]")
private const val MAX_LENGTH = 32

/**
 * The suffix a 503 line carries, so the log tells a rate limit from an outage. Empty without the header. The value comes
 * from outside, so only a short token of it reaches the line.
 */
fun rateLimitWho(value: String?): String =
    value
        ?.replace(NOT_A_TOKEN, "")
        ?.take(MAX_LENGTH)
        ?.takeIf { it.isNotEmpty() }
        ?.let { " ($RATE_LIMIT_WHO: $it)" }
        .orEmpty()
