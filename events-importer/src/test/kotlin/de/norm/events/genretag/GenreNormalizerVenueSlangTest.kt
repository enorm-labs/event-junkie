package de.norm.events.genretag

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.junit.jupiter.api.Test

/** A venue's own words for a genre, beside [GenreNormalizerTest], which is at detekt's size limit. */
class GenreNormalizerVenueSlangTest {
    @Test
    fun `reads KOEPI's Local D-Takt as D-Beat, TupaTupa as Punk and drops Angry (events 20284, 20285, 20287)`() {
        normalizeGenre("Noisy Raw Punk, Local D-Takt, Local Raw Noize Punk").shouldContainExactlyInAnyOrder("Punk", "D-Beat")
        normalizeGenre("TupaTupa").shouldContainExactly("Punk")
        normalizeGenre("Angry & Fast Punk").shouldContainExactly("Punk")
    }
}
