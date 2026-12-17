package de.norm.events.scraper.meinfreundharvey

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The clock is pinned to Thursday 2026-12-17, so the Thursday show starts today and the others later this week. */
class MeinFreundHarveyWebsiteImporterTest {
    private val url = "https://www.meinfreundharvey.com/programm/"
    private val htmlFetcher: HtmlFetcher = stubFetcher(url to "meinfreundharvey/meinfreundharvey-programm.html", fetcher = mockk())
    private val clock = Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val importer = MeinFreundHarveyWebsiteImporter(htmlFetcher, clock)

    @Test
    fun `expands the five weekly shows over the horizon, keyed by date and start time`() =
        runTest {
            val result = importer.importEvents(url, "\"stored\"", "Mon, 01 Jun 2026 00:00:00 GMT")
            result.shouldBeInstanceOf<ImportResult.Success>()

            result.events shouldHaveSize 5 * MeinFreundHarveyWeeklyShow.OCCURRENCE_WEEKS
            result.events.map { it.sourceId }.distinct() shouldHaveSize result.events.size
            result.events.minOf { it.eventDate } shouldBe LocalDate.of(2026, 12, 17)
            result.events.maxOf { it.eventDate } shouldBe LocalDate.of(2027, 2, 10)
            result.etag.shouldBeNull()
            result.lastModified.shouldBeNull()
            coVerify(exactly = 0) { htmlFetcher.fetch(any(), any(), any(), any()) }
        }

    @Test
    fun `a comedy occurrence credits the host and the jazz night credits nobody`() =
        runTest {
            val events = (importer.importEvents(url) as ImportResult.Success).events

            val friday = events.single { it.sourceId == "mein_freund_harvey:2026-12-18-1900" }
            friday.title shouldBe "PIMP MY JOKES COMEDY"
            friday.startTime shouldBe LocalTime.of(19, 0)
            friday.endTime shouldBe LocalTime.of(20, 30)
            friday.endDate shouldBe LocalDate.of(2026, 12, 18)
            friday.artists.single().name shouldBe "Anna Beros"
            friday.artists.single().role shouldBe ArtistRole.HEADLINER
            friday.sourceUrl shouldBe url

            events.single { it.sourceId == "mein_freund_harvey:2026-12-17-2000" }.artists.shouldBeEmpty()
        }
}
