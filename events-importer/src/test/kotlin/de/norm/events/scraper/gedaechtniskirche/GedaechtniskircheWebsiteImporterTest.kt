package de.norm.events.scraper.gedaechtniskirche

import de.norm.events.event.EventType
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalTime

class GedaechtniskircheWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = GedaechtniskircheWebsiteImporter(htmlFetcher)
    private val url = "https://www.gedaechtniskirche-berlin.de/programm/veranstaltungsueberblick/online-kalender"
    private val eventPage = "https://www.gedaechtniskirche-berlin.de/programm/veranstaltungsueberblick/veranstaltung/"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
            FetchResult.Success(fixtureDocument("gedaechtniskirche/gedaechtniskirche-kalender.html", url), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(match { it.startsWith(eventPage) }) } answers
            { fixtureDocument("gedaechtniskirche/gedaechtniskirche-kali-malone.html", firstArg()) }
    }

    @Test
    fun `reads the calendar and each kept event's page`() =
        runTest {
            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 5
            result.events.forEach { it.doorsTime shouldBe LocalTime.of(19, 0) }
            coVerify(exactly = 5) { htmlFetcher.fetchDocument(match { it.startsWith(eventPage) }) }
            // One night of CTM is a concert, though its title names the festival.
            result.events
                .filter { "CTM" in it.title }
                .map { it.resolvedEventType() }
                .distinct() shouldBe listOf(EventType.CONCERT)
        }

    @Test
    fun `keeps the listing's fields when an event page fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(match { "/43114116?" in it }) } answers { throw HttpFetchException(500, firstArg()) }

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val felix = result.events.single { it.sourceId == "gedaechtniskirche:43114116" }
            felix.description.shouldBeNull()
            felix.detailUnavailable shouldBe true
        }
}
