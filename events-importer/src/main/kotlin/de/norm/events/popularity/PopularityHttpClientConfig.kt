package de.norm.events.popularity

import de.norm.events.common.ApiWebClient
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.info.BuildProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.reactive.function.client.WebClient

/** Bean name of the ListenBrainz [WebClient]. */
const val LISTENBRAINZ_WEB_CLIENT = "listenBrainzWebClient"

/** The ListenBrainz [WebClient], from [ApiWebClient], so it sends the project's User-Agent and no key. */
@Configuration
class PopularityHttpClientConfig {
    @Bean(LISTENBRAINZ_WEB_CLIENT)
    fun listenBrainzWebClient(
        webClientBuilder: WebClient.Builder,
        properties: PopularityProperties,
        buildProperties: ObjectProvider<BuildProperties>
    ): WebClient = ApiWebClient.builder(webClientBuilder, properties.timeout, buildProperties).baseUrl(properties.listenBrainzBaseUrl).build()
}
