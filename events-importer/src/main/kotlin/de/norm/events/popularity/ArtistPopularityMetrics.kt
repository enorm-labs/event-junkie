package de.norm.events.popularity

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.stereotype.Component

/** One counter, `importer.artist_popularity.reads`, of artists read, tagged by `outcome` (read, failed). */
@Component
class ArtistPopularityMetrics(
    private val registry: MeterRegistry
) {
    /** Adds [count] artists to [outcome]. */
    fun record(
        outcome: String,
        count: Int
    ) {
        if (count > 0) {
            Counter
                .builder(READS)
                .tag("outcome", outcome)
                .register(registry)
                .increment(count.toDouble())
        }
    }

    companion object {
        const val READS = "importer.artist_popularity.reads"
        const val READ = "read"
        const val FAILED = "failed"
    }
}
