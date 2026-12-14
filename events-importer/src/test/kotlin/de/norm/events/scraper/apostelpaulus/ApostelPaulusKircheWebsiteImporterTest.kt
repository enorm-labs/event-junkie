package de.norm.events.scraper.apostelpaulus

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class ApostelPaulusKircheWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = ApostelPaulusKircheWebsiteImporter(htmlFetcher)
    private val widget = "https://widget.churchdesk.com/de/w/2659/event/465RgMSbRi5g"
    private val gospelUrl = "https://www.ev-apg.de/b/harlem-gospel-night-57053495"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch("$widget/1/-", any(), any(), any()) } returns
            FetchResult.Success(fixtureDocument("apostelpaulus/apostelpaulus-page1.html", "$widget/1/-"), etag = null, lastModified = null)
        (2..4).forEach { page ->
            coEvery { htmlFetcher.fetchDocument("$widget/$page/-") } returns
                fixtureDocument("apostelpaulus/apostelpaulus-page$page.html", "$widget/$page/-")
        }
        coEvery { htmlFetcher.fetchDocument(match { it.startsWith("https://www.ev-apg.de/b/") }) } answers
            { fixtureDocument("apostelpaulus/apostelpaulus-harlem-gospel-night.html", firstArg()) }
    }

    @Test
    fun `walks every widget page and reads each event's page`() =
        runTest {
            val result = importer.importEvents("$widget/1/-")

            result.shouldBeInstanceOf<ImportResult.Success>()
            (2..4).forEach { page -> coVerify(exactly = 1) { htmlFetcher.fetchDocument("$widget/$page/-") } }
            result.events
                .map { it.sourceId }
                .distinct()
                .size shouldBe result.events.size
            result.events.first { it.sourceUrl == gospelUrl }.promoters shouldBe listOf("FRANZHANS 06")
            coVerify(exactly = result.events.size) { htmlFetcher.fetchDocument(match { it.startsWith("https://www.ev-apg.de/b/") }) }
        }

    @Test
    fun `keeps the widget's fields when an event page fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(gospelUrl) } throws HttpFetchException(500, gospelUrl)

            val result = importer.importEvents("$widget/1/-")

            result.shouldBeInstanceOf<ImportResult.Success>()
            val gospel = result.events.first { it.sourceUrl == gospelUrl }
            gospel.description.shouldBeNull()
            gospel.detailUnavailable shouldBe true
        }
}
