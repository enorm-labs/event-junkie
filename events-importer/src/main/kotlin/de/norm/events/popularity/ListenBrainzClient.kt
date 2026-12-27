package de.norm.events.popularity

import de.norm.events.common.PolitePace
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientException
import org.springframework.web.reactive.function.client.awaitBody
import org.springframework.web.reactive.function.client.awaitExchange
import tools.jackson.databind.JsonNode
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

/**
 * ListenBrainz's listener counts by MusicBrainz id: `POST /popularity/artist`, at most
 * [PopularityProperties.LISTENBRAINZ_BATCH] ids a request, no key. ListenBrainz's data is CC0.
 * What leaves the stack is the MusicBrainz ids, nothing else.
 */
@Component
class ListenBrainzClient(
    @Qualifier(LISTENBRAINZ_WEB_CLIENT) private val webClient: WebClient,
    properties: PopularityProperties
) {
    private val pace = PolitePace(properties.listenBrainzDelayMillis.milliseconds)

    /**
     * `total_user_count` per id of [mbids], at most one batch. An id ListenBrainz has no count for is absent; zero is
     * kept, because zero listeners is an answer.
     */
    suspend fun listeners(mbids: List<String>): Map<String, Int> {
        require(mbids.size <= PopularityProperties.LISTENBRAINZ_BATCH) { "At most ${PopularityProperties.LISTENBRAINZ_BATCH} ids, got ${mbids.size}" }
        if (mbids.isEmpty()) return emptyMap()
        val body = post(mapOf("artist_mbids" to mbids))
        return body
            .filter { it.path("artist_mbid").isString && it.path("total_user_count").isIntegralNumber }
            .associate { it.path("artist_mbid").asString() to it.path("total_user_count").asInt() }
    }

    private suspend fun post(payload: Map<String, Any>): JsonNode =
        try {
            pace.next {
                webClient
                    .post()
                    .uri("popularity/artist")
                    .bodyValue(payload)
                    .awaitExchange { response ->
                        val status = response.statusCode()
                        if (status.isError) throw PopularityUnavailableException("ListenBrainz answered ${status.value()}")
                        response.awaitBody<JsonNode>()
                    }
            }
        } catch (e: IOException) {
            throw PopularityUnavailableException("ListenBrainz did not answer", e)
        } catch (e: WebClientException) {
            throw PopularityUnavailableException("ListenBrainz request failed", e)
        }
}
