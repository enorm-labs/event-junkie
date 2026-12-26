package de.norm.events.importing

import de.norm.events.scraper.ImportResult
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** How a run that read a page it could not parse moves `event_source.unparsed_page_streak` (#7418). */
class EventImportServiceUnparsedPageTest : EventImportServiceTestBase() {
    private fun scrape(unparsedPages: Int) =
        ImportResult.Success(events = listOf(scrapedEvent()), etag = null, lastModified = null, unparsedPages = unparsedPages)

    @Test
    fun `a run with an unparsed page raises the streak`() =
        runTest {
            val src = source(unparsedPageStreak = 2)
            coEvery { cassiopeiaImporter.importEvents(src.url, any(), any()) } returns scrape(unparsedPages = 1)

            service.importFromSource(src)

            coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.unparsedPageStreak == 3 }) }
        }

    @Test
    fun `a source never judged starts its streak at 1`() =
        runTest {
            val src = source(unparsedPageStreak = null)
            coEvery { cassiopeiaImporter.importEvents(src.url, any(), any()) } returns scrape(unparsedPages = 1)

            service.importFromSource(src)

            coVerify { eventSourceRepository.save(match { it.unparsedPageStreak == 1 }) }
        }

    @Test
    fun `a run that parsed every page resets the streak to 0`() =
        runTest {
            val src = source(unparsedPageStreak = 4)
            coEvery { cassiopeiaImporter.importEvents(src.url, any(), any()) } returns scrape(unparsedPages = 0)

            service.importFromSource(src)

            coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.unparsedPageStreak == 0 }) }
        }

    @Test
    fun `a 304 carries the streak forward`() =
        runTest {
            val src = source(etag = "\"e\"", unparsedPageStreak = 2)
            coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns ImportResult.NotModified

            service.importFromSource(src)

            coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.unparsedPageStreak == 2 }) }
        }
}
