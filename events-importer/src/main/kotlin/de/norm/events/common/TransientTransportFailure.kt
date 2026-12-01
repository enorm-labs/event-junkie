package de.norm.events.common

import reactor.netty.http.client.PrematureCloseException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeoutException

/**
 * What went wrong when a request failed in transit in a way the next try can mend, worded for the
 * line before the pause: `timed out` or `reset the connection`. Null for any other failure, such as
 * a refused connection or a name that does not resolve, which a retry seconds later does not mend.
 * MusicBrainz and Discogs retry these like their rate-limit status (#5798).
 */
fun transientTransportFailure(error: Throwable): String? {
    val chain = generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).toList()
    return when {
        chain.any { it is io.netty.handler.timeout.TimeoutException || it is TimeoutException || it is SocketTimeoutException } -> "timed out"
        chain.any { it is PrematureCloseException || it.isConnectionReset() } -> "reset the connection"
        else -> null
    }
}

private fun Throwable.isConnectionReset(): Boolean = this is IOException && message?.contains("connection reset", ignoreCase = true) == true

private const val MAX_CAUSE_DEPTH = 8
