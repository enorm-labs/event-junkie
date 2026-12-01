package de.norm.events.discogs

import de.norm.events.common.PolitePace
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

/** Discogs did not answer, or kept answering 429. A counter and a retry on the next sweep, never a failed source. */
class DiscogsUnavailableException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * The artist search of the Discogs database, at the pace its limit allows (#2026).
 *
 * `GET database/search?q=<name>&type=artist&per_page=25`, and for a single match the artist's
 * releases ([newestReleaseYear]). **One request at a time, [DiscogsProperties.politeDelayMillis]
 * apart, process-wide**: the limit is 60 a minute per source address in a rolling window. The pause alone does not hold it — the spike's first run spent most
 * of six hours in 429 sleeps (#1627) — so the client also reads `X-Discogs-Ratelimit-Remaining` and
 * waits [DiscogsProperties.backoff] when the window is nearly spent. A 429, a timeout and a reset
 * connection are retried behind the same pause (#5798); when the retries are spent, or on any other
 * failure or error status, [DiscogsUnavailableException] is the caller's to count.
 *
 * **No message here carries a credential.** The header is set once in [DiscogsHttpClientConfig],
 * and the messages name the searched name and the status only.
 */
@Component
class DiscogsClient(
    @Qualifier(DISCOGS_WEB_CLIENT) private val webClient: WebClient,
    private val properties: DiscogsProperties
) {
    private val logger = KotlinLogging.logger {}
    private val pace = PolitePace(properties.politeDelayMillis.milliseconds)

    /** The candidates Discogs returns for [name], in its order; empty when it knows no such artist. */
    suspend fun search(name: String): List<DiscogsCandidate> =
        fetch(
            what = "'$name'",
            uri = { builder ->
                builder
                    .path("database/search")
                    .queryParam("q", "{q}")
                    .queryParam("type", "artist")
                    .queryParam("per_page", CANDIDATES)
                    .build(name)
            }
        ) { it.awaitBody<DiscogsSearchResponse>().results }

    /**
     * The year of the newest dated release credited to artist [artistId], or null when it has none (#2054).
     *
     * `GET artists/{id}/releases?sort=year&sort_order=desc&per_page=100`. The sort puts an undated
     * release (no `year`, or 0) **first**, so the newest year is the largest on the page, not the
     * first entry. A page of 100 covers every artist the rule is for: a prolific one has its newest
     * years on the first page anyway. An artist Discogs has deleted answers 404, which is no release.
     */
    suspend fun newestReleaseYear(artistId: Long): Int? =
        fetch(
            what = "artist $artistId",
            uri = { builder ->
                builder
                    .path("artists/{id}/releases")
                    .queryParam("sort", "year")
                    .queryParam("sort_order", "desc")
                    .queryParam("per_page", RELEASES)
                    .build(artistId)
            },
            notFound = DiscogsReleasesResponse()
        ) { it.awaitBody<DiscogsReleasesResponse>() }
            .releases
            .maxOfOrNull { it.year }
            ?.takeIf { it > 0 }

    private suspend fun <T : Any> fetch(
        what: String,
        uri: (UriBuilder) -> URI,
        notFound: T? = null,
        read: suspend (ClientResponse) -> T
    ): T =
        try {
            fetchWithRetries(what, uri, notFound, read)
        } catch (e: IOException) {
            throw DiscogsUnavailableException("Discogs did not answer for $what", e)
        } catch (e: WebClientException) {
            throw DiscogsUnavailableException("Discogs request failed for $what", e)
        }

    private suspend fun <T : Any> fetchWithRetries(
        what: String,
        uri: (UriBuilder) -> URI,
        notFound: T?,
        read: suspend (ClientResponse) -> T
    ): T {
        var last = Attempt.Retry("answered 429")
        repeat(properties.retries + 1) {
            when (val attempt = attempt(what, uri, notFound, read)) {
                is Attempt.Done -> return attempt.value
                is Attempt.Retry -> last = attempt
            }
            logger.info { "Discogs ${last.failure}; backing off ${properties.backoff.toMillis()}ms" }
            delay(properties.backoff.toMillis())
        }
        throw DiscogsUnavailableException("Discogs ${last.failure} ${properties.retries + 1} times for $what", last.error)
    }

    /** One request. A 429, a timeout and a reset come back as [Attempt.Retry]; any other failure is thrown. */
    private suspend fun <T : Any> attempt(
        what: String,
        uri: (UriBuilder) -> URI,
        notFound: T?,
        read: suspend (ClientResponse) -> T
    ): Attempt<T> =
        try {
            get(what, uri, notFound, read)?.let { Attempt.Done(it) } ?: Attempt.Retry("answered 429")
        } catch (e: WebClientRequestException) {
            Attempt.Retry(transientTransportFailure(e) ?: throw e, e)
        } catch (e: IOException) {
            Attempt.Retry(transientTransportFailure(e) ?: throw e, e)
        }

    private sealed interface Attempt<out T> {
        data class Done<T>(
            val value: T
        ) : Attempt<T>

        data class Retry(
            val failure: String,
            val error: Throwable? = null
        ) : Attempt<Nothing>
    }

    /** One paced request. Null on 429, so the caller decides whether to try again. */
    private suspend fun <T : Any> get(
        what: String,
        uri: (UriBuilder) -> URI,
        notFound: T?,
        read: suspend (ClientResponse) -> T
    ): T? =
        pace.next {
            val (result, remaining) =
                webClient
                    .get()
                    .uri(uri)
                    .awaitExchange { response ->
                        val remaining =
                            response
                                .headers()
                                .header(RATE_LIMIT_REMAINING)
                                .firstOrNull()
                                ?.toIntOrNull()
                        when {
                            response.statusCode() == HttpStatus.TOO_MANY_REQUESTS -> {
                                null to remaining
                            }

                            response.statusCode() == HttpStatus.NOT_FOUND && notFound != null -> {
                                notFound to remaining
                            }

                            response.statusCode().isError -> {
                                throw DiscogsUnavailableException("Discogs answered ${response.statusCode().value()} for $what")
                            }

                            else -> {
                                read(response) to remaining
                            }
                        }
                    }
            if (remaining != null && remaining <= NEAR_LIMIT_REMAINING) {
                logger.debug { "Discogs window nearly spent ($remaining left); pausing ${properties.backoff.toMillis()}ms" }
                delay(properties.backoff.toMillis())
            }
            result
        }

    private companion object {
        const val CANDIDATES = 25
        const val RELEASES = 100
        const val NEAR_LIMIT_REMAINING = 2
        const val RATE_LIMIT_REMAINING = "X-Discogs-Ratelimit-Remaining"
    }
}
