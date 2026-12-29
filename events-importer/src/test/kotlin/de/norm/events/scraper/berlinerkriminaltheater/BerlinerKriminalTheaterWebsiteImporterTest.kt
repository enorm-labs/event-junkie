package de.norm.events.scraper.berlinerkriminaltheater

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/** Unit tests for [BerlinerKriminalTheaterWebsiteImporter] and a production's page, with the listing behind a mocked fetcher. */
class BerlinerKriminalTheaterWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = BerlinerKriminalTheaterWebsiteImporter(htmlFetcher)

    @Test
    fun `importEvents reads the listing and gives every performance of a production its page's text`() =
        runTest {
            coEvery { htmlFetcher.fetch(LISTING, any(), any(), any()) } returns
                FetchResult.Success(
                    document = fixtureDocument("berlinerkriminaltheater/berlinerkriminaltheater-spielplan.html", LISTING),
                    etag = null,
                    lastModified = null
                )
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<main></main>", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument(ROSE) } returns fixtureDocument("berlinerkriminaltheater/berlinerkriminaltheater-der-name-der-rose.html", ROSE)

            val result = importer.importEvents(LISTING)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 95
            val rose = result.events.filter { it.sourceUrl == ROSE }
            rose shouldHaveSize 3
            rose.map { it.description }.distinct() shouldHaveSize 1
            rose.first().description.shouldNotBeNull() shouldStartWith "Nach dem Roman von Umberto Eco"
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(ROSE) }
        }

    @Test
    fun `a production's text stops before the cast, the credits and the running time`() {
        val text = page("berlinerkriminaltheater-der-name-der-rose.html", ROSE)

        text shouldEndWith "schafft eine bedrohliche Spannung."
        text shouldNotContain "Besetzung"
        text shouldNotContain "Mathias Kusche"
        text shouldNotContain "Dauer"
    }

    @Test
    fun `a guest's page leaves out the paragraph that is only a web address`() {
        val text = page("berlinerkriminaltheater-true-crime.html", TRUE_CRIME)

        text shouldStartWith "Wenn Sie nach diesem Abend noch jemand erfolgreich anlügen kann"
        text shouldNotContain "https://"
    }

    @Test
    fun `a page without the content tab gives no text`() {
        BerlinerKriminalTheaterProductionPageScraper().scrape(Jsoup.parse("<main></main>", ROSE)) shouldBe null
    }

    private fun page(
        fixture: String,
        url: String
    ): String = BerlinerKriminalTheaterProductionPageScraper().scrape(fixtureDocument("berlinerkriminaltheater/$fixture", url)).shouldNotBeNull()

    private companion object {
        const val BASE = "https://www.kriminaltheater.de"
        const val LISTING = "$BASE/spielplan/"
        const val ROSE = "$BASE/events/der-name-der-rose/"
        const val TRUE_CRIME = "$BASE/events/true-crime-veikko-bartel-sie-muessen-mir-glauben/"
    }
}
