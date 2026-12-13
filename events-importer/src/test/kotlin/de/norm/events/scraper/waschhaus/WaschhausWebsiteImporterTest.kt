package de.norm.events.scraper.waschhaus

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** Unit tests for [WaschhausWebsiteImporter], with the saved list and event pages behind mocked fetchers. */
class WaschhausWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = WaschhausWebsiteImporter(apiClient, htmlFetcher)

    @Test
    fun `importEvents posts one page after another and reads each event's own page`() =
        runTest {
            coEvery { apiClient.postJson(ENDPOINT, match { "\"offset\":0," in it }) } returns fixtureText("waschhaus/waschhaus-events.json")
            coEvery { apiClient.postJson(ENDPOINT, match { "\"offset\":120," in it }) } returns SECOND_PAGE
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(NOTWIST) } returns fixtureDocument("waschhaus/waschhaus-the-notwist.html", NOTWIST)
            coEvery { htmlFetcher.fetchDocument(MITTERMEIER) } throws IllegalStateException("page down")

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 105
            result.events.single { it.sourceId == "waschhaus:9999" }.title shouldBe "Letzte Seite"
            result.events
                .single { it.sourceUrl == NOTWIST }
                .description
                .orEmpty() shouldContain "News from Planet Zombie"
            val failed = result.events.single { it.sourceUrl == MITTERMEIER }
            failed.detailUnavailable shouldBe true
            failed.description.shouldBeNull()
            coVerify(exactly = 2) { apiClient.postJson(ENDPOINT, any()) }
        }

    @Test
    fun `an empty list is an empty success`() =
        runTest {
            coEvery { apiClient.postJson(ENDPOINT, any()) } returns """{"jsonrpc":"2.0","id":1,"result":{"events":[],"has_more":false}}"""

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }

    private companion object {
        const val LISTING = "https://www.waschhaus.de/veranstaltungen"
        const val ENDPOINT = "https://www.waschhaus.de/theme_prime_waschhaus/events"
        const val NOTWIST = "https://www.waschhaus.de/veranstaltungen/the-notwist-13-01-2027"
        const val MITTERMEIER = "https://www.waschhaus.de/veranstaltungen/michael-mittermeier-26-01-2027"

        const val SECOND_PAGE =
            """{"jsonrpc":"2.0","id":1,"result":{"events":[{"id":9999,"name":"Letzte Seite","date_begin":"2028-06-01 18:00:00",
              "location":"Saal","event_type":{"name":"Konzert"},"url":"/veranstaltungen/letzte-seite"}],"has_more":false,"next_offset":121}}"""
    }
}
