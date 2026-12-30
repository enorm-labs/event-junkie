package de.norm.events.scraper.kwinstitute

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class KwInstituteWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = KwInstituteWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.kw-berlin.de/en/events"
    private val concertUrl = "https://www.kw-berlin.de/en/events/703863457-concert"

    @BeforeEach
    fun setUp() {
        stubFetcher(sourceUrl to "kwinstitute/kw-overview.html", fetcher = htmlFetcher)
        // One English and one German page stand in for every event.
        coEvery { htmlFetcher.fetchDocument(match { it.contains("/en/events/") }) } answers
            { fixtureDocument("kwinstitute/kw-detail-concert-en.html", firstArg()) }
        coEvery { htmlFetcher.fetchDocument(match { it.contains("/de/veranstaltungen/") }) } answers
            { fixtureDocument("kwinstitute/kw-detail-concert-de.html", firstArg()) }
    }

    @Test
    fun `merges each event page into its teaser and adds the German description`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 4
            val concert = result.events.first { it.sourceUrl == concertUrl }
            concert.eventDate shouldBe LocalDate.of(2027, 1, 8)
            concert.startTime shouldBe LocalTime.of(20, 0)
            concert.doorsTime shouldBe LocalTime.of(19, 45)
            concert.soldOut shouldBe true
            concert.descriptionAlt.orEmpty() shouldContain "7038634357"
        }

    @Test
    fun `keeps the teaser when its event page fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(concertUrl) } throws HttpFetchException(500, concertUrl)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val concert = result.events.first { it.sourceUrl == concertUrl }
            concert.detailUnavailable shouldBe true
            concert.eventDate shouldBe LocalDate.of(2027, 1, 8)
        }
}
