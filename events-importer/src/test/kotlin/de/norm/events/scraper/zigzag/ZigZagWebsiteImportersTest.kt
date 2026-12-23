package de.norm.events.scraper.zigzag

import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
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
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Unit tests for [ZigZagJazzClubWebsiteImporter] and [ZigZagHallWebsiteImporter]: one listing fetch, then one event page per night. */
class ZigZagWebsiteImportersTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val clock: Clock = Clock.fixed(Instant.parse("2026-10-01T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val importer = ZigZagJazzClubWebsiteImporter(htmlFetcher, clock)
    private val hallImporter = ZigZagHallWebsiteImporter(htmlFetcher, clock)
    private val listingUrl = "https://www.zigzag-jazzclub.berlin/programmneu"

    private fun stubListing() {
        coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("zigzag/zigzag-programm.html", listingUrl),
                etag = "\"zigzag-etag\"",
                lastModified = "Thu, 01 Oct 2026 08:00:00 GMT"
            )
    }

    @Test
    fun `hall importer has its own enum value`() {
        hallImporter.eventSource shouldBe EventSource.ZIG_ZAG_HALL
    }

    @Test
    fun `keeps every prefixed hall night, although its page names no address`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("zigzag/zigzag-hall-detail.html", firstArg<String>()) }

            val result = hallImporter.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 20
            result.events.first().pricePresale shouldBe BigDecimal("35")
            result.events.first().startTime shouldBe LocalTime.of(20, 0)
            coVerify(exactly = 55) { htmlFetcher.fetchDocument(any()) }
        }

    // The listing of 2026-11-24: 29 items, none with the hall's prefix.
    private val november: Clock = Clock.fixed(Instant.parse("2026-11-24T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val chicagoUrl = "https://www.zigzag-jazzclub.berlin/program-mai/chicagolec"

    private fun stubUnprefixedListing() {
        coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
            FetchResult.Success(document = fixtureDocument("zigzag/zigzag-programm-unprefixed.html", listingUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("zigzag/zigzag-detail-club.html", firstArg<String>()) }
        coEvery { htmlFetcher.fetchDocument(chicagoUrl) } returns fixtureDocument("zigzag/zigzag-hall-detail-address.html", chicagoUrl)
    }

    @Test
    fun `gives the hall the one unprefixed night whose page names its address`() =
        runTest {
            stubUnprefixedListing()

            val result = ZigZagHallWebsiteImporter(htmlFetcher, november).importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val night = result.events.single()
            night.title shouldBe "Chicago Legacy"
            night.eventDate shouldBe LocalDate.of(2026, 12, 2)
            night.sourceId shouldBe "zig_zag_hall:chicagolec"
            night.startTime shouldBe LocalTime.of(20, 0)
            night.ticketUrl!! shouldStartWith "https://www.eventim-light.com/de/a/665710997ed5f05a0e32f0e9/e/"
            night.artists.map { it.name } shouldBe listOf("Chicago Legacy")
            night.venueUnconfirmed shouldBe false
            night.detailUnavailable shouldBe false
            result.spared.shouldBeEmpty()
            coVerify(exactly = 29) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `keeps the other unprefixed nights at the club`() =
        runTest {
            stubUnprefixedListing()

            val result = ZigZagJazzClubWebsiteImporter(htmlFetcher, november).importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 28
            result.events.filter { it.title == "Chicago Legacy" }.shouldBeEmpty()
        }

    @Test
    fun `refuses an unprefixed night whose page names a third place`() =
        runTest {
            stubUnprefixedListing()
            coEvery { htmlFetcher.fetchDocument(chicagoUrl) } returns fixtureDocument("zigzag/zigzag-detail-elsewhere.html", chicagoUrl)

            val result = ZigZagHallWebsiteImporter(htmlFetcher, november).importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
            result.spared.shouldBeEmpty()
        }

    @Test
    fun `leaves out an unprefixed night whose page fails or renders empty, and spares its stored row`() =
        runTest {
            val tributeUrl = "https://www.zigzag-jazzclub.berlin/program-mai/tribway"
            stubUnprefixedListing()
            coEvery { htmlFetcher.fetchDocument(chicagoUrl) } throws RuntimeException("boom")
            coEvery { htmlFetcher.fetchDocument(tributeUrl) } returns Jsoup.parse("<html><body></body></html>", tributeUrl)

            val result = ZigZagHallWebsiteImporter(htmlFetcher, november).importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
            result.spared shouldBe setOf("zig_zag_hall:chicagolec", "zig_zag_hall:tribway")
            result.droppedUnresolvedDate shouldBe 0
        }

    @Test
    fun `keeps a prefixed hall night whose page cannot be fetched`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } throws RuntimeException("boom")

            val result = hallImporter.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 20
            result.events.all { it.detailUnavailable } shouldBe true
            result.spared shouldHaveSize 35
        }

    @Test
    fun `returns NotModified when the listing is unchanged`() =
        runTest {
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns FetchResult.NotModified
            importer.importEvents(listingUrl) shouldBe ImportResult.NotModified
        }

    @Test
    fun `fills each night from its page and propagates conditional headers`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("zigzag/zigzag-detail.html", firstArg<String>()) }

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 35
            val first = result.events.first()
            first.startTime shouldBe LocalTime.of(20, 0)
            first.doorsTime shouldBe LocalTime.of(19, 0)
            first.pricePresale shouldBe BigDecimal("25")
            first.priceBoxOffice shouldBe BigDecimal("25")
            first.detailUnavailable shouldBe false
            result.etag shouldBe "\"zigzag-etag\""
            result.lastModified shouldBe "Thu, 01 Oct 2026 08:00:00 GMT"
            coVerify(exactly = 35) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `drops a night whose page names another location`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("zigzag/zigzag-detail.html", firstArg<String>()) }
            coEvery { htmlFetcher.fetchDocument("https://www.zigzag-jazzclub.berlin/program-mai/joelovanocoltra100") } returns
                fixtureDocument("zigzag/zigzag-detail-elsewhere.html")

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 34
        }

    @Test
    fun `bills a tribute night from its page and keeps a titled night's act`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("zigzag/zigzag-detail-tribute.html", firstArg<String>()) }

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val byUrl = result.events.associateBy { it.sourceUrl }
            byUrl.getValue("https://www.zigzag-jazzclub.berlin/program-mai/billiemillie").artists.map { it.name } shouldBe
                listOf("Mette Nadja Hansen", "Eldar Tsalikov", "Declan Forde", "James Banner", "Ugo Alluni")
            byUrl.getValue("https://www.zigzag-jazzclub.berlin/program-mai/rsgolivi").artists.map { it.name } shouldBe
                listOf("Roland Satterwhite Quartet", "Olivia Trummer")
        }

    @Test
    fun `bills The Jazz Crusaders and Beyond from its page, not from its title`() =
        runTest {
            val listing =
                """
                <div class="summary-item summary-item-record-type-event">
                  <a href="/program-mai/asdwwww" class="summary-title-link">The Jazz Crusaders and Beyond</a>
                  <time class="summary-metadata-item summary-metadata-item--date">November 14, 2026</time>
                </div>
                """.trimIndent()
            val page =
                """
                <div class="eventitem-column-content">
                  <h3>Fuasi Abdul-Khaliq - ten sax (USA)</h3>
                  <h3>Kelvin Sholar - piano USA)</h3>
                  <h3>Geoffroy de Masure - trombone (FR)</h3>
                  <h3>Charles Sammons - bass (USA)</h3>
                  <h3>Kenny Martin - drums (USA)</h3>
                </div>
                """.trimIndent()
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse(listing, listingUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse(page, firstArg<String>()) }

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events
                .single()
                .artists
                .map { it.name } shouldBe
                listOf("Fuasi Abdul-Khaliq", "Kelvin Sholar", "Geoffroy de Masure", "Charles Sammons", "Kenny Martin")
        }

    @Test
    fun `bills The JIB Sessions from its page, not from its title`() =
        runTest {
            val listing =
                """
                <div class="summary-item summary-item-record-type-event">
                  <a href="/program-mai/jibjune26-3pjnl" class="summary-title-link">The JIB Sessions</a>
                  <time class="summary-metadata-item summary-metadata-item--date">December 7, 2026</time>
                </div>
                """.trimIndent()
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse(listing, listingUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("zigzag/zigzag-detail-jib.html", firstArg<String>()) }

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val names =
                result.events
                    .single()
                    .artists
                    .map { it.name }
            names shouldHaveSize 10
            names.first() shouldBe "Nick Olter"
            names.filter { it.contains("JIB", ignoreCase = true) }.shouldBeEmpty()
        }

    @Test
    fun `bills the act a programme-titled night names after its dash, and keeps a band named after its leader`() =
        runTest {
            val listing =
                """
                <div class="summary-item summary-item-record-type-event">
                  <a href="/program-mai/keithchris" class="summary-title-link">A Soulful Christmas - Keith Tynes &amp; Band</a>
                  <time class="summary-metadata-item summary-metadata-item--date">December 23, 2026</time>
                </div>
                <div class="summary-item summary-item-record-type-event">
                  <a href="/program-mai/gincel" class="summary-title-link">Uri Gincel Quintet - Going up!</a>
                  <time class="summary-metadata-item summary-metadata-item--date">December 12, 2026</time>
                </div>
                """.trimIndent()
            val pages =
                mapOf(
                    "keithchris" to "<h3>Keith Tynes - vocals (USA)</h3><p>Band TBA</p>",
                    "gincel" to "<h3>Uri Gincel - piano (PL)</h3><h3>Anna Example - sax (DE)</h3>"
                )
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse(listing, listingUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers {
                val url = firstArg<String>()
                Jsoup.parse("""<div class="eventitem-column-content">${pages.getValue(url.substringAfterLast('/'))}</div>""", url)
            }

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val byUrl = result.events.associateBy { it.sourceUrl.substringAfterLast('/') }
            byUrl.getValue("keithchris").artists.map { it.name } shouldBe listOf("Keith Tynes")
            byUrl.getValue("gincel").artists.map { it.name } shouldBe listOf("Uri Gincel Quintet")
        }

    @Test
    fun `bills the page's act after an en dash, and every page act a co-billed title names in its order`() =
        runTest {
            val listing =
                """
                <div class="summary-item summary-item-record-type-event">
                  <a href="/program-mai/17244" class="summary-title-link">Love Songs – Lisa Bassenge &amp; Band</a>
                  <time class="summary-metadata-item summary-metadata-item--date">December 12, 2026</time>
                </div>
                <div class="summary-item summary-item-record-type-event">
                  <a href="/program-mai/17245" class="summary-title-link">Jeff Aug - Murat Parlak Quintet</a>
                  <time class="summary-metadata-item summary-metadata-item--date">December 13, 2026</time>
                </div>
                <div class="summary-item summary-item-record-type-event">
                  <a href="/program-mai/17247" class="summary-title-link">Torsten Goods - Dennis Chambers - Brian Charette / State of Mind</a>
                  <time class="summary-metadata-item summary-metadata-item--date">December 14, 2026</time>
                </div>
                """.trimIndent()
            val pages =
                mapOf(
                    "17244" to "<p>Lisa Bassenge – Vocals (DE)</p><p>Anna Example – Piano (DE)</p>",
                    "17245" to "<p>Murat Parlak – Piano (TR)</p><p>Jeff Aug - Guitar (USA/DE)</p><p>Ben Example – Bass (DE)</p>",
                    "17247" to
                        "<p>Brian Charette – Organ (USA)</p><p>Torsten Goods – Guitar, Vocals (DE/IE)</p><p>Dennis Chambers – Drums (USA)</p>"
                )
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse(listing, listingUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers {
                val url = firstArg<String>()
                Jsoup.parse("""<div class="eventitem-column-content">${pages.getValue(url.substringAfterLast('/'))}</div>""", url)
            }

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val byUrl = result.events.associateBy { it.sourceUrl.substringAfterLast('/') }
            byUrl.getValue("17244").artists.map { it.name } shouldBe listOf("Lisa Bassenge")
            byUrl.getValue("17245").artists.map { it.name } shouldBe listOf("Jeff Aug", "Murat Parlak")
            byUrl.getValue("17247").artists.map { it.name } shouldBe listOf("Torsten Goods", "Dennis Chambers", "Brian Charette")
        }

    @Test
    fun `prices a box-office-only night at the door`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } answers { fixtureDocument("zigzag/zigzag-detail-jam.html", firstArg<String>()) }

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events
                .first()
                .pricePresale
                .shouldBeNull()
            result.events.first().priceBoxOffice shouldBe BigDecimal("20")
        }

    @Test
    fun `keeps the listing data when an event page cannot be fetched`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } throws RuntimeException("boom")

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 35
            val first = result.events.first()
            first.startTime.shouldBeNull()
            // The upsert then keeps the times, admission, ticket link and blurb the last run stored.
            first.detailUnavailable shouldBe true
        }

    @Test
    fun `marks the listing row when an event page renders without its content`() =
        runTest {
            stubListing()
            coEvery { htmlFetcher.fetchDocument(any()) } answers { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 35
            result.events.all { it.detailUnavailable } shouldBe true
        }

    @Test
    fun `returns no events for a page without a programme`() =
        runTest {
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse("<html><body></body></html>", listingUrl), etag = null, lastModified = null)

            val result = importer.importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.shouldBeEmpty()
        }

    @Test
    fun `stores each show of a two-show night as its own row, sold out only where its line says so`() =
        runTest {
            val december = Clock.fixed(Instant.parse("2026-12-23T08:00:00Z"), ZoneId.of("Europe/Berlin"))
            coEvery { htmlFetcher.fetch(listingUrl, any(), any()) } returns
                FetchResult.Success(fixtureDocument("zigzag/zigzag-programm-two-shows.html", listingUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(any()) } answers {
                val url = firstArg<String>()
                fixtureDocument(if (url.endsWith("/keithchris")) "zigzag/zigzag-detail-two-shows.html" else "zigzag/zigzag-detail.html", url)
            }

            val result = ZigZagJazzClubWebsiteImporter(htmlFetcher, december).importEvents(listingUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val shows = result.events.filter { it.sourceUrl.endsWith("/keithchris") }
            shows.map { Triple(it.startTime, it.doorsTime, it.soldOut) } shouldBe
                listOf(
                    Triple(LocalTime.of(18, 0), LocalTime.of(17, 0), false),
                    Triple(LocalTime.of(20, 30), LocalTime.of(19, 45), true)
                )
            shows.map { it.sourceId } shouldBe listOf(shows[0].sourceId, "${shows[0].sourceId}-2030")
            shows.map { it.storedTitle() }.toSet() shouldBe setOf("A Soulful Christmas - Keith Tynes & Band")
        }
}
