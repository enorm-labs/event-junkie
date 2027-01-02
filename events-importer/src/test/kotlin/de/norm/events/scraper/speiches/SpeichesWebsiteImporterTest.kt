package de.norm.events.scraper.speiches

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class SpeichesWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "http://www.rockradio.de/rr_termine_speiche_werbung_termine_raumerstr.php"
    private val importer = importerOn("2026-10-08")

    private fun importerOn(day: String) = SpeichesWebsiteImporter(htmlFetcher, Clock.fixed(Instant.parse("${day}T12:00:00Z"), ZoneOffset.UTC))

    private fun pageOf(id: Int) = "http://www.rockradio.de/veranstaltungen_info.php?auswahl_lfdnr=$id"

    private fun servePage(
        id: Int,
        html: String
    ) {
        coEvery { htmlFetcher.fetchDocument(pageOf(id)) } returns Jsoup.parse(html, pageOf(id))
    }

    private fun table(vararg rows: Pair<Int, String>) =
        rows.joinToString("", "<table>", "</table>") { (id, date) ->
            val link = "<a href='veranstaltungen_info.php?auswahl_lfdnr=$id'>"
            "<tr><td>$link$date</a></td><td>20.00</td><td>${link}Konzert</a><br>Ort: Speiche</td><td></td><td>Proud Fools - Blues</td></tr>"
        }

    private fun serve(html: String) {
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(document = Jsoup.parse(html, sourceUrl), etag = "\"e1\"", lastModified = null)
    }

    @Test
    fun `imports the fixture and passes the validator on`() =
        runTest {
            serve(fixtureText("speiches/speiches-overview.html"))

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 40
            result.etag shouldBe "\"e1\""
        }

    // Event 22606.
    @Test
    fun `drops a near 1 January placeholder whose page prints 2039, and fetches no other page`() =
        runTest {
            serve(table(48001 to "Fr&nbsp;31.12.", 47540 to "Sa&nbsp;01.01.", 48003 to "So&nbsp;02.01."))
            servePage(47540, fixtureText("speiches/speiches-event-placeholder.html"))

            val result = importerOn("2027-12-10").importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.map { it.eventDate } shouldContainExactly listOf(LocalDate.of(2027, 12, 31), LocalDate.of(2028, 1, 2))
            result.complete shouldBe true
            result.spared shouldHaveSize 0
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `drops a far 1 January placeholder although its page would agree, and does not fetch the page`() =
        runTest {
            serve(table(48345 to "Mo&nbsp;01.01.", 48005 to "Fr&nbsp;07.01."))
            servePage(48345, "<table><tr><td>01.01.2029</td></tr><tr><td>20.00 Uhr</td></tr></table>")

            val result = importerOn("2028-01-02").importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.map { it.eventDate } shouldContainExactly listOf(LocalDate.of(2028, 1, 7))
            coVerify(exactly = 0) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `drops every 1 January row of the fixture a year ahead and fetches no page`() =
        runTest {
            serve(fixtureText("speiches/speiches-overview.html"))

            val result = importerOn("2027-01-02").importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.filter { it.eventDate == LocalDate.of(2028, 1, 1) } shouldHaveSize 0
            result.events.any { it.eventDate == LocalDate.of(2027, 1, 3) } shouldBe true
            result.complete shouldBe true
            result.spared shouldHaveSize 0
            coVerify(exactly = 0) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `keeps a 1 January concert whose page prints the same date`() =
        runTest {
            serve(table(48001 to "Do&nbsp;31.12.", 48002 to "Fr&nbsp;01.01.", 48003 to "Sa&nbsp;02.01."))
            servePage(48002, "<table><tr><td>01.01.2027</td></tr><tr><td>20.00 Uhr</td></tr></table>")

            val result = importerOn("2026-12-20").importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.map { it.eventDate } shouldContainExactly
                listOf(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 2))
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `keeps a 1 January row whose page fails or prints no date`() =
        runTest {
            serve(table(48002 to "Fr&nbsp;01.01.", 48004 to "Fr&nbsp;01.01."))
            coEvery { htmlFetcher.fetchDocument(pageOf(48002)) } throws IllegalStateException("503")
            servePage(48004, "<p>rockradio.de</p>")

            val result = importerOn("2026-12-20").importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.map { it.detailUnavailable } shouldContainExactly listOf(true, true)
        }
}
