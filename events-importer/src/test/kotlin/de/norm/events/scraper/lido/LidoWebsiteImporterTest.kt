package de.norm.events.scraper.lido

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.FetchResult
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Unit tests for [LidoWebsiteImporter].
 *
 * Focuses on the overview ↔ detail merge behaviour: the detail page supplies
 * prices/description/ticket/image, while the overview keeps the date, status, sold-out flag, and
 * artist roster. A night the event page types `PARTY` keeps no act, and a teaser entry, which
 * has no subtitle, takes its acts from the event page's header.
 */
class LidoWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private lateinit var importer: LidoWebsiteImporter
    private val sourceUrl = "https://www.lido-berlin.de/"
    private val sorryUrl = "https://www.lido-berlin.de/events/2026-06-15-sorry"

    @BeforeEach
    fun setUp() {
        importer = LidoWebsiteImporter(htmlFetcher)

        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("lido/lido-overview.html", sourceUrl),
                etag = "\"lido-etag\"",
                lastModified = "Wed, 17 Jun 2026 10:00:00 GMT"
            )

        stubFetcher(sorryUrl to "lido/lido-detail-sorry.html", fetcher = htmlFetcher)

        // Every other event's detail page is unavailable, so the importer degrades
        // to overview data (which already carries a real date, so nothing is dropped).
        coEvery { htmlFetcher.fetchDocument(match { it != sorryUrl }) } returns
            Jsoup.parse("<html><body></body></html>", sourceUrl)
    }

    private fun events(result: ImportResult): List<ScrapedEvent> {
        result.shouldBeInstanceOf<ImportResult.Success>()
        return result.events
    }

    @Test
    fun `imports all events and propagates conditional headers`() =
        runTest {
            val result = importer.importEvents(sourceUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 5
            result.etag shouldBe "\"lido-etag\""
            result.lastModified shouldBe "Wed, 17 Jun 2026 10:00:00 GMT"
        }

    @Test
    fun `merges detail prices, description and image with overview date and artists`() =
        runTest {
            val sorry = events(importer.importEvents(sourceUrl)).first { it.title == "SORRY" }
            // From the detail page:
            sorry.pricePresale shouldBe BigDecimal("25.00")
            sorry.priceBoxOffice shouldBe BigDecimal("30.00")
            sorry.ticketUrl!! shouldContain "tixforgigs.com"
            sorry.imageUrl!! shouldContain "kulturhaeuser-production"
            sorry.description.shouldNotBeNull()
            // From the overview page (the detail header has neither date nor roster):
            sorry.eventDate shouldBe LocalDate.of(2026, 6, 15)
            sorry.eventType shouldBe "CONCERT"
            sorry.promoters shouldContainExactly listOf("Puschen")
            sorry.artists shouldContainExactly
                listOf(
                    ScrapedArtist("SORRY", ArtistRole.HEADLINER, titleDerived = true),
                    ScrapedArtist("SNAKE ORANGE CAKE", ArtistRole.SUPPORT)
                )
        }

    @Test
    fun `keeps the overview sold-out flag when the detail page is unavailable`() =
        runTest {
            val publicEnemy = events(importer.importEvents(sourceUrl)).first { it.title == "PUBLIC ENEMY" }
            publicEnemy.soldOut shouldBe true
        }

    @Test
    fun `keeps the overview cancelled status when the detail page is unavailable`() =
        runTest {
            val pangea = events(importer.importEvents(sourceUrl)).first { it.title == "TOGETHER PANGEA" }
            pangea.status shouldBe "CANCELLED"
        }

    /**
     * A home page whose only event is in the `teaser__next-events` block, which has no type label
     * and no subtitle, and that event's page. [subtitle] is the inner HTML of the page's subtitle.
     */
    private suspend fun importTeased(
        slug: String,
        title: String,
        typeLabel: String,
        subtitle: String? = null
    ): ScrapedEvent {
        val subtitleBlock = subtitle?.let { "<div class=\"event-ticket__content__subtitle\">$it</div>" }.orEmpty()
        val overview =
            """
            <html><body><div class="teaser__next-events__wrapper__event">
              <div class="teaser__next-events__wrapper__event__date__time">19:00</div>
              <div class="teaser__next-events__wrapper__event__title">
                <a href="/events/$slug"><div class="boad-line board-line--0">$title </div></a>
              </div>
            </div></body></html>
            """.trimIndent()
        val detail =
            """
            <html><body><article class="event"><header class="event-ticket">
              <div class="event-ticket__content"><h1 class="event-ticket__content__title"><a href="/events/$slug">$title</a></h1>$subtitleBlock</div>
              <div class="event-ticket__type"><div class="event-ticket__type__label">$typeLabel</div></div>
            </header></article></body></html>
            """.trimIndent()
        val detailUrl = "$sourceUrl" + "events/$slug"
        coEvery { htmlFetcher.fetch(sourceUrl, any(), any()) } returns
            FetchResult.Success(document = Jsoup.parse(overview, sourceUrl), etag = null, lastModified = null)
        coEvery { htmlFetcher.fetchDocument(detailUrl) } returns Jsoup.parse(detail, detailUrl)
        return events(importer.importEvents(sourceUrl)).single()
    }

    // The 2026-12-04 home page carried the night only in the teaser, and its title has no party word (#6018).
    @Test
    fun `bills nobody at a night the teaser guesses a concert and the event page types a party`() =
        runTest {
            val night =
                importTeased("2026-12-04-the-early-days---let-s-dance-to-joy-division", "THE EARLY DAYS • LET'S DANCE TO JOY DIVISION", "Party")

            night.eventType shouldBe "PARTY"
            night.artists.shouldBeEmpty()
            night.eventDate shouldBe LocalDate.of(2026, 12, 4)
        }

    // The #1530 shape: a concert on its own day, which the article list leaves out.
    @Test
    fun `keeps the teaser's act at a night the event page types a concert`() =
        runTest {
            val concert = importTeased("2026-09-16-vtoroi-ka-", "VTOROI KA", "Konzert")

            concert.eventType shouldBe "CONCERT"
            concert.artists shouldContainExactly listOf(ScrapedArtist("VTOROI KA", ArtistRole.HEADLINER, titleDerived = true))
        }

    // The 2026-12-05 home page carried the night only in the teaser, and only the event page names the support (#6022).
    @Test
    fun `bills the support act of a teased concert from the event page's subtitle`() =
        runTest {
            val concert = importTeased("2026-12-05-guana-batz", "GUANA BATZ", "Konzert", subtitle = "+LA MAFIA DEL BAILE")

            concert.subtitle shouldBe "+LA MAFIA DEL BAILE"
            concert.artists shouldContainExactly
                listOf(
                    ScrapedArtist("GUANA BATZ", ArtistRole.HEADLINER, titleDerived = true),
                    ScrapedArtist("LA MAFIA DEL BAILE", ArtistRole.SUPPORT)
                )
        }

    @Test
    fun `bills every support line of a teased concert and no notice under them`() =
        runTest {
            val concert =
                importTeased(
                    "2026-12-05-guana-batz",
                    "GUANA BATZ",
                    "Konzert",
                    subtitle = "„Back to the Jungle Tour 2026\"<br>Support: The Long Tall Texans<br>+ Bat<br><br>AUSVERKAUFT"
                )

            concert.artists.map { it.name to it.role } shouldContainExactly
                listOf(
                    "GUANA BATZ" to ArtistRole.HEADLINER,
                    "The Long Tall Texans" to ArtistRole.SUPPORT,
                    "Bat" to ArtistRole.SUPPORT
                )
            concert.statusNote shouldBe "AUSVERKAUFT"
        }

    @Test
    fun `bills the headliner alone at a teased concert whose event page subtitle names no support`() =
        runTest {
            val concert = importTeased("2026-12-05-guana-batz", "GUANA BATZ", "Konzert", subtitle = "„Back to the Jungle Tour 2026\"")

            concert.artists shouldContainExactly listOf(ScrapedArtist("GUANA BATZ", ArtistRole.HEADLINER, titleDerived = true))
        }

    // `J.A.W` is the promoter's night, not an act (#6056).
    @Test
    fun `bills only the act after the J A W night label`() =
        runTest {
            val concert = importTeased("2026-12-12-j-a-w-with-the-womack-sisters-live-", "J.A.W with THE WOMACK SISTERS (live)", "Concert")

            concert.artists shouldContainExactly listOf(ScrapedArtist("THE WOMACK SISTERS", ArtistRole.HEADLINER, titleDerived = true))
        }

    @Test
    fun `bills nobody at a teased party whose event page has a subtitle`() =
        runTest {
            val night = importTeased("2026-12-05-dancing-with-myself-", "DANCING WITH MYSELF", "Party", subtitle = "+LA MAFIA DEL BAILE")

            night.eventType shouldBe "PARTY"
            night.artists.shouldBeEmpty()
        }

    // The teaser has no subtitle, so the event page's `Live:` line is the only place the acts stand (#6031).
    @Test
    fun `bills the Live line's acts at a teased night from the event page`() =
        runTest {
            val night =
                importTeased(
                    "2027-09-30-new-waves-day-club-edition",
                    "NEW WAVES DAY CLUB EDITION",
                    "Concert",
                    subtitle = "Live: MOUTH ULCERS + THEN COMES SILENCE + THE DEPTHS"
                )

            night.artists shouldContainExactly
                listOf(
                    ScrapedArtist("MOUTH ULCERS", ArtistRole.HEADLINER),
                    ScrapedArtist("THEN COMES SILENCE", ArtistRole.HEADLINER),
                    ScrapedArtist("THE DEPTHS", ArtistRole.HEADLINER)
                )
        }

    @Test
    fun `bills nobody from a Live line at a teased party`() =
        runTest {
            val night =
                importTeased("2027-09-30-new-waves-day-club-edition", "NEW WAVES DAY CLUB EDITION", "Party", subtitle = "Live: MOUTH ULCERS + THE DEPTHS")

            night.artists.shouldBeEmpty()
        }
}
