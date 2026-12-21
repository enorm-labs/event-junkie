package de.norm.events.scraper.chamaeleon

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

class ChamaeleonWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = ChamaeleonWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://chamaeleonberlin.com/de/spielplan/"
    private val kintsugi = "https://chamaeleonberlin.com/de/shows/kintsugi-berlin/"
    private val kintsugiEn = "https://chamaeleonberlin.com/en/shows/kintsugi-berlin/"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("chamaeleon/chamaeleon-spielplan.html", sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(kintsugi) } returns fixtureDocument("chamaeleon/chamaeleon-kintsugi.html", kintsugi)
        coEvery { htmlFetcher.fetchDocument(kintsugiEn) } returns fixtureDocument("chamaeleon/chamaeleon-kintsugi-en.html", kintsugiEn)
    }

    @Test
    fun `gives a run the text, the image and the English text of its show page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val run = result.events.single { it.title == "Kintsugi" }
            run.description.shouldNotBeNull() shouldStartWith "2026 feiert"
            run.descriptionAlt.shouldNotBeNull() shouldStartWith "2026 sees"
            run.imageUrl shouldBe "https://chamaeleonberlin.com/wp-content/uploads/2026/04/Kintsugi-KV-2000-x-2000.png"
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(kintsugi) }
        }
}
