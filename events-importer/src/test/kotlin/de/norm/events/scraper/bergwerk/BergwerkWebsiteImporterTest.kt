package de.norm.events.scraper.bergwerk

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class BergwerkWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val clock = Clock.fixed(Instant.parse("2026-12-13T12:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val importer = BergwerkWebsiteImporter(htmlFetcher, clock)
    private val entryUrl = "https://www.bergwerk-club.de/veranstaltungen/"
    private val decemberUrl = "https://www.bergwerk-club.de/veranstaltungen/dezember-2026/"
    private val januaryUrl = "https://www.bergwerk-club.de/veranstaltungen/januar-2027/"

    @BeforeEach
    fun setUp() {
        stubFetcher(
            entryUrl to "bergwerk/bergwerk-entry.html",
            decemberUrl to "bergwerk/bergwerk-dezember-2026.html",
            januaryUrl to "bergwerk/bergwerk-januar-2027.html",
            fetcher = htmlFetcher
        )
    }

    @Test
    fun `reads the current month and the later ones, never a past month`() =
        runTest {
            val result = importer.importEvents(entryUrl).shouldBeInstanceOf<ImportResult.Success>()

            result.events shouldHaveSize 19
            result.etag.shouldBeNull()
            result.events.all { it.sourceId.startsWith(EventSource.BERGWERK.sourceIdPrefix) } shouldBe true
            coVerify(exactly = 0) { htmlFetcher.fetchDocument("https://www.bergwerk-club.de/veranstaltungen/november-2026/") }
        }

    @Test
    fun `keeps the other month when one fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(januaryUrl) } throws HttpFetchException(503, januaryUrl)

            val result = importer.importEvents(entryUrl).shouldBeInstanceOf<ImportResult.Success>()

            result.events shouldHaveSize 9
            result.complete shouldBe false
        }
}
