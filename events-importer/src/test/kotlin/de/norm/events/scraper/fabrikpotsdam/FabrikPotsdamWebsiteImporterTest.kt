package de.norm.events.scraper.fabrikpotsdam

import de.norm.events.event.EventType
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate

class FabrikPotsdamWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = FabrikPotsdamWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.fabrikpotsdam.de/spielplan"
    private val fragments = "https://www.fabrikpotsdam.de/event/1894"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(fixtureDocument("fabrikpotsdam/fabrikpotsdam-spielplan.html", sourceUrl), etag = null, lastModified = null)
        // Page 2 links page 3; the last page's fixture stands in for it, so the walk ends there.
        coEvery { htmlFetcher.fetchDocument("$sourceUrl?page=2") } answers { fixtureDocument("fabrikpotsdam/fabrikpotsdam-spielplan-2.html", firstArg()) }
        coEvery { htmlFetcher.fetchDocument("$sourceUrl?page=3") } answers { fixtureDocument("fabrikpotsdam/fabrikpotsdam-spielplan-10.html", firstArg()) }
        coEvery { htmlFetcher.fetchDocument(match { it.contains("/event/") }) } answers
            { fixtureDocument("fabrikpotsdam/fabrikpotsdam-fragments-of-the-future.html", firstArg()) }
        coEvery { htmlFetcher.fetchDocument("https://www.fabrikpotsdam.de/event/1900") } answers
            { fixtureDocument("fabrikpotsdam/fabrikpotsdam-in-the-glow.html", firstArg()) }
    }

    @Test
    fun `folds the exhibition days of every page into one run per room`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.complete shouldBe true
            val runs = result.events.filter { it.sourceUrl.endsWith("/event/1900") }
            runs shouldHaveSize 1
            val run = runs.single()
            run.sourceId shouldBe "fabrik_potsdam:1900-fabrikcafe"
            run.eventType shouldBe EventType.EXHIBITION.name
            run.eventDate shouldBe LocalDate.of(2027, 1, 9)
            run.endDate shouldBe LocalDate.of(2027, 1, 16)
            run.free shouldBe true
        }

    @Test
    fun `drops a date its event page places at the Waschhaus`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.filter { it.sourceUrl == fragments }.shouldBeEmpty()
        }

    @Test
    fun `keeps a date whose event page fails, without the page's fields`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument("https://www.fabrikpotsdam.de/event/1897") } throws HttpFetchException(500, "x")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val date = result.events.first { it.sourceUrl.endsWith("/event/1897") }
            date.detailUnavailable shouldBe true
            date.description.shouldBeNull()
        }
}
