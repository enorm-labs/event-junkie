package de.norm.events.scraper.sophiensaele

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
import java.math.BigDecimal
import java.time.LocalTime

class SophiensaeleWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = SophiensaeleWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://sophiensaele.com/de"
    private val clowns = "https://sophiensaele.com/de/stueck/clowns-in-flames"
    private val clownsEn = "https://sophiensaele.com/en/stueck/clowns-in-flames"
    private val dictee = "https://tanztage.sophiensaele.com/de/stueck/dictee"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("sophiensaele/sophiensaele-home.html", sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(clowns) } returns fixtureDocument("sophiensaele/sophiensaele-clowns-in-flames.html", clowns)
        coEvery { htmlFetcher.fetchDocument(clownsEn) } returns fixtureDocument("sophiensaele/sophiensaele-clowns-in-flames-en.html", clownsEn)
    }

    @Test
    fun `gives each performance its production's text, run time, prices and translation, reading each page once`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 50
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(clowns) }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(clownsEn) }
            val clownsRows = result.events.filter { it.sourceUrl == clowns }
            clownsRows.size shouldBe 4
            clownsRows.forEach { row ->
                row.description.shouldNotBeNull() shouldStartWith "Dieses Krankenhaus haben die Clowns übernommen"
                row.descriptionAlt.shouldNotBeNull() shouldStartWith "The clowns have taken over"
                row.endTime shouldBe LocalTime.of(20, 0)
                row.endDate shouldBe row.eventDate
                row.pricePresale shouldBe BigDecimal("10")
                row.detailUnavailable shouldBe false
            }
        }

    @Test
    fun `flags the rows of a production page that fails and keeps the rest`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(dictee) } throws IOException("boom")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 50
            result.events.filter { it.sourceUrl == dictee }.forEach { it.detailUnavailable shouldBe true }
            result.events.first { it.sourceUrl == clowns }.detailUnavailable shouldBe false
        }
}
