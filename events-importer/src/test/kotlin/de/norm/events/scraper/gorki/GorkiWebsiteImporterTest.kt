package de.norm.events.scraper.gorki

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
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

class GorkiWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = GorkiWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.gorki.de/de/spielplan"
    private val hoerrohr = "https://www.gorki.de/de/das-hoerrohr"
    private val hearingTrumpet = "https://www.gorki.de/en/the-hearing-trumpet"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("gorki/gorki-spielplan.html", sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(hoerrohr) } returns fixtureDocument("gorki/gorki-das-hoerrohr.html", hoerrohr)
        coEvery { htmlFetcher.fetchDocument(hearingTrumpet) } returns
            Jsoup.parse(ENGLISH_PAGE, hearingTrumpet)
    }

    @Test
    fun `reads each production page once for its text, image and English text`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val dates = result.events.filter { it.sourceUrl == hoerrohr }
            dates.size shouldBe 9
            dates.forEach {
                it.description.shouldNotBeNull() shouldStartWith "Das Hörrohr von Leonora Carrington"
                it.imageUrl.shouldNotBeNull() shouldStartWith "https://www.gorki.de/api/media/file/"
                it.descriptionAlt shouldBe "The Hearing Trumpet by Leonora Carrington."
            }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(hoerrohr) }
        }

    private companion object {
        const val ENGLISH_PAGE = """<html><body><div class="project-module__y__prose"><p>The Hearing Trumpet by Leonora Carrington.</p></div></body></html>"""
    }
}
