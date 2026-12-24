package de.norm.events.scraper.wintergarten

import de.norm.events.event.EventType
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
import java.time.LocalDate

class WintergartenWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = WintergartenWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://wintergarten-berlin.de/spielplan/"
    private val disco = "https://wintergarten-berlin.de/shows-und-tickets/disco/"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("wintergarten/wintergarten-spielplan.html", sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(disco) } returns fixtureDocument("wintergarten/wintergarten-disco.html", disco)
    }

    @Test
    fun `gives a run the text, the key visual and the season of its show page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val run = result.events.single { it.title == "DISCO" }
            run.eventDate shouldBe LocalDate.of(2026, 8, 26)
            run.endDate shouldBe LocalDate.of(2027, 3, 28)
            run.description.shouldNotBeNull() shouldStartWith "Let’s Dance!"
            run.imageUrl shouldBe "https://wintergarten-berlin.de/wp-content/uploads/2026/11/disco-keyvisual-1.webp"
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(disco) }
        }

    @Test
    fun `types a guest concert CONCERT and keeps the house run a SHOW`() =
        runTest {
            val tribute = "https://wintergarten-berlin.de/shows-und-tickets/weitersagen-feiert-westernhagen/"
            coEvery { htmlFetcher.fetchDocument(tribute) } returns fixtureDocument("wintergarten/wintergarten-weitersagen-westernhagen.html", tribute)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events
                .filter { it.sourceUrl == tribute }
                .map { it.eventType }
                .distinct() shouldBe listOf(EventType.CONCERT.name)
            result.events.single { it.title == "DISCO" }.eventType shouldBe EventType.SHOW.name
        }

    @Test
    fun `keeps a single performance's date when its page states a season`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.single { it.title == "DISCO – Silvester-Gala" }.eventDate shouldBe LocalDate.of(2026, 12, 31)
        }
}
