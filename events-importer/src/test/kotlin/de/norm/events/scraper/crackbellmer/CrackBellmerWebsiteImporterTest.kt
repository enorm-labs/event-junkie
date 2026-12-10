package de.norm.events.scraper.crackbellmer

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.fixtureDocument
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Unit tests for [CrackBellmerWebsiteImporter].
 *
 * The importer fetches the listing once and then one event page per **upcoming** night, so these
 * cover the fetch count as well as the merge: the venue's own listing carries about a month of past
 * nights, and requesting their pages would be wasted load on the venue's server.
 */
class CrackBellmerWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()

    /** The listing snapshot's capture date, so the past-event cutoff is stable. */
    private val clock: Clock = Clock.fixed(Instant.parse("2026-08-04T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val importer = CrackBellmerWebsiteImporter(htmlFetcher, clock)
    private val listingUrl = "https://www.crackbellmer.de/program/this-month"

    private fun stubListing() {
        coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("crackbellmer/crackbellmer-overview.html", listingUrl),
                etag = "\"crack-bellmer-etag\"",
                lastModified = "Tue, 04 Aug 2026 03:00:00 GMT"
            )
    }

    private fun stubEventPages(name: String = "crackbellmer-detail-blurb.html") {
        coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("crackbellmer/$name", firstArg<String>()) }
    }

    @Test
    fun `imports the upcoming nights and propagates conditional headers`() =
        runTest {
            stubListing()
            stubEventPages()

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 27
            result.etag shouldBe "\"crack-bellmer-etag\""
            result.lastModified shouldBe "Tue, 04 Aug 2026 03:00:00 GMT"
        }

    @Test
    fun `adds the blurb from each event page`() =
        runTest {
            stubListing()
            stubEventPages()

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.first().description shouldStartWith "We're standing at the peak of summer"
            result.events.first().detailUnavailable shouldBe false
        }

    @Test
    fun `adds the doors time and the free-entry note from the event page's doors line`() =
        runTest {
            stubListing()
            stubEventPages("crackbellmer-detail-doors.html")

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val event = result.events.first()
            event.doorsTime shouldBe LocalTime.of(19, 0)
            event.priceNote shouldBe "Free entry until 22:00"
            event.pricePresale.shouldBeNull()
            event.priceBoxOffice.shouldBeNull()
            // Free only until 22:00, so the night is not free.
            detectFree(event.pricePresale, event.priceBoxOffice, event.priceNote, event.title) shouldBe false
        }

    @Test
    fun `leaves the doors time empty and takes the blurb's free-entry line as the note when the blurb has no doors line`() =
        runTest {
            stubListing()
            stubEventPages()

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.forAll {
                it.doorsTime.shouldBeNull()
                it.priceNote shouldBe "Crack Bellmer opens at 19:00, free entry until 22:00 when the DJs start."
                // Free only until 22:00, so the night is not free.
                detectFree(it.pricePresale, it.priceBoxOffice, it.priceNote, it.title) shouldBe false
            }
        }

    @Test
    fun `keeps a free-entry line against a donation as the note of a night that is not free`() =
        runTest {
            stubListing()
            stubEventPages("crackbellmer-detail-free-entry.html")

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val event = result.events.first()
            event.doorsTime.shouldBeNull()
            event.priceNote shouldBe "Free entry with a 2 € donation on the first drink to support this cute concept"
            // #3011: entry against a donation is not free.
            detectFree(event.pricePresale, event.priceBoxOffice, event.priceNote, event.title) shouldBe false
        }

    @Test
    fun `fetches one event page per upcoming night and none for the past ones`() =
        runTest {
            stubListing()
            stubEventPages()

            importer.importEvents(listingUrl)

            // 67 items on the page: 35 past, one a closed-day marker and four upcoming bar openings.
            coVerify(exactly = 27) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `marks the listing row when the event page fetch fails`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } throws RuntimeException("boom")

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 27
            result.events
                .first()
                .description
                .shouldBeNull()
            result.events.first().title shouldBe "BELLMER BALBOA"
            result.events.first().detailUnavailable shouldBe true
        }

    @Test
    fun `marks the listing row when the event page has no blurb`() =
        runTest {
            stubListing()
            stubEventPages("crackbellmer-detail-no-blurb.html")

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events
                .first()
                .description
                .shouldBeNull()
            result.events.first().detailUnavailable shouldBe true
        }

    @Test
    fun `returns no events for a page without a programme`() =
        runTest {
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
                FetchResult.Success(
                    document = Jsoup.parse("<html><body><main></main></body></html>", listingUrl),
                    etag = null,
                    lastModified = null
                )

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }
}
