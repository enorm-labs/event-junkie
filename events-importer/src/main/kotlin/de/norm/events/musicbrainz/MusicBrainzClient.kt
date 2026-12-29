package de.norm.events.musicbrainz

import de.norm.events.common.PolitePace
import de.norm.events.common.RATE_LIMIT_WHO
import de.norm.events.common.rateLimitWho
import de.norm.events.common.transientTransportFailure
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.delay
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientException
import org.springframework.web.reactive.function.client.WebClientRequestException
import org.springframework.web.reactive.function.client.awaitBody
import org.springframework.web.reactive.function.client.awaitExchange
import org.springframework.web.util.UriBuilder
import java.io.IOException
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds

/** MusicBrainz did not answer, or kept answering 503. A counter and a retry on the next sweep, never a failed source. */
class MusicBrainzUnavailableException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * The artist search of MusicBrainz WS/2, at the pace the service asks for.
 *
 * `GET artist/?query=artist:"<name>"&fmt=json&limit=10`. **The trailing slash is not optional**:
 * the bare `artist?query=` path answers 503, indistinguishable from the rate limit (ADR-031).
 * [artist] reads one entity with its URL relationships, `GET artist/{mbid}?inc=url-rels&fmt=json`,
 * for step C.
 *
 * **One request at a time, [MusicBrainzProperties.politeDelayMillis] apart, process-wide.** The
 * limit is one a second per source address, shared by every process behind it, so two sweeps
 * running for two sources queue on the one mutex rather than each keeping a timer. A 503, a
 * timeout and a reset connection are retried [MusicBrainzProperties.retries] times behind a pause
 * that triples each time, because MusicBrainz's bursts and slow spells outlast one pause (#1610,
 * #5798); when they are spent, or on any other failure, [MusicBrainzUnavailableException] is the
 * caller's to count.
 */
@Component
class MusicBrainzClient(
    @Qualifier(MUSICBRAINZ_WEB_CLIENT) private val webClient: WebClient,
    private val properties: MusicBrainzProperties
) {
    private val logger = KotlinLogging.logger {}
    private val pace = PolitePace(properties.politeDelayMillis.milliseconds)

    /** The candidates MusicBrainz returns for [name], in its order; empty when it knows no such artist. */
    suspend fun search(name: String): List<MusicBrainzCandidate> {
        val query = "artist:\"${escapeLucene(name)}\""
        return unavailableOnTransportFailure(name) {
            fetchWithRetries("'$name'") {
                get(
                    uri = { builder ->
                        builder
                            .path("artist/")
                            .queryParam("query", "{query}")
                            .queryParam("fmt", "json")
                            .queryParam("limit", CANDIDATES)
                            .build(query)
                    },
                    body = { response -> response.awaitBody<MusicBrainzSearchResponse>().artists }
                )
            }.orEmpty()
        }
    }

    /**
     * The entity behind an EXACT verdict, with its URL relationships. Null on 404: the MBID was
     * deleted, and a merged one is followed to its survivor by the client's redirect handling.
     */
    suspend fun artist(mbid: String): MusicBrainzArtist? =
        unavailableOnTransportFailure(mbid) {
            fetchWithRetries("'$mbid'") {
                get(
                    uri = { builder ->
                        builder
                            .path("artist/{mbid}")
                            .queryParam("inc", "url-rels")
                            .queryParam("fmt", "json")
                            .build(mbid)
                    },
                    body = { response -> response.awaitBody<MusicBrainzArtist>() }
                )
            }
        }

    /**
     * The MBIDs of the artists that link [resource], a URL as MusicBrainz stores it, in its order. Empty when MusicBrainz
     * knows no such URL, which it answers with 404 (#7420).
     */
    suspend fun artistsLinkedTo(resource: String): List<String> =
        unavailableOnTransportFailure(resource) {
            fetchWithRetries("'$resource'") {
                get(
                    uri = { builder ->
                        builder
                            .path("url")
                            .queryParam("resource", "{resource}")
                            .queryParam("inc", "artist-rels")
                            .queryParam("fmt", "json")
                            .build(resource)
                    },
                    body = { response -> response.awaitBody<MusicBrainzUrlLookup>() }
                )
            }?.relations
                .orEmpty()
                .filterNot { it.ended }
                .mapNotNull { it.artist?.id }
                .distinct()
        }

    /** One artist with its aliases, in the shape the search returns, for a match found by a link; null on 404. */
    suspend fun candidate(mbid: String): MusicBrainzCandidate? =
        unavailableOnTransportFailure(mbid) {
            fetchWithRetries("'$mbid'") {
                get(
                    uri = { builder ->
                        builder
                            .path("artist/{mbid}")
                            .queryParam("inc", "aliases")
                            .queryParam("fmt", "json")
                            .build(mbid)
                    },
                    body = { response -> response.awaitBody<MusicBrainzCandidate>() }
                )
            }
        }

    private suspend fun <T> unavailableOnTransportFailure(
        subject: String,
        block: suspend () -> T
    ): T =
        try {
            block()
        } catch (e: IOException) {
            throw MusicBrainzUnavailableException("MusicBrainz did not answer for '$subject'", e)
        } catch (e: WebClientException) {
            throw MusicBrainzUnavailableException("MusicBrainz request failed for '$subject'", e)
        }

    /**
     * Retries [fetch] behind growing pauses while it fails in a way a retry can mend. [Fetched.Missing]
     * and a body come back as they are; only the spent retries throw, with the last failure.
     */
    private suspend fun <T> fetchWithRetries(
        subject: String,
        fetch: suspend () -> Fetched<T>
    ): T? {
        var pause = properties.backoff.toMillis()
        repeat(properties.retries) {
            val fetched = attempt(fetch)
            if (fetched !is Fetched.Retry) return fetched.value()
            logger.info { "MusicBrainz ${fetched.what}; backing off ${pause}ms" }
            delay(pause)
            pause *= BACKOFF_GROWTH
        }
        val last = attempt(fetch)
        if (last is Fetched.Retry) {
            throw MusicBrainzUnavailableException("MusicBrainz ${last.what} ${properties.retries + 1} times for $subject", last.error)
        }
        return last.value()
    }

    private suspend fun <T> attempt(fetch: suspend () -> Fetched<T>): Fetched<T> =
        try {
            fetch()
        } catch (e: WebClientRequestException) {
            Fetched.Retry(transientTransportFailure(e) ?: throw e, e)
        } catch (e: IOException) {
            Fetched.Retry(transientTransportFailure(e) ?: throw e, e)
        }

    /** One paced request. [Fetched.Retry] on 503, so the caller decides whether to try again. */
    private suspend fun <T> get(
        uri: (UriBuilder) -> URI,
        body: suspend (ClientResponse) -> T
    ): Fetched<T> =
        pace.next {
            webClient
                .get()
                .uri(uri)
                .awaitExchange { response ->
                    when {
                        response.statusCode() == HttpStatus.SERVICE_UNAVAILABLE -> {
                            Fetched.Retry("answered 503${rateLimitWho(response.headers().header(RATE_LIMIT_WHO).firstOrNull())}")
                        }

                        response.statusCode() == HttpStatus.NOT_FOUND -> {
                            Fetched.Missing
                        }

                        response.statusCode().isError -> {
                            throw MusicBrainzUnavailableException("MusicBrainz answered ${response.statusCode().value()}")
                        }

                        else -> {
                            Fetched.Body(body(response))
                        }
                    }
                }
        }

    /** The outcome of one request, before the retry policy decides what it means. */
    private sealed interface Fetched<out T> {
        fun value(): T?

        data class Body<T>(
            val body: T
        ) : Fetched<T> {
            override fun value(): T = body
        }

        /** 404: a search never answers it, an entity does when its MBID is gone. */
        data object Missing : Fetched<Nothing> {
            override fun value(): Nothing? = null
        }

        /** A 503 (the rate limit or an outage), a timeout or a reset connection, with the [error] it threw. */
        data class Retry(
            val what: String,
            val error: Throwable? = null
        ) : Fetched<Nothing> {
            override fun value(): Nothing? = null
        }
    }

    private companion object {
        private const val CANDIDATES = 10
        private const val BACKOFF_GROWTH = 3

        /** A backslash and a double quote are the two characters that end a Lucene phrase early. */
        fun escapeLucene(name: String): String = name.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}
