package de.norm.events.scraper.insel

import de.norm.events.common.BERLIN
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedField
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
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
import java.time.Clock
import java.time.Instant
import java.time.LocalTime

/**
 * Unit tests for [InselWebsiteImporter].
 *
 * Uses static JSON fixtures and a mocked [ApiClient] for deterministic, offline-safe testing. What
 * matters here is the artefact discovery: the importer must read the page's `staticQueryHashes`,
 * try each candidate in the order Gatsby wrote them, and stop at the first one that is the
 * programme query — skipping the sibling query that publishes the same collection projected down to
 * bare dates — and then read each upcoming night's own page, which holds its text since 2026-12-01 (#5849).
 */
class InselWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val importer = InselWebsiteImporter(apiClient, Clock.fixed(Instant.parse("2026-12-02T09:00:00Z"), BERLIN))
    private val programmeUrl = "https://www.inselberlin.de/"
    private val pageDataUrl = "https://www.inselberlin.de/page-data/index/page-data.json"
    private val sitemapUrl = "https://www.inselberlin.de/sitemap.xml"

    private fun sqUrl(hash: String) = "https://www.inselberlin.de/page-data/sq/d/$hash.json"

    private fun eventPageDataUrl(path: String) = "https://www.inselberlin.de/page-data/kultur/$path/page-data.json"

    @BeforeEach
    fun noSitemap() {
        coEvery { apiClient.fetchJson(sitemapUrl) } returns "<urlset/>"
    }

    /** The 2026-12 listing, its sitemap and two event pages; every other event page answers 404. */
    private fun stubDecemberSite() {
        coEvery { apiClient.fetchJson(pageDataUrl) } returns """{"staticQueryHashes":["352308887","2908940782"]}"""
        coEvery { apiClient.fetchJson(sqUrl("352308887")) } returns
            """{"data":{"allDatoCmsEvent":{"edges":[{"node":{"name":"Fliegende Haie","time":"2026-12-10T19:00:00+01:00","eventType":null}}]}}}"""
        coEvery { apiClient.fetchJson(sqUrl("2908940782")) } returns fixtureText("insel/insel-events-2026-12.json")
        coEvery { apiClient.fetchJson(sitemapUrl) } returns fixtureText("insel/insel-sitemap.xml")
        coEvery { apiClient.fetchJson(match { it.contains("/page-data/kultur/") }) } answers { throw HttpFetchException(404, firstArg()) }
        listOf("10-12-2026-fliegende-haie", "05-12-2026-dead-phoenix-berlin").forEach { path ->
            coEvery { apiClient.fetchJson(eventPageDataUrl(path)) } returns fixtureText("insel/insel-detail-$path.json")
        }
    }

    @Test
    fun `reads each night's text from its own page, since the listing carries none`() =
        runTest {
            stubDecemberSite()

            val events = (importer.importEvents(programmeUrl) as ImportResult.Success).events

            val haie = events.single { it.title == "Fliegende Haie" }
            haie.sourceUrl shouldBe "https://www.inselberlin.de/kultur/10-12-2026-fliegende-haie"
            haie.doorsTime shouldBe LocalTime.of(19, 0)
            haie.startTime shouldBe LocalTime.of(20, 0)
            haie.promoters shouldContainExactly listOf("All Rooms")
            haie.ticketUrl.shouldNotBeNull() shouldStartWith "https://rausgegangen.de/events/fliegende-haie"
            haie.imageUrl.shouldNotBeNull() shouldStartWith "https://www.datocms-assets.com/11551/1774719265-"
            haie.description.shouldNotBeNull() shouldStartWith "Kuck dir die Welt doch an"
            haie.detailUnavailable shouldBe false
        }

    @Test
    fun `finds a sold-out night's page by the path it was published under`() =
        runTest {
            stubDecemberSite()

            val events = (importer.importEvents(programmeUrl) as ImportResult.Success).events

            val phoenix = events.single { it.title.startsWith("Dead Phoenix") }
            phoenix.sourceUrl shouldBe "https://www.inselberlin.de/kultur/05-12-2026-dead-phoenix-berlin"
            phoenix.soldOut shouldBe true
            phoenix.startTime shouldBe LocalTime.of(20, 0)
            phoenix.detailUnavailable shouldBe false
        }

    @Test
    fun `a night whose page fails keeps the listing and is flagged, so the stored start stands`() =
        runTest {
            stubDecemberSite()

            val events = (importer.importEvents(programmeUrl) as ImportResult.Success).events

            events.filter { it.detailUnavailable } shouldHaveSize events.size - 2
            val flagged = events.first { it.detailUnavailable }
            flagged.detailPageOwns shouldContainExactlyInAnyOrder listOf(ScrapedField.START_TIME, ScrapedField.ARTISTS)
            flagged.imageUrl.shouldNotBeNull() shouldStartWith "https://www.datocms-assets.com/"
            coVerify(exactly = 0) { apiClient.fetchJson(eventPageDataUrl("29-11-2026-changeling-obsidian-tide")) }
        }

    @Test
    fun `without the sitemap every night imports from the listing, flagged`() =
        runTest {
            stubDecemberSite()
            coEvery { apiClient.fetchJson(sitemapUrl) } throws HttpFetchException(503, sitemapUrl)

            val events = (importer.importEvents(programmeUrl) as ImportResult.Success).events

            // 44 upcoming entries, less the two children's drum workshops.
            events shouldHaveSize 42
            events.all { it.detailUnavailable && it.sourceUrl == programmeUrl } shouldBe true
        }

    @Test
    fun `derives the page-data url from the programme page and imports the programme artefact`() =
        runTest {
            // The real page-data lists six static queries; the programme is the second of them.
            coEvery { apiClient.fetchJson(pageDataUrl) } returns fixtureText("insel/insel-page-data.json")
            coEvery { apiClient.fetchJson(sqUrl("2282490745")) } returns """{"data":{"datoCmsOpeningtime":{}}}"""
            coEvery { apiClient.fetchJson(sqUrl("3497155224")) } returns fixtureText("insel/insel-events.json")

            val result = importer.importEvents(programmeUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.all { it.sourceUrl == programmeUrl } shouldBe true
            result.events.all { it.sourceId.startsWith("insel:") } shouldBe true
            // Gatsby rebuilds the artefacts on every deploy, so their validators track the build.
            result.etag.shouldBeNull()
            result.lastModified.shouldBeNull()
            coVerify(exactly = 1) { apiClient.fetchJson(pageDataUrl) }
            coVerify(exactly = 1) { apiClient.fetchJson(sqUrl("2282490745")) }
            coVerify(exactly = 1) { apiClient.fetchJson(sqUrl("3497155224")) }
        }

    @Test
    fun `stops probing once the programme artefact is found`() =
        runTest {
            coEvery { apiClient.fetchJson(pageDataUrl) } returns
                """{"staticQueryHashes":["111","3497155224","999"]}"""
            coEvery { apiClient.fetchJson(sqUrl("111")) } returns fixtureText("insel/insel-dates-only.json")
            coEvery { apiClient.fetchJson(sqUrl("3497155224")) } returns fixtureText("insel/insel-events.json")

            importer.importEvents(programmeUrl)

            coVerify(exactly = 1) { apiClient.fetchJson(sqUrl("111")) }
            coVerify(exactly = 0) { apiClient.fetchJson(sqUrl("999")) }
        }

    @Test
    fun `returns no events when none of the static queries carries the programme`() =
        runTest {
            coEvery { apiClient.fetchJson(pageDataUrl) } returns """{"staticQueryHashes":["111","222"]}"""
            coEvery { apiClient.fetchJson(sqUrl("111")) } returns """{"data":{"datoCmsFooter":{}}}"""
            coEvery { apiClient.fetchJson(sqUrl("222")) } returns fixtureText("insel/insel-dates-only.json")

            val result = importer.importEvents(programmeUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }

    @Test
    fun `returns no events when the page-data lists no static queries`() =
        runTest {
            coEvery { apiClient.fetchJson(pageDataUrl) } returns """{"path":"/"}"""

            val result = importer.importEvents(programmeUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }

    @Test
    fun `returns no events when the page-data body is unparseable`() =
        runTest {
            coEvery { apiClient.fetchJson(pageDataUrl) } returns "<html>404</html>"

            val result = importer.importEvents(programmeUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }
}
