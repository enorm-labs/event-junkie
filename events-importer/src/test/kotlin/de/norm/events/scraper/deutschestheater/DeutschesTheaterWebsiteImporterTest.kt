package de.norm.events.scraper.deutschestheater

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class DeutschesTheaterWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = DeutschesTheaterWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.deutschestheater.de/programm/spielplan"
    private val spirit = "https://www.deutschestheater.de/programm/produktionen/spirit-and-the-dust"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("deutschestheater/deutschestheater-spielplan.html", sourceUrl),
                etag = null,
                lastModified = null
            )
        coEvery { htmlFetcher.fetchDocument(any()) } answers
            { fixtureDocument("deutschestheater/deutschestheater-rosa-luxemburg.html", firstArg()) }
        coEvery { htmlFetcher.fetchDocument(spirit) } returns fixtureDocument("deutschestheater/deutschestheater-spirit-and-the-dust.html", spirit)
    }

    @Test
    fun `reads each production page once for all its performances`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val performances = result.events.filter { it.sourceUrl == spirit }
            performances.size shouldBe 2
            performances.forEach { it.description.shouldNotBeNull() shouldStartWith "Hope Foster ist" }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(spirit) }
        }

    @Test
    fun `keeps the listing's fields when a production page fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(spirit) } throws HttpFetchException(500, spirit)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val performance = result.events.first { it.sourceUrl == spirit }
            performance.title shouldBe "Spirit And The Dust"
            performance.description.shouldBeNull()
            performance.detailUnavailable shouldBe true
        }
}
