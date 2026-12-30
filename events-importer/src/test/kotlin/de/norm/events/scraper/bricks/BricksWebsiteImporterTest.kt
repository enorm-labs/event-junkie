package de.norm.events.scraper.bricks

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class BricksWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.bricks-berlin.club/events-guestlist"
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneId.of("Europe/Berlin"))

    @Test
    fun `importEvents returns the listing's nights with the page's validators`() =
        runTest {
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("bricks/bricks-overview.html", sourceUrl),
                    etag = "\"bricks-etag\"",
                    lastModified = null
                )
            val result = BricksWebsiteImporter(htmlFetcher, clock).importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 8
            result.etag shouldBe "\"bricks-etag\""
        }
}
