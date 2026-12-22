package de.norm.events.scraper.ballhausost

import de.norm.events.common.BERLIN
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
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
import java.time.Clock
import java.time.LocalTime
import java.time.ZonedDateTime

class BallhausOstWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val clock = Clock.fixed(ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, BERLIN).toInstant(), BERLIN)
    private val importer = BallhausOstWebsiteImporter(htmlFetcher, clock)
    private val sourceUrl = "https://www.ballhausost.de/"
    private val elektrik = "https://www.ballhausost.de/produktion/elektrik/"
    private val elektrikEn = "https://www.ballhausost.de/produktion/elektrik/?lang=en"
    private val concert = "https://www.ballhausost.de/produktion/release-konzert-jonathan-binhack/"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("ballhausost/ballhaus-ost-home.html", sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(elektrik) } returns fixtureDocument("ballhausost/ballhaus-ost-elektrik.html", elektrik)
        coEvery { htmlFetcher.fetchDocument(elektrikEn) } returns fixtureDocument("ballhausost/ballhaus-ost-elektrik-en.html", elektrikEn)
    }

    @Test
    fun `gives each performance its production's text, room, end, price and translation, reading each page once`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 16
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(elektrik) }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(elektrikEn) }
            val rows = result.events.filter { it.sourceUrl == elektrik }
            rows.size shouldBe 3
            rows.forEach { row ->
                row.description.shouldNotBeNull() shouldStartWith "»Elektrik«"
                row.descriptionAlt.shouldNotBeNull() shouldContain "an autonomous music and dance performance"
                row.room shouldBe "Saal"
                row.endTime shouldBe row.startTime?.plusMinutes(60)
                row.endDate shouldBe row.eventDate
                row.pricePresale shouldBe BigDecimal("15")
                row.detailUnavailable shouldBe false
            }
            rows.map { it.startTime } shouldBe listOf(LocalTime.of(20, 0), LocalTime.of(20, 0), LocalTime.of(18, 0))
        }

    @Test
    fun `flags the rows of a production page that fails and keeps the rest`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(concert) } throws IOException("boom")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.size shouldBe 16
            result.events.single { it.sourceUrl == concert }.detailUnavailable shouldBe true
            result.events.first { it.sourceUrl == elektrik }.detailUnavailable shouldBe false
        }
}
