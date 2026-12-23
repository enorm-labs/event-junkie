package de.norm.events.scraper.tdberlin

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class TdBerlinWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = TdBerlinWebsiteImporter(apiClient, htmlFetcher)
    private val feedUrl = "https://td.berlin/spielplan.ics"
    private val paradIce = "https://td.berlin/stuecke/parad-ice"

    @BeforeEach
    fun setUp() {
        coEvery { apiClient.fetchJson(feedUrl) } returns fixtureText("tdberlin/tdberlin-spielplan.ics")
        coEvery { htmlFetcher.fetchDocument(any()) } answers
            { fixtureDocument("tdberlin/tdberlin-spucken-wir-auf-hegel.html", firstArg()) }
        coEvery { htmlFetcher.fetchDocument(paradIce) } returns fixtureDocument("tdberlin/tdberlin-parad-ice.html", paradIce)
    }

    @Test
    fun `reads each play page once for all its performances`() =
        runTest {
            val result = importer.importEvents(feedUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 18
            val performances = result.events.filter { it.sourceUrl == paradIce }
            performances.size shouldBe 8
            performances.forEach { it.description.shouldNotBeNull() }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(paradIce) }
        }

    @Test
    fun `stores a performance the page states as scheduled, whatever its text says`() =
        runTest {
            val page = "https://td.berlin/stuecke/wer-nicht-gegen-sich-selbst-denkt-denkt-ueberhaupt-nicht-abwesenheitserfahrungen"
            coEvery { htmlFetcher.fetchDocument(page) } returns fixtureDocument("tdberlin/tdberlin-wer-nicht-gegen-sich-selbst-denkt.html", page)

            val result = importer.importEvents(feedUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val performances = result.events.filter { it.sourceUrl == page }
            performances.size shouldBe 4
            performances.forEach {
                it.description.shouldNotBeNull() shouldContain "findet nicht statt"
                it.statusStated shouldBe true
                it.toEventEntity(venueId = 1L, venueSlug = "td-berlin", eventSourceId = 1L).status shouldBe "SCHEDULED"
            }
        }

    @Test
    fun `keeps the feed's fields when a play page fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(paradIce) } throws HttpFetchException(500, paradIce)

            val result = importer.importEvents(feedUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val performance = result.events.first { it.sourceUrl == paradIce }
            performance.subtitle shouldBe "eine Klima-Fiktion von Post Theater"
            performance.description.shouldBeNull()
            performance.detailUnavailable shouldBe true
        }
}
