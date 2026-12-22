package de.norm.events.scraper.komoedie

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
import java.io.IOException

class KomoedieWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = KomoedieWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.komoedie-berlin.de/spielplan/index.html"
    private val june = "https://www.komoedie-berlin.de/spielplan/juni-2027.html"
    private val raub = "https://www.komoedie-berlin.de/produktionen/der-raub-der-sabinerinnen-2.html"
    private val nutcracker = "https://www.komoedie-berlin.de/produktionen/nussknacker-und-maeusekoenig.html"

    /** The entry page serves May, whose next link is June; June serves the last month, which links none. */
    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("komoedie/komoedie-mai-2027.html", sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(june) } returns fixtureDocument("komoedie/komoedie-dezember-2027.html", june)
        coEvery { htmlFetcher.fetchDocument(raub) } returns fixtureDocument("komoedie/komoedie-der-raub-der-sabinerinnen.html", raub)
        coEvery { htmlFetcher.fetchDocument(nutcracker) } returns fixtureDocument("komoedie/komoedie-nussknacker-und-maeusekoenig.html", nutcracker)
    }

    @Test
    fun `walks the months to the last and gives each performance its production's text, reading each page once`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 18
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(june) }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(raub) }
            val opening = result.events.filter { it.sourceUrl == raub }
            opening.size shouldBe 4
            opening.forEach { row ->
                row.description.shouldNotBeNull() shouldStartWith "Die neue Komödie am Kurfürstendamm"
                row.imageUrl.shouldNotBeNull() shouldStartWith "https://www.komoedie-berlin.de/uploads/"
                row.detailUnavailable shouldBe false
            }
        }

    @Test
    fun `flags the rows of a production page that fails and keeps the rest`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(nutcracker) } throws IOException("boom")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 18
            result.events.filter { it.sourceUrl == nutcracker }.all { it.detailUnavailable } shouldBe true
            result.events.first { it.sourceUrl == raub }.detailUnavailable shouldBe false
        }
}
