package de.norm.events.scraper.ratibortheater

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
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

class RatibortheaterWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = RatibortheaterWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.ratibortheater.de/spielplan"
    private val ickUndBerlin = "https://www.ratibortheater.de/shows/ick-und-berlin"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("ratibortheater/ratibortheater-spielplan.html", sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(sourceUrl) } returns fixtureDocument("ratibortheater/ratibortheater-spielplan.html", sourceUrl)
        coEvery { htmlFetcher.fetchDocument(ickUndBerlin) } returns fixtureDocument("ratibortheater/ratibortheater-ick-und-berlin.html", ickUndBerlin)
    }

    @Test
    fun `reads each show page once for its photo, and keeps a one-off show without one`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val dates = result.events.filter { it.sourceUrl == ickUndBerlin }
            dates.size shouldBe 10
            dates.forEach { it.imageUrl.shouldNotBeNull() shouldStartWith "https://www.ratibortheater.de/media/pages/shows/ick-und-berlin/" }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(ickUndBerlin) }
            val oneOff = result.events.first { it.title == "Silvester mit den Gorillas" }
            oneOff.imageUrl.shouldBeNull()
            oneOff.detailUnavailable shouldBe false
        }

    @Test
    fun `a row without a text takes the one under Über on its show page, and a row with one keeps it`() =
        runTest {
            val listing =
                """<ul><li class="schedule__item"><time datetime="2027-01-07 20:00"></time><label class="schedule__show-name">Impro Embassy</label>
                <div class="schedule__show-desc">TEXT<a href="/shows/impro-embassy">Mehr</a></div></li></ul>"""
            val page =
                "<article class='panel content'><h2>Über Impro Embassy</h2><p>IMPRO EMBASSY ist die Reihe.</p>" +
                    "<aside><p>19€: Standard</p></aside></article>"
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse(page, firstArg<String>()) }

            suspend fun description(text: String): String? {
                val document = Jsoup.parse(listing.replace("TEXT", text), sourceUrl)
                coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns FetchResult.Success(document = document, etag = null, lastModified = null)
                return (importer.importEvents(sourceUrl) as ImportResult.Success).events.single().description
            }

            description("") shouldBe "IMPRO EMBASSY ist die Reihe."
            description("<p>Heute mit Gästen.</p>") shouldBe "Heute mit Gästen."
        }
}
