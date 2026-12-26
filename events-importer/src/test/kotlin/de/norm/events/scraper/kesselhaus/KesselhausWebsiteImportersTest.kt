package de.norm.events.scraper.kesselhaus

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class KesselhausWebsiteImportersTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val url = "https://www.kesselhaus.net/de/calendar"

    @Test
    fun `passes NotModified through`() =
        runTest {
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns FetchResult.NotModified

            KesselhausWebsiteImporter(htmlFetcher).importEvents(url).shouldBeInstanceOf<ImportResult.NotModified>()
        }

    @Test
    fun `returns no events for an empty calendar`() =
        runTest {
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse("<html><body></body></html>", url), etag = null, lastModified = null)

            val result = MaschinenhausWebsiteImporter(htmlFetcher).importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldBe emptyList()
        }

    @Test
    fun `takes prices from each event's own page and drops a gala its page closes to the public (#7375)`() =
        runTest {
            val clock = Clock.fixed(Instant.parse("2026-11-01T08:00:00Z"), ZoneId.of("Europe/Berlin"))
            val importer =
                object : AbstractKesselhausRoomImporter(htmlFetcher, KesselhausRoom.KESSELHAUS, KesselhausCalendarScraper(KesselhausRoom.KESSELHAUS, clock)) {}
            coEvery { htmlFetcher.fetch(url, any(), any(), any()) } returns
                FetchResult.Success(document = fixtureDocument("kesselhaus/kesselhaus-calendar-2026-12.html", url), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument("$url/-OglEjFLhykTpmEqlg5j") } returns
                fixtureDocument("kesselhaus/kesselhaus-event-orden-ogan.html", "$url/-OglEjFLhykTpmEqlg5j")
            coEvery { htmlFetcher.fetchDocument("$url/-P43SLzoIZLz7dSwgTF8") } returns
                fixtureDocument("kesselhaus/kesselhaus-event-most-wanted.html", "$url/-P43SLzoIZLz7dSwgTF8")

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.none { it.title == "Most Wanted: Music" } shouldBe true
            result.events.single { it.title == "Orden Ogan" }.pricePresale shouldBe BigDecimal("49.85")
        }

    @Test
    fun `each importer names its own source and reads beyond the entry page`() {
        val kesselhaus = KesselhausWebsiteImporter(htmlFetcher)
        val maschinenhaus = MaschinenhausWebsiteImporter(htmlFetcher)

        kesselhaus.eventSource shouldBe EventSource.KESSELHAUS
        maschinenhaus.eventSource shouldBe EventSource.MASCHINENHAUS
        kesselhaus.listsWholeProgramme shouldBe true
        kesselhaus.fetchesBeyondEntryPage shouldBe true
    }
}
