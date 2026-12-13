package de.norm.events.scraper.freiland

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Unit tests for [FreilandWebsiteImporter], with the saved listing and event pages behind a mocked fetcher. */
class FreilandWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-13T12:00:00Z"), ZoneOffset.UTC)
    private val importer = FreilandWebsiteImporter(htmlFetcher, clock)

    @Test
    fun `importEvents reads one page per series and flags the dates of a failed one`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(document = fixtureDocument("freiland/freiland-events.html", LISTING), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(NON_GRATA) } returns fixtureDocument("freiland/freiland-non-grata.html", NON_GRATA)
            coEvery { htmlFetcher.fetchDocument(POTSHOW) } throws IllegalStateException("page down")

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 40
            result.events
                .filter { seriesOf(it) == "195" }
                .map { it.imageUrl }
                .distinct() shouldBe
                listOf("https://www.freiland-potsdam.de/storage/uploads/event/195/0063-1-3-261126-g-ig-lowres_1795770005.jpg")
            result.events.single { it.title == "Potshow im Januar" }.detailUnavailable shouldBe true
            coVerify(exactly = 7) { htmlFetcher.fetchDocument(any()) }
        }

    private companion object {
        const val LISTING = "https://www.freiland-potsdam.de/de/events"
        const val NON_GRATA = "https://www.freiland-potsdam.de/de/event/195/non-grata-vol-28/2026-12-17"
        const val POTSHOW = "https://www.freiland-potsdam.de/de/event/417/potshow-im-januar/2027-01-06"
    }
}
