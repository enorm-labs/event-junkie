package de.norm.events.scraper.twerk

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant

class TWerkWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = TWerkWebsiteImporter(htmlFetcher, Clock.fixed(Instant.parse("2026-12-14T12:00:00Z"), BERLIN))
    private val sourceUrl = "https://www.t-werk.de/"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(fixtureDocument("twerk/twerk-programm.html", sourceUrl), etag = null, lastModified = null)
        // Every other production reads the TOYO page, whose dates do not match theirs, so it names no house for them.
        coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("twerk/twerk-toyo.html", firstArg()) }
        for (slug in listOf("murmels-reise", "wow")) {
            coEvery { htmlFetcher.fetchDocument(match { it.endsWith("/$slug") }) } answers { fixtureDocument("twerk/twerk-$slug.html", firstArg()) }
        }
    }

    @Test
    fun `drops the dates its production page places in the Waschhaus Arena`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.filter { it.sourceUrl.endsWith("/wow") }.shouldBeEmpty()
            result.events shouldHaveSize 44
        }

    @Test
    fun `fills a date at the house from its production page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val dates = result.events.filter { it.sourceUrl.endsWith("/murmels-reise") }
            dates shouldHaveSize 3
            dates.forEach {
                it.eventType shouldBe EventType.SHOW.name
                it.pricePresale shouldBe BigDecimal("9")
                it.priceBoxOffice shouldBe BigDecimal("10")
            }
        }
}
