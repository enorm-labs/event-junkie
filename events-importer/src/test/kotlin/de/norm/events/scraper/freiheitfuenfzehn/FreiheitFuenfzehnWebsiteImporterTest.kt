package de.norm.events.scraper.freiheitfuenfzehn

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class FreiheitFuenfzehnWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://freiheit15.com/kulturwelt"

    @Test
    fun `importEvents adds each night's page and keeps the listing row when the page fails`() =
        runTest {
            val concert = "$sourceUrl/jailbreakers"
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
                FetchResult.Success(fixtureDocument("freiheitfuenfzehn/freiheit-fuenfzehn-overview.html", sourceUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } throws IllegalStateException("page down")
            coEvery { htmlFetcher.fetchDocument(concert) } returns
                fixtureDocument("freiheitfuenfzehn/freiheit-fuenfzehn-detail-jailbreakers.html", concert)

            val result = FreiheitFuenfzehnWebsiteImporter(htmlFetcher).importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 37
            val read = result.events.single { it.sourceUrl == concert }
            read.description.shouldNotBeNull()
            read.detailUnavailable shouldBe false
            val kept = result.events.single { it.title == "Polkaholix" }
            kept.detailUnavailable shouldBe true
            kept.description.shouldBeNull()
            kept.artists.map { it.name } shouldContainExactly listOf("Polkaholix")
        }
}
