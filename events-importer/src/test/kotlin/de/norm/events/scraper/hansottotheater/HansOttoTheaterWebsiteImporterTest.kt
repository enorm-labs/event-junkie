package de.norm.events.scraper.hansottotheater

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class HansOttoTheaterWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = HansOttoTheaterWebsiteImporter(htmlFetcher)
    private val sourceUrl = "https://www.hansottotheater.de/spielplan/monatsplan/"
    private val zauberfloete = "https://www.hansottotheater.de/spielplan/monatsplan/die_zauberfloete_2025_26/"

    @BeforeEach
    fun setUp() {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("hansottotheater/hansottotheater-monatsplan.html", sourceUrl),
                etag = "\"hot\"",
                lastModified = null
            )
        coEvery { htmlFetcher.fetchDocument(match { it.startsWith(sourceUrl) }) } answers
            { fixtureDocument("hansottotheater/hansottotheater-die-zauberfloete.html", firstArg()) }
    }

    @Test
    fun `reads each production page once, through its first performance`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.etag shouldBe "\"hot\""
            val performances = result.events.filter { it.sourceUrl.startsWith(zauberfloete) }
            performances.size shouldBe 4
            performances.forEach { it.description.shouldNotBeNull() shouldStartWith "Musik und Liebe" }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(match { it.startsWith(zauberfloete) }) }
            coVerify(
                exactly =
                    result.events
                        .map(::productionPath)
                        .distinct()
                        .size
            ) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `keeps the listing's fields when a production page fails`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(match { it.startsWith(zauberfloete) }) } throws HttpFetchException(500, zauberfloete)

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val performance = result.events.first { it.sourceUrl.startsWith(zauberfloete) }
            performance.description.shouldBeNull()
            performance.detailUnavailable shouldBe true
        }

    @Test
    fun `cancels the performance its production page marks cancelled`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(match { it.startsWith(zauberfloete) }) } answers
                { fixtureDocument("hansottotheater/hansottotheater-die-zauberfloete-cancelled.html", firstArg()) }

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val status = result.events.filter { it.sourceUrl.startsWith(zauberfloete) }.associate { it.sourceId to it.status }
            status shouldBe
                mapOf(
                    "hans_otto_theater:4166" to "SCHEDULED",
                    "hans_otto_theater:4175" to "CANCELLED",
                    "hans_otto_theater:4226" to "SCHEDULED",
                    "hans_otto_theater:4258" to "SCHEDULED"
                )
            result.events
                .filterNot { it.sourceUrl.startsWith(zauberfloete) }
                .map { it.status }
                .distinct() shouldBe listOf("SCHEDULED")
        }
}
