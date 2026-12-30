package de.norm.events.scraper.pirates

import de.norm.events.common.BERLIN
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant

class PiratesWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = PiratesWebsiteImporter(htmlFetcher, Clock.fixed(Instant.parse("2026-12-30T10:00:00Z"), BERLIN))
    private val url = "https://piratesberlin.com/pirates-for-you/"

    @Test
    fun `imports the special events and the weekly nights from the one page, without validators`() =
        runTest {
            stubFetcher(url to "pirates/pirates-overview.html", fetcher = htmlFetcher)

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 19
            result.etag.shouldBeNull()
            result.events.first().title shouldBe "PIRATES SILVESTERPARTY 2026 SPREE GLITTER – ALL YOU NEED"
        }
}
