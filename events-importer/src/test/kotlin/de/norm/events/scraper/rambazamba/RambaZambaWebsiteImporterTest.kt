package de.norm.events.scraper.rambazamba

import de.norm.events.common.BERLIN
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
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
import java.time.Clock
import java.time.ZonedDateTime

class RambaZambaWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val clock = Clock.fixed(ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, BERLIN).toInstant(), BERLIN)
    private val importer = RambaZambaWebsiteImporter(htmlFetcher, clock)
    private val sourceUrl = "https://www.rambazamba-theater.de/de/spielplan"
    private val rocky = "https://www.rambazamba-theater.de/de/spielplan/the-rocky-horror-drag-show-22-12-2026"
    private val rockyEnglish = "https://www.rambazamba-theater.de/en/spielplan/the-rocky-horror-drag-show-22-12-2026"
    private val kasimir = "https://www.rambazamba-theater.de/de/spielplan/kasimir-und-karoline-16-01-2027"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("rambazamba/rambazamba-spielplan.html", sourceUrl),
                etag = null,
                lastModified = null
            )
        coEvery { htmlFetcher.fetchDocument(any()) } answers
            { fixtureDocument("rambazamba/rambazamba-drag-it-up.html", firstArg()) }
        coEvery { htmlFetcher.fetchDocument(rocky) } returns fixtureDocument("rambazamba/rambazamba-rocky-horror-drag-show.html", rocky)
        coEvery { htmlFetcher.fetchDocument(rockyEnglish) } returns
            fixtureDocument("rambazamba/rambazamba-rocky-horror-drag-show-en.html", rockyEnglish)
        coEvery { htmlFetcher.fetchDocument(kasimir) } returns fixtureDocument("rambazamba/rambazamba-kasimir-und-karoline.html", kasimir)
    }

    @Test
    fun `reads one page per production for all its performances, and its English twin`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 20
            val kasimirs = result.events.filter { it.sourceUrl.contains("/kasimir-und-karoline-") }
            kasimirs.size shouldBe 7
            kasimirs.forEach { it.description.shouldNotBeNull() shouldContain "Sehnsucht" }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(kasimir) }
            coVerify(exactly = 0) { htmlFetcher.fetchDocument("https://www.rambazamba-theater.de/de/spielplan/kasimir-und-karoline-17-01-2027") }
            val show = result.events.first { it.sourceUrl == rocky }
            show.subtitle shouldBe "von Richard O’Brien in einer Fassung des RambaZamba Theaters"
            show.descriptionAlt.shouldNotBeNull() shouldContain "A young conservative couple"
            val premiere = kasimirs.first()
            premiere.subtitle shouldBe "Premiere · Ödön von Horváth in einer Fassung des RambaZamba Theaters"
        }

    @Test
    fun `keeps the listing's fields when a production page fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(rocky) } throws HttpFetchException(500, rocky)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val show = result.events.first { it.sourceUrl == rocky }
            show.title shouldBe "The Rocky Horror Drag Show"
            show.description.shouldBeNull()
            show.detailUnavailable shouldBe true
        }

    @Test
    fun `drops every performance of the guest run in the Prater, which the Volksbühne Prater imports`() =
        runTest {
            val wednesday = Clock.fixed(ZonedDateTime.of(2026, 12, 30, 12, 0, 0, 0, BERLIN).toInstant(), BERLIN)
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("rambazamba/rambazamba-spielplan-prater.html", sourceUrl),
                    etag = null,
                    lastModified = null
                )
            coEvery { htmlFetcher.fetchDocument(match { it.contains("/de/spielplan/die-reise-ans-ende-der-komoedie") }) } answers
                { fixtureDocument("rambazamba/rambazamba-reise-ans-ende-der-komoedie.html", firstArg()) }

            val listing = fixtureDocument("rambazamba/rambazamba-spielplan-prater.html", sourceUrl)
            RambaZambaSpielplanScraper(wednesday).scrape(listing, sourceUrl).count { it.sourceUrl.contains("/die-reise-ans-ende-der-komoedie") } shouldBe 15

            val result = RambaZambaWebsiteImporter(htmlFetcher, wednesday).importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.filter { it.sourceUrl.contains("/die-reise-ans-ende-der-komoedie") }.shouldBeEmpty()
            result.events.shouldNotBeEmpty()
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(match { it.contains("/de/spielplan/die-reise-ans-ende-der-komoedie") }) }
        }
}
