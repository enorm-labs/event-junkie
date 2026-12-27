package de.norm.events.popularity

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** Configuration for the popularity pass (#7491), bound to `app.popularity` in `application.yaml`. */
@ConfigurationProperties(prefix = "app.popularity")
data class PopularityProperties(
    /** Whether the pass reads anything. Off in tests, so nothing reaches the network. */
    val enabled: Boolean = true,
    /** The ListenBrainz API root, with its trailing slash. */
    val listenBrainzBaseUrl: String = "https://api.listenbrainz.org/1/",
    /** How many days ahead an act must be billed to be read. */
    val horizonDays: Long = DEFAULT_HORIZON_DAYS,
    /** Minimum gap between two ListenBrainz requests, each of up to [LISTENBRAINZ_BATCH] ids. */
    val listenBrainzDelayMillis: Long = DEFAULT_LISTENBRAINZ_DELAY_MILLIS,
    /** How long one request may take before it is abandoned. */
    val timeout: Duration = Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS)
) {
    companion object {
        /** The most MusicBrainz ids ListenBrainz takes in one `POST /popularity/artist`. */
        const val LISTENBRAINZ_BATCH = 100
        private const val DEFAULT_HORIZON_DAYS = 30L
        private const val DEFAULT_LISTENBRAINZ_DELAY_MILLIS = 1_000L
        private const val DEFAULT_TIMEOUT_SECONDS = 30L
    }
}
