package de.norm.events.enrichment

import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Test

class EnrichmentMetricsTest {
    private val registry = SimpleMeterRegistry()
    private val metrics = EnrichmentMetrics(registry)

    private fun states(name: String) = registry.find(name).counters().associate { it.id.getTag(EnrichmentMetrics.TAG_STATE) to it.count() }

    @Test
    fun `every MusicBrainz lookup state reads zero before the first lookup`() {
        states(EnrichmentMetrics.MUSICBRAINZ_LOOKUPS) shouldBe
            listOf("exact", "ambiguous", "none", "error", "retry").associateWith { 0.0 }
    }

    @Test
    fun `every Discogs lookup state reads zero before the first lookup`() {
        states(EnrichmentMetrics.DISCOGS_LOOKUPS) shouldBe
            listOf("exact", "ambiguous", "none", "error", "inactive").associateWith { 0.0 }
    }

    @Test
    fun `a lookup counts on the series registered at start`() {
        metrics.recordMusicBrainzLookup("error")
        metrics.recordDiscogsLookup("none")

        states(EnrichmentMetrics.MUSICBRAINZ_LOOKUPS).keys shouldContainExactlyInAnyOrder EnrichmentMetrics.MUSICBRAINZ_LOOKUP_STATES
        states(EnrichmentMetrics.MUSICBRAINZ_LOOKUPS)["error"] shouldBe 1.0
        states(EnrichmentMetrics.DISCOGS_LOOKUPS)["none"] shouldBe 1.0
    }
}
