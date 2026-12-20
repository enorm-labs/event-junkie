package de.norm.events.scraper.metropol

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

/**
 * Unit tests for [MetropolWebsiteImporter].
 *
 * Only the detail pages captured as fixtures are stubbed; every other detail fetch throws,
 * exercising the base class's degrade-to-overview fallback.
 */
class MetropolWebsiteImporterTest {
    private lateinit var importer: MetropolWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://metropol-berlin.de/events/"

    /** Detail fixtures keyed by the slug of the page they were captured from. */
    private val detailFixtures =
        mapOf(
            "2026-12-10-zebrahead" to "zebrahead",
            "2026-12-27-nackt-schlager-ball" to "nackt-schlager-ball",
            "2027-01-08-berlin-bowie-fest-2027" to "berlin-bowie-fest",
            "2027-01-16-zsongo-x-close-friends" to "zsongo",
            "2027-01-29-abomination" to "abomination",
            "2027-02-02-adela" to "adela",
            "2027-02-05-spite-emmure" to "spite-emmure",
            "2027-09-10-kolja-goldstein" to "kolja-goldstein",
            "2027-10-17-kovacs" to "kovacs"
        )

    @BeforeEach
    fun setUp() {
        importer = MetropolWebsiteImporter(htmlFetcher)

        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("metropol/metropol-overview.html", sourceUrl),
                etag = "\"abc123\"",
                lastModified = "Sat, 01 Aug 2026 10:00:00 GMT"
            )

        // Unstubbed detail pages fail, so most events fall back to their overview data.
        coEvery { htmlFetcher.fetchDocument(any()) } throws IllegalStateException("no fixture")
        detailFixtures.forEach { (slug, fixture) ->
            stubFetcher("https://metropol-berlin.de/event/$slug/" to "metropol/metropol-detail-$fixture.html", fetcher = htmlFetcher)
        }
    }

    @Test
    fun `importEvents extracts all events from fixture`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 41
        }

    @Test
    fun `importEvents returns empty list for a page without an event list`() =
        runTest {
            val emptyDoc = Jsoup.parse("<html><body><div id='em-wrapper'></div></body></html>", sourceUrl)
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(document = emptyDoc, etag = null, lastModified = null)

            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 0
        }

    @Test
    fun `merges the detail page over the listing while keeping the listing's type and support acts`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            val zebrahead = result.events.first { it.sourceId == "metropol:2026-12-10-zebrahead" }

            // Detail-only fields.
            zebrahead.promoters shouldBe listOf("Trinity Music")
            zebrahead.imageUrl shouldBe "https://metropol-berlin.de/wp-content/uploads/2025/12/2026-12-10-zebraheadlive-metropol-berlin.webp"
            zebrahead.doorsTime shouldBe LocalTime.of(19, 0)
            zebrahead.subtitle shouldBe "DRUNK AND SH*TTY IN EVERY CITY"
            zebrahead.description!!.isNotBlank() shouldBe true
            // Listing-only fields: the detail page carries no category, and the roster takes the listing's support line.
            zebrahead.eventType shouldBe "CONCERT"
            zebrahead.artists.map { it.name } shouldBe listOf("zebrahead", "Punkrock Factory")
        }

    @Test
    fun `takes the presale price from the detail page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.first { it.sourceId == "metropol:2027-01-29-abomination" }.pricePresale shouldBe BigDecimal("18")
            result.events.count { it.pricePresale != null } shouldBe 1
        }

    @Test
    fun `bills no act on a party night`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            val party = result.events.first { it.sourceId == "metropol:2027-01-16-zsongo-x-close-friends" }
            party.eventType shouldBe "PARTY"
            party.artists shouldBe emptyList()
            party.doorsTime shouldBe LocalTime.of(22, 0)
        }

    @Test
    fun `takes the detail page's notice as the status note`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            val spite = result.events.first { it.sourceId == "metropol:2027-02-05-spite-emmure" }
            spite.statusNote!!.contains("Columbia Theater") shouldBe true
            spite.artists.map { it.name } shouldBe listOf("SPITE", "EMMURE", "DISTANT", "MAULED")
        }

    @Test
    fun `falls back to listing data when a detail page cannot be fetched`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            // Blondshell has no detail fixture, so its detail fetch throws.
            val blondshell = result.events.first { it.sourceId == "metropol:2026-12-07-blondshell" }
            blondshell.title shouldBe "Blondshell"
            blondshell.startTime shouldBe LocalTime.of(20, 0)
            blondshell.doorsTime.shouldBeNull()
            blondshell.eventType shouldBe "CONCERT"
            blondshell.artists.map { it.name } shouldBe listOf("Blondshell")
            // A failed page keeps the stored price instead of clearing it.
            blondshell.detailPageOwns shouldContain ScrapedField.PRICES
            // Detail-only fields stay empty rather than aborting the import.
            blondshell.promoters shouldBe emptyList()
            blondshell.imageUrl.shouldBeNull()
        }
}
