package de.norm.events.scraper.neukoellneroper

import de.norm.events.event.EventType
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
import java.io.IOException

class NeukoellnerOperWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = NeukoellnerOperWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.neukoellneroper.de/spielplan/"
    private val january = "https://www.neukoellneroper.de/spielplan/?month=1"
    private val march = "https://www.neukoellneroper.de/spielplan/?month=3"
    private val page = "https://www.neukoellneroper.de/performance/"

    /** The entry page is read without validators. January and March are served; the other months and productions are empty pages. */
    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(sourceUrl) } returns fixtureDocument("neukoellneroper/neukoellner-oper-spielplan.html", sourceUrl)
        coEvery { htmlFetcher.fetchDocument(january) } returns fixtureDocument("neukoellneroper/neukoellner-oper-month-1.html", january)
        coEvery { htmlFetcher.fetchDocument(march) } returns fixtureDocument("neukoellneroper/neukoellner-oper-month-3.html", march)
        for (slug in listOf("blue-hour", "dark-christmas-david-bowie", "in-bewegung", "dark-schlager")) {
            coEvery { htmlFetcher.fetchDocument("$page$slug/") } returns fixtureDocument("neukoellneroper/neukoellner-oper-$slug.html", "$page$slug/")
        }
        coEvery { htmlFetcher.fetchDocument("https://www.neukoellneroper.de/en/performance/blue-hour/") } returns
            fixtureDocument("neukoellneroper/neukoellner-oper-blue-hour-en.html", "https://www.neukoellneroper.de/en/performance/blue-hour/")
    }

    @Test
    fun `reads every month, gives each performance its production's text and translation, and drops the conference`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 21
            result.events.none { it.sourceUrl == "${page}in-bewegung/" } shouldBe true
            coVerify(exactly = 1) { htmlFetcher.fetchDocument("${page}blue-hour/") }
            val blueHour = result.events.filter { it.sourceUrl == "${page}blue-hour/" }
            blueHour.size shouldBe 5
            blueHour.forEach { row ->
                row.description.shouldNotBeNull() shouldStartWith "Blau ist die Weite des Himmels"
                row.descriptionAlt.shouldNotBeNull() shouldStartWith "Blue is the vastness of the sky"
                row.detailUnavailable shouldBe false
            }
            result.events
                .filter { it.sourceUrl == "${page}dark-christmas-david-bowie/" }
                .map { it.eventType }
                .toSet() shouldBe setOf(EventType.CONCERT.name)
        }

    @Test
    fun `flags the rows of a production page that fails and keeps the rest`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument("${page}dark-schlager/") } throws IOException("boom")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.filter { it.sourceUrl == "${page}dark-schlager/" }.all { it.detailUnavailable } shouldBe true
            result.events.first { it.sourceUrl == "${page}blue-hour/" }.detailUnavailable shouldBe false
        }
}
