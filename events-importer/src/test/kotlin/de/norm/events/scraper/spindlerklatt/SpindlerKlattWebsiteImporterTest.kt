package de.norm.events.scraper.spindlerklatt

import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class SpindlerKlattWebsiteImporterTest {
    private lateinit var importer: SpindlerKlattWebsiteImporter
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://www.spindlerklatt.com/club"

    @BeforeEach
    fun setUp() {
        importer = SpindlerKlattWebsiteImporter(htmlFetcher)
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("spindlerklatt/spindlerklatt-overview.html", sourceUrl),
                etag = "W/\"spindlerklatt-club\"",
                lastModified = "Sat, 17 Oct 2026 08:00:00 GMT"
            )
    }

    @Test
    fun `importEvents reads the whole programme from one page`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 6
            result.complete shouldBe true
        }

    @Test
    fun `a ditix night reads its page, a night with another link is not fetched`() =
        runTest {
            val listing =
                """
                <a class="card" href="$UE30"><span class="meta">Sa · 03.04. · 22:00 Uhr</span><h3>Ü30 Party Berlin</h3></a>
                <a class="card" href="$MEGA"><span class="meta">Sa · 20.03. · 22:00 Uhr</span><h3>Die Mega 2000er &amp; 2010er Party</h3></a>
                <a class="card" href="https://www.newyearseve.berlin/"><span class="meta">Do · 31.12. · 21:00 Uhr</span><h3>New Years Eve</h3></a>
                """.trimIndent()
            coEvery { htmlFetcher.fetch(sourceUrl, any(), any(), any()) } returns
                FetchResult.Success(document = Jsoup.parse(listing, sourceUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(UE30) } returns fixtureDocument("ditix/ditix-ue30-party.html", UE30)
            coEvery { htmlFetcher.fetchDocument(MEGA) } throws IllegalStateException("page down")

            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val party = result.events.single { it.sourceUrl == UE30 }
            party.endDate shouldBe LocalDate.of(2027, 4, 4)
            party.endTime shouldBe LocalTime.of(4, 0)
            party.pricePresale shouldBe "11.99".toBigDecimal()
            party.genre.shouldNotBeNull()
            party.description.shouldNotBeNull()
            party.promoters shouldContainExactly listOf("Ü30 Party Berlin")
            party.promoterWebsites shouldBe mapOf("Ü30 Party Berlin" to "https://www.ue30party-berlin.de")
            party.detailUnavailable shouldBe false

            val mega = result.events.single { it.sourceUrl == MEGA }
            mega.detailUnavailable shouldBe true
            mega.description.shouldBeNull()

            result.events.single { it.title == "New Years Eve" }.sourceUrl shouldBe sourceUrl
            coVerify(exactly = 0) { htmlFetcher.fetchDocument("https://www.newyearseve.berlin/") }
        }

    @Test
    fun `a night the page credits to no series credits the site it links`() {
        val listed =
            ScrapedEvent(
                title = "Die Mega 2000er & 2010er Party",
                eventDate = LocalDate.of(2027, 3, 20),
                sourceUrl = MEGA,
                sourceId = "spindler_klatt:2027-03-20"
            )

        val event = withSpindlerKlattDitixPage(listed, fixtureDocument("ditix/ditix-mega-party.html", MEGA)).shouldNotBeNull()

        event.promoters.shouldBeEmpty()
        event.promoterLinks shouldContainExactly listOf("https://www.diemegaparty.de")
        event.pricePresale shouldBe "9.99".toBigDecimal()
    }

    private companion object {
        const val UE30 = "https://partytickets.ditix.shop/event/4rq6wf1vsjof40zj"
        const val MEGA = "https://partytickets.ditix.shop/event/8e1wvlbon925j1x0"
    }
}
