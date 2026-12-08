package de.norm.events.counter

import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** The shop a click counts under (#482): one host for `www.` and without, and none for a link with no host. */
class ShopHostTest {
    @ParameterizedTest
    @CsvSource(
        "https://www.eventim.de/event/x-123/, eventim.de",
        "https://EVENTIM.de/x, eventim.de",
        "' https://ra.co/events/1 ', ra.co",
        "https://tickets.lido-berlin.de/?utm_source=x, tickets.lido-berlin.de",
        "mailto:box@example.de, ''",
        "not a url, ''"
    )
    fun `the host, lower case, without www`(
        url: String,
        expected: String
    ) {
        Counters.shopHost(url).orEmpty() shouldBe expected
    }
}
