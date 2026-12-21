package de.norm.events.scraper.berlinerensemble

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

class BerlinerEnsembleWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = BerlinerEnsembleWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.berliner-ensemble.de/spielplan"
    private val page1 = "https://www.berliner-ensemble.de/spielplan?page=1"
    private val drei = "https://www.berliner-ensemble.de/inszenierung/drei-schwestern"
    private val three = "https://www.berliner-ensemble.de/en/production/three-sisters-drei-schwestern"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("berlinerensemble/berliner-ensemble-spielplan.html", sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(page1) } returns fixtureDocument("berlinerensemble/berliner-ensemble-spielplan-page3.html", page1)
        coEvery { htmlFetcher.fetchDocument(drei) } returns fixtureDocument("berlinerensemble/berliner-ensemble-drei-schwestern.html", drei)
        coEvery { htmlFetcher.fetchDocument(three) } returns fixtureDocument("berlinerensemble/berliner-ensemble-three-sisters.html", three)
    }

    @Test
    fun `follows the next page and gives each performance its production's text, image and translation`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(page1) }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(drei) }
            val play = result.events.first { it.title == "Drei Schwestern" }
            play.description.shouldNotBeNull() shouldStartWith "In der Welt der drei Schwestern"
            play.descriptionAlt.shouldNotBeNull() shouldStartWith "In the world of the three sisters"
            play.imageUrl shouldBe "https://www.berliner-ensemble.de/sites/default/files/2026-04/Opener_Schwestern_web.jpg"
        }
}
