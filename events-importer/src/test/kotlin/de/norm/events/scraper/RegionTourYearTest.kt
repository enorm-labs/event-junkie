package de.norm.events.scraper

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** A dashless region tour with a year and a dashed tail after it (#3827, event 22285). */
class RegionTourYearTest {
    @Test
    fun `stripArtistSuffix drops a region tour's year and the dashed tail after it`() {
        stripArtistSuffix("FRONTMEN Germany Tour 2027") shouldBe "FRONTMEN"
        stripArtistSuffix("FRONTMEN Germany Tour 2027 - Live in Berlin") shouldBe "FRONTMEN"
        stripArtistSuffix("Wanda Europa Tournee 2027") shouldBe "Wanda"
        // Without a region, a band can still end in `Tour`.
        stripArtistSuffix("Isolation Berlin Tour 2027") shouldBe "Isolation Berlin Tour 2027"
    }
}
