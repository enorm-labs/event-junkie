package de.norm.events.scraper

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Unit tests for [AbstractJsonApiImporter], on a synthetic body: its event ids, comma-separated. */
class AbstractJsonApiImporterTest {
    private val apiClient: ApiClient = mockk()
    private val sourceUrl = "https://venue.example/api/events"

    private fun scrape(
        json: String,
        url: String
    ): List<ScrapedEvent> = json.split(',').map { ScrapedEvent(title = it, eventDate = LocalDate.of(2026, 10, 1), sourceUrl = url, sourceId = it) }

    private inner class Venue : AbstractJsonApiImporter(apiClient, "Venue", ::scrape) {
        override val eventSource: EventSource = EventSource.FESTSAAL

        override fun requestUrl(url: String): String = "$url?limit=100"
    }

    /** Links each event to `<url>/<sourceId>` and reads that page into its description; the page of `b` fails. */
    private inner class VenueWithPages :
        AbstractJsonApiImporter(apiClient, "Venue", { json, url -> scrape(json, url).map { it.copy(sourceUrl = "$url/${it.sourceId}") } }) {
        override val eventSource: EventSource = EventSource.FESTSAAL
        override val eventPages: JsonEventPages =
            JsonEventPages({ url -> if (url.endsWith("b")) error("page down") else Jsoup.parse("<p>about $url</p>", url) }, setOf(ScrapedField.DESCRIPTION)) {
                event,
                document
                ->
                event.copy(description = document.text())
            }
    }

    @Test
    fun `fetches the request URL, passes the configured URL to the scraper, and returns no validators`() =
        runTest {
            coEvery { apiClient.fetchJson("$sourceUrl?limit=100") } returns "a,b"

            val result = Venue().importEvents(sourceUrl, etag = "\"v1\"", lastModified = null).shouldBeInstanceOf<ImportResult.Success>()

            result.events.map { it.sourceId } shouldContainExactly listOf("a", "b")
            result.events.map { it.sourceUrl }.distinct() shouldContainExactly listOf(sourceUrl)
            result.etag.shouldBeNull()
            result.complete shouldBe true
        }

    @Test
    fun `reads no event page and can be skipped on validators when no event pages are set`() {
        Venue().fetchesBeyondEntryPage shouldBe false
        VenueWithPages().fetchesBeyondEntryPage shouldBe true
    }

    @Test
    fun `reads each event's page into it, and flags an event whose page fails with the fields the page owns`() =
        runTest {
            coEvery { apiClient.fetchJson(sourceUrl) } returns "a,b"

            val result = VenueWithPages().importEvents(sourceUrl, etag = null, lastModified = null).shouldBeInstanceOf<ImportResult.Success>()

            val (a, b) = result.events
            a.description shouldBe "about $sourceUrl/a"
            a.detailUnavailable shouldBe false
            b.description.shouldBeNull()
            b.detailUnavailable shouldBe true
            b.detailPageOwns shouldContainExactly setOf(ScrapedField.DESCRIPTION)
        }
}
