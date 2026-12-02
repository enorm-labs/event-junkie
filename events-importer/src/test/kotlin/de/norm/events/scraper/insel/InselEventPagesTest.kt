package de.norm.events.scraper.insel

import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Unit tests for [InselEventPages], on the venue's sitemap trimmed to the nights around the 2026-12 capture. */
class InselEventPagesTest {
    private val pages = InselEventPages.parse(fixtureText("insel/insel-sitemap.xml"))

    private fun node(
        slug: String?,
        date: String
    ) = InselEventNode(name = "x", slug = slug, time = "${date}T19:00:00+01:00")

    @Test
    fun `reads each event page under the date in its path, and the same act on another date apart`() {
        pages[LocalDate.of(2026, 12, 10)] shouldContainExactly listOf("https://www.inselberlin.de/kultur/10-12-2026-fliegende-haie")
        pages[LocalDate.of(2025, 3, 28)] shouldContainExactly listOf("https://www.inselberlin.de/kultur/28-03-2025-fliegende-haie")
    }

    @Test
    fun `matches an entry by its date and slug`() {
        InselEventPages.match(node("fliegende-haie", "2026-12-10"), pages) shouldBe "https://www.inselberlin.de/kultur/10-12-2026-fliegende-haie"
    }

    @Test
    fun `matches a sold-out entry whose slug gained a prefix after its page was published`() {
        InselEventPages.match(node("sold-out-dead-phoenix-berlin", "2026-12-05"), pages) shouldBe
            "https://www.inselberlin.de/kultur/05-12-2026-dead-phoenix-berlin"
    }

    @Test
    fun `takes the only page of a date, and none on a date with no page`() {
        InselEventPages.match(node("renamed-since", "2026-12-10"), pages) shouldBe "https://www.inselberlin.de/kultur/10-12-2026-fliegende-haie"
        InselEventPages.match(node("fliegende-haie", "2026-12-09"), pages).shouldBeNull()
    }

    @Test
    fun `a date with several pages takes only the one its slug names`() {
        val two =
            mapOf(
                LocalDate.of(2026, 12, 12) to
                    listOf("https://www.inselberlin.de/kultur/12-12-2026-matinee", "https://www.inselberlin.de/kultur/12-12-2026-night")
            )
        InselEventPages.match(node("night", "2026-12-12"), two) shouldBe "https://www.inselberlin.de/kultur/12-12-2026-night"
        InselEventPages.match(node("other", "2026-12-12"), two).shouldBeNull()
    }
}
