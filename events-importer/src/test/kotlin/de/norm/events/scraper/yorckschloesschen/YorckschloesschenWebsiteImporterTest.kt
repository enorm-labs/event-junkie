package de.norm.events.scraper.yorckschloesschen

import de.norm.events.common.BERLIN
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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant

class YorckschloesschenWebsiteImporterTest {
    private lateinit var importer: YorckschloesschenWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.yorckschloesschen.de/livemusik/"

    @BeforeEach
    fun setUp() {
        importer = YorckschloesschenWebsiteImporter(htmlFetcher, Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), BERLIN))
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("yorckschloesschen/yorckschloesschen-overview.html", sourceUrl),
                etag = null,
                lastModified = "Wed, 30 Dec 2026 10:00:00 GMT"
            )
    }

    @Test
    fun `importEvents reads the whole programme from the live-music page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 38
            result.complete shouldBe true
        }
}
