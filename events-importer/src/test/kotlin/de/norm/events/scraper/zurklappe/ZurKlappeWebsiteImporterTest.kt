package de.norm.events.scraper.zurklappe

import de.norm.events.common.ArtistLinkKind
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.time.Instant

class ZurKlappeWebsiteImporterTest {
    private lateinit var importer: ZurKlappeWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://zurklappe.org/events"
    private val nightUrl = "https://zurklappe.org/events/nye"

    @BeforeEach
    fun setUp() {
        importer = ZurKlappeWebsiteImporter(htmlFetcher)
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("zurklappe/zurklappe-overview.html", sourceUrl),
                etag = "\"abc123\"",
                lastModified = "Mon, 28 Sep 2026 10:00:00 GMT"
            )
    }

    @Test
    fun `importEvents returns the scraped programme`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 2
        }

    @Test
    fun `a night without DJs causes no second request`() =
        runTest {
            importer.importEvents(sourceUrl)

            coVerify(exactly = 0) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `a night with DJs takes their links from its own page`() =
        runTest {
            listNightWithDjs()
            coEvery { htmlFetcher.fetchDocument(nightUrl) } returns fixtureDocument("zurklappe/zurklappe-event-nye-2026.html", nightUrl)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val artists = result.events.single().artists
            artists.map { it.name to it.links[ArtistLinkKind.SOUNDCLOUD] } shouldBe
                listOf("David Silver" to "https://soundcloud.com/silver88", "Marc Brauner" to "https://soundcloud.com/marcbrauner")
        }

    @Test
    fun `a night whose page fails to load is still imported with its DJs`() =
        runTest {
            listNightWithDjs()
            coEvery { htmlFetcher.fetchDocument(nightUrl) } throws IOException("503")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val artist =
                result.events
                    .single()
                    .artists
                    .single()
            artist.name shouldBe "David Silver b2b Marc Brauner"
            artist.setStart shouldBe Instant.parse("2027-01-01T03:30:00Z")
            artist.links.shouldBeEmpty()
        }

    private fun listNightWithDjs() {
        val payload =
            """{"events":[{"slug":"nye","title":"NYE","date":"31.12.2026","time":"23:00",
            "djs":[{"name":"David Silver b2b Marc Brauner","startsAt":"2027-01-01T03:30:00+00:00"}]}]}"""
        val chunk = JsonMapper.builder().build().writeValueAsString(payload)
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = Jsoup.parse("<html><body><script>self.__next_f.push([1,$chunk])</script></body></html>", sourceUrl),
                etag = null,
                lastModified = null
            )
    }
}
