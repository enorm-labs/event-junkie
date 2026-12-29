package de.norm.events.scraper.stachelschweine

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate

class StachelschweineWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = StachelschweineWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://diestachelschweine.de/spielplan"
    private val base = "https://diestachelschweine.de/programm-details/"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("stachelschweine/stachelschweine-spielplan.html", sourceUrl),
                etag = "\"st\"",
                lastModified = null
            )
        coEvery { htmlFetcher.fetchDocument(match { it.startsWith(base) }) } answers
            { fixtureDocument("stachelschweine/stachelschweine-programm-letzte-tage.html", firstArg()) }
        stubFetcher("${base}elefantenrunde3" to "stachelschweine/stachelschweine-programm-elefantenrunde.html", fetcher = htmlFetcher)
    }

    @Test
    fun `reads each programme page once and applies it to its performances`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 133
            result.etag shouldBe "\"st\""
            result.events
                .first()
                .description
                .shouldNotBeNull() shouldStartWith "Der nächste deutsche Bundestag"
            result.events
                .map { it.sourceUrl }
                .distinct()
                .forEach { url -> coVerify(exactly = 1) { htmlFetcher.fetchDocument(url) } }
        }

    @Test
    fun `types a guest podcast by its page's heading and bills its hosts`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val podcast = result.events.first { it.eventDate == LocalDate.of(2027, 3, 21) }
            podcast.title shouldBe "Die Elefantenrunde mit Hajo Schumacher & Frank Stauss"
            podcast.eventType shouldBe "READING"
            podcast.artists.map { it.name } shouldContainExactly listOf("Hajo Schumacher", "Frank Stauss")
        }

    @Test
    fun `keeps the listing's fields when a programme page fails`() =
        runTest {
            val page = "${base}litti-macht-theater"
            coEvery { htmlFetcher.fetchDocument(page) } throws HttpFetchException(500, page)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val guest = result.events.single { it.sourceUrl == page }
            guest.description.shouldBeNull()
            guest.detailUnavailable shouldBe true
        }
}
