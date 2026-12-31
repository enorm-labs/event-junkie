package de.norm.events.scraper.blokantine

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class BloKantineWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-19T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val importer = BloKantineWebsiteImporter(htmlFetcher, clock)
    private val listingUrl = "https://www.blo-ateliers.de/veranstaltungen/"

    private suspend fun import(): ImportResult.Success {
        coEvery { htmlFetcher.fetch(listingUrl, any(), any(), any()) } returns
            FetchResult.Success(fixtureDocument("blokantine/blokantine-overview.html", listingUrl), etag = null, lastModified = null)
        return importer.importEvents(listingUrl).shouldBeInstanceOf<ImportResult.Success>()
    }

    private fun stubEventPage(name: String) {
        coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("blokantine/blokantine-detail-$name.html", firstArg<String>()) }
    }

    @Test
    fun `merges the event page into the listing row and reads no past page`() =
        runTest {
            stubEventPage("about-bands")

            val event = import().events.single()

            event.eventDate shouldBe LocalDate.of(2026, 12, 19)
            event.imageUrl.shouldNotBeNull()
            event.doorsTime.shouldNotBeNull()
            event.venueUnconfirmed shouldBe false
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `drops a class`() =
        runTest {
            stubEventPage("yoga")

            import().events.shouldBeEmpty()
        }

    @Test
    fun `stores nothing for a row whose page fails, and spares its stored event`() =
        runTest {
            coEvery { htmlFetcher.fetchDocument(any()) } throws IOException("down")

            val result = import()

            result.events.shouldBeEmpty()
            result.spared shouldContainExactly setOf("blo_kantine:blast-christmas-2026")
        }
}
