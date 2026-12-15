package de.norm.events.scraper.flughafentempelhof

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class FlughafenTempelhofWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = FlughafenTempelhofWebsiteImporter(htmlFetcher)

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(SOURCE_URL, any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("thf/thf-overview.html", SOURCE_URL), etag = "\"thf\"", lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html></html>", firstArg<String>()) }
        stubFetcher(CONCERT_URL to "thf/thf-detail-concert.html", TALK_URL to "thf/thf-detail-talk.html", fetcher = htmlFetcher)
    }

    @Test
    fun `merges each kept card with its event page`() =
        runTest {
            val result = importer.importEvents(SOURCE_URL)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 5
            result.etag shouldBe "\"thf\""
            val extraShow = result.events.single { it.sourceUrl == CONCERT_URL }
            extraShow.eventDate shouldBe LocalDate.of(2027, 7, 9)
            extraShow.startTime shouldBe LocalTime.of(20, 0)
            extraShow.promoters shouldContainExactly listOf("Live Nation GmbH")
            extraShow.artists.map { it.name } shouldContainExactly listOf("Harry Styles")
            result.events.single { it.sourceUrl == TALK_URL }.room shouldBe "THF TOWER"
        }

    private companion object {
        const val SOURCE_URL = "https://www.thf-berlin.de/aktuelles/veranstaltungen"
        const val CONCERT_URL = "$SOURCE_URL/veranstaltung/harry-styles-in-berlin-together-together-zusatzshow"
        const val TALK_URL = "$SOURCE_URL/veranstaltung/chaos-resist-ein-abend-mit-antje-schrupp-und-katrin-roenicke"
    }
}
