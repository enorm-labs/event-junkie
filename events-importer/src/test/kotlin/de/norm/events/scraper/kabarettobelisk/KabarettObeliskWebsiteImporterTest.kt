package de.norm.events.scraper.kabarettobelisk

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.io.IOException
import java.math.BigDecimal

/** Unit tests for [KabarettObeliskWebsiteImporter]: the venue's Reservix listing pages, then one event page per card. */
class KabarettObeliskWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = KabarettObeliskWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.reservix.de/potsdam/venue/kabarett-obelisk-potsdam/v16677"
    private val ranzUrl =
        "https://www.reservix.de/tickets-wir-schenken-uns-nichts-michael-ranz-und-edgar-may-in-potsdam-kabarett-obelisk--satire-theater-potsdam-am-15-12-2026/e2610536"
    private val dschungelUrl =
        "https://www.reservix.de/tickets-das-dschungelcamp-in-sanssouci-das-dschungel-dschingel-camp-in-sanssouci-in-potsdam-kabarett-obelisk--satire-theater-potsdam-am-17-12-2026/e2610438"

    private fun stubListing() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("kabarettobelisk/kabarettobelisk-venue-1.html", sourceUrl),
                etag = "\"rx-etag\"",
                lastModified = null
            )
        coEvery { htmlFetcher.fetchDocument(any()) } throws IOException("refused")
        stubFetcher(
            ranzUrl to "kabarettobelisk/kabarettobelisk-detail-ranz-may.html",
            dschungelUrl to "kabarettobelisk/kabarettobelisk-detail-dschungelcamp.html",
            fetcher = htmlFetcher
        )
        // Page 2 is served as page 5, the last, so its disabled link to page 6 must end the walk.
        coEvery { htmlFetcher.fetchDocument("$sourceUrl/2") } returns
            fixtureDocument("kabarettobelisk/kabarettobelisk-venue-5.html", "$sourceUrl/2")
    }

    @Test
    fun `walks the listing to its last page and merges the event page over its card`() =
        runTest {
            stubListing()
            val result = importer.importEvents(sourceUrl, null, null)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 16
            result.etag shouldBe "\"rx-etag\""
            coVerify(exactly = 0) { htmlFetcher.fetchDocument("$sourceUrl/3") }
            val ranz = result.events.single { it.sourceId == "kabarett_obelisk:2610536" }
            ranz.pricePresale shouldBe BigDecimal("28.60")
            ranz.title shouldBe "Wir schenken uns nichts"
            ranz.artists.map { it.name } shouldBe listOf("Michael Ranz", "Edgar May")
        }

    @Test
    fun `keeps the card's billing over the event page's heading`() =
        runTest {
            stubListing()
            val result = importer.importEvents(sourceUrl, null, null)
            result.shouldBeInstanceOf<ImportResult.Success>()
            val camp = result.events.single { it.sourceId == "kabarett_obelisk:2610438" }
            camp.title shouldBe "Das Dschungelcamp in Sanssouci"
            camp.artists.map { it.name } shouldBe listOf("Bella Liere", "Andreas Zieger", "Lutz Andres")
            (camp.description != null) shouldBe true
        }

    @Test
    fun `bills a surname alone by the full name the blurb spells (event 20786)`() =
        runTest {
            val eventUrl = "https://www.reservix.de/tickets-am-besten-nichts-neues-in-potsdam-am-10-1-2027/e2620786"
            val listing =
                """
                <div class="p-venue__event-list">
                  <a data-sync-id="1" href="$eventUrl">
                    <h3>Am besten nichts Neues</h3>
                    <div class="c-event-item__subtitle">Ruwe und Valenske</div>
                    <time>So, 10. Jan. 2027</time><time>18:00 Uhr</time>
                  </a>
                </div>
                """.trimIndent()
            val eventPage =
                """
                <h1>Am besten nichts Neues</h1>
                <time class="c-event-date" datetime="2027-01-10T18:00"></time>
                <div class="c-compact-info__event-text"><div class="c-text__paragraph">Kabarett mit Henning Ruwe und Martin Valenske.</div></div>
                """.trimIndent()
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
                FetchResult.Success(Jsoup.parse(listing, sourceUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetch(eventUrl, any(), any(), any()) } returns
                FetchResult.Success(Jsoup.parse(eventPage, eventUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(eventUrl) } returns Jsoup.parse(eventPage, eventUrl)

            val result = importer.importEvents(sourceUrl, null, null)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events
                .single()
                .artists
                .map { it.name } shouldBe listOf("Henning Ruwe", "Martin Valenske")
        }
}
