package de.norm.events.scraper.bflat

import de.norm.events.common.BERLIN
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.ZonedDateTime

class BFlatWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val clock = Clock.fixed(ZonedDateTime.of(2026, 12, 30, 12, 0, 0, 0, BERLIN).toInstant(), BERLIN)
    private val importer = BFlatWebsiteImporter(htmlFetcher, clock)
    private val sourceUrl = "https://b-flat-berlin.de/events"

    private val denimUrl = "$sourceUrl/gyb4lhmmebe89bd-5m6z2-wedje"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("bflat/bflat-overview.html", sourceUrl),
                etag = "\"abc\"",
                lastModified = "Wed, 30 Dec 2026 10:00:00 GMT"
            )
        coEvery { htmlFetcher.fetchDocument(any()) } returns Jsoup.parse("<html><body></body></html>", sourceUrl)
        stubFetcher(denimUrl to "bflat/bflat-event-emily-intsiful.html", fetcher = htmlFetcher)
    }

    @Test
    fun `imports the upcoming concerts with the page's validators and each event's page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 29
            result.etag shouldBe "\"abc\""
            val denim = result.events.single { it.sourceUrl == denimUrl }
            denim.priceBoxOffice shouldBe BigDecimal("30")
            denim.genre shouldBe "Afrojazz, Soul"
            denim.detailUnavailable shouldBe false
            coVerify(exactly = 29) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `flags a concert whose page fails, so the stored blurb and price stay`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(denimUrl) } throws IllegalStateException("boom")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val denim = result.events.single { it.sourceUrl == denimUrl }
            denim.detailUnavailable shouldBe true
            denim.description.shouldBeNull()
        }
}
