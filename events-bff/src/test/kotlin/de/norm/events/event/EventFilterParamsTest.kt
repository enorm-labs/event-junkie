package de.norm.events.event

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class EventFilterParamsTest {
    @Test
    fun `two orders of the same event types are one filter, so they share a cache entry`() {
        val first = EventFilterParams(eventType = listOf("party", " CONCERT ", "PARTY", "")).toFilter()
        val second = EventFilterParams(eventType = listOf("CONCERT", "PARTY")).toFilter()

        first.eventTypes shouldBe listOf("CONCERT", "PARTY")
        first shouldBe second
    }

    @Test
    fun `no event type imposes no constraint`() {
        EventFilterParams().toFilter().eventTypes shouldBe emptyList()
    }

    @Test
    fun `two orders of the same families are one filter`() {
        val first = EventFilterParams(family = listOf("hip-hop", " electronic", "hip-hop", "")).toFilter()
        val second = EventFilterParams(family = listOf("electronic", "hip-hop")).toFilter()

        first.familySlugs shouldBe listOf("electronic", "hip-hop")
        first shouldBe second
    }

    @Test
    fun `two orders of the same styles are one filter, and one style stays one`() {
        val first = EventFilterParams(genre = listOf("techno", " house", "techno", "")).toFilter()
        val second = EventFilterParams(genre = listOf("house", "techno")).toFilter()

        first.genreSlugs shouldBe listOf("house", "techno")
        first shouldBe second
        EventFilterParams(genre = listOf(" techno ")).toFilter().genreSlugs shouldBe listOf("techno")
        EventFilterParams().toFilter().genreSlugs shouldBe emptyList()
    }

    @Test
    fun `two orders of the same districts are one filter`() {
        val first = EventFilterParams(district = listOf("neukoelln", " kreuzberg", "neukoelln", "")).toFilter()
        val second = EventFilterParams(district = listOf("kreuzberg", "neukoelln")).toFilter()

        first.districts shouldBe listOf("kreuzberg", "neukoelln")
        first shouldBe second
    }

    @Test
    fun `two orders of the same venues are one filter, and one venue stays one`() {
        val first = EventFilterParams(venue = listOf("lido", " astra", "lido", "")).toFilter()
        val second = EventFilterParams(venue = listOf("astra", "lido")).toFilter()

        first.venueSlugs shouldBe listOf("astra", "lido")
        first shouldBe second
        EventFilterParams(venue = listOf(" lido ")).toFilter().venueSlugs shouldBe listOf("lido")
        EventFilterParams().toFilter().venueSlugs shouldBe emptyList()
    }

    @Test
    fun `two orders of the same venue types are one filter`() {
        val first = EventFilterParams(venueType = listOf("club", " bar", "club", "")).toFilter()
        val second = EventFilterParams(venueType = listOf("bar", "club")).toFilter()

        first.venueTypes shouldBe listOf("bar", "club")
        first shouldBe second
    }

    @Test
    fun `two orders and cases of the same times of day are one filter`() {
        val first = EventFilterParams(timeOfDay = listOf("late", " Daytime", "LATE", "")).toFilter()
        val second = EventFilterParams(timeOfDay = listOf("daytime", "late")).toFilter()

        first.timesOfDay shouldBe listOf("daytime", "late")
        first shouldBe second
    }

    @Test
    fun `two orders and cases of the same languages are one filter, and two languages are two`() {
        val first = EventFilterParams(language = listOf("en", " DE", "EN", "")).toFilter()
        val second = EventFilterParams(language = listOf("de", "en")).toFilter()

        first.spokenLanguages shouldBe listOf("de", "en")
        first shouldBe second
        EventFilterParams(language = listOf("en")).toFilter() shouldNotBe EventFilterParams(language = listOf("de")).toFilter()
    }

    @Test
    fun `two orders and cases of the same access tags are one filter, and the wheelchair level is part of the key`() {
        val first = EventFilterParams(access = listOf("lift", " Accessible-Toilet", "LIFT", ""), wheelchair = " Full ").toFilter()
        val second = EventFilterParams(access = listOf("accessible-toilet", "lift"), wheelchair = "full").toFilter()

        first.accessTags shouldBe listOf("accessible-toilet", "lift")
        first.wheelchair shouldBe "full"
        first shouldBe second
        EventFilterParams(wheelchair = "full").toFilter() shouldNotBe EventFilterParams(wheelchair = "partial").toFilter()
        EventFilterParams(wheelchair = " ").toFilter().wheelchair shouldBe null
    }

    @Test
    fun `two orders and cases of the same sizes are one filter`() {
        val first = EventFilterParams(sizeClass = listOf("Medium", " small", "SMALL", "")).toFilter()

        first.sizeClasses shouldBe listOf("medium", "small")
        first shouldBe EventFilterParams(sizeClass = listOf("small", "medium")).toFilter()
    }
}
