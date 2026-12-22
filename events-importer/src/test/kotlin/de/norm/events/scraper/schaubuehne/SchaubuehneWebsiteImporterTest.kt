package de.norm.events.scraper.schaubuehne

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class SchaubuehneWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = SchaubuehneWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.schaubuehne.de/de/spielplan/programm.html"
    private val stereophonic = "https://www.schaubuehne.de/de/produktionen/stereophonic.html"
    private val stereophonicEn = "https://www.schaubuehne.de/en/productions/stereophonic.html"

    private fun month(
        offset: Int,
        last: String
    ) = "$sourceUrl?ajax=1&offset=$offset&letzterTermin=$last"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.postForm(month(0, "0"), emptyMap()) } returns fixtureText("schaubuehne/schaubuehne-programm-0.html")
        coEvery { htmlFetcher.postForm(month(1, "1798736400"), emptyMap()) } returns fixtureText("schaubuehne/schaubuehne-programm-1.html")
        coEvery { htmlFetcher.postForm(month(2, "1801420200"), emptyMap()) } returns fixtureText("schaubuehne/schaubuehne-programm-2.html")
        coEvery { htmlFetcher.postForm(month(3, "1803834000"), emptyMap()) } returns "ende erreicht."
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(stereophonic) } returns fixtureDocument("schaubuehne/schaubuehne-stereophonic.html", stereophonic)
        coEvery { htmlFetcher.fetchDocument(stereophonicEn) } returns fixtureDocument("schaubuehne/schaubuehne-stereophonic-en.html", stereophonicEn)
    }

    @Test
    fun `walks the months until the site says it reached the end`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 88
            result.complete shouldBe true
            coVerify(exactly = 1) { htmlFetcher.postForm(month(3, "1803834000"), emptyMap()) }
        }

    @Test
    fun `reads each production page and its English page once for all its performances`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val performances = result.events.filter { it.sourceUrl == stereophonic }
            performances shouldHaveSize 10
            performances.forEach {
                it.description.shouldNotBeNull() shouldStartWith "Ein Tonstudio in Kalifornien"
                it.descriptionAlt.shouldNotBeNull() shouldStartWith "A recording studio in California"
            }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(stereophonic) }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(stereophonicEn) }
        }

    @Test
    fun `keeps the months read when a later one fails, and marks the run incomplete`() =
        runTest {
            coEvery { htmlFetcher.postForm(month(2, "1801420200"), emptyMap()) } throws HttpFetchException(429, month(2, "1801420200"))

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 46
            result.complete shouldBe false
        }

    @Test
    fun `keeps the listing's fields when a production page fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(stereophonic) } throws HttpFetchException(500, stereophonic)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val performance = result.events.first { it.sourceUrl == stereophonic }
            performance.title shouldBe "Stereophonic"
            performance.description.shouldBeNull()
            performance.detailUnavailable shouldBe true
        }
}
