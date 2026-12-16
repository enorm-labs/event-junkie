package de.norm.events.scraper.huxleys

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
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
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

/**
 * Unit tests for [HuxleysWebsiteImporter].
 *
 * Uses static HTML fixtures and a mocked [HtmlFetcher]. The focus is the merge, which is unusual
 * here in two ways: the detail page has no heading, so the **overview's** title wins; and a
 * relocation is announced only in the listing's change note, so the overview's status wins too.
 */
class HuxleysWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private lateinit var importer: HuxleysWebsiteImporter

    private val overviewUrl = "https://huxleysneuewelt.de/events"
    private val thieveryUrl = "https://huxleysneuewelt.de/event/2026-08-02-thievery-corporation"
    private val kardUrl = "https://huxleysneuewelt.de/event/2026-09-01-kard"
    private val currentJoysUrl = "https://huxleysneuewelt.de/event/2026-08-18-current-joys"
    private val rockLegendsUrl = "https://huxleysneuewelt.de/event/2026-11-06-rock-legends"
    private val corruptedBloodUrl = "https://huxleysneuewelt.de/event/2026-09-04-corrupted-blood-club-show"

    /**
     * The two elements that make a label showcase recognisable, written out rather than captured:
     * the venue's real page carries them among 3000 lines of theme markup, and the point of the
     * test is the `.tourtitel` credit beside a title that repeats the label's name.
     */
    private val labelShowcaseDetailPage =
        """
        <html><head><meta property="og:title" content="Corrupted Blood Club Show - Huxleys Neue Welt"></head>
        <body><article class="event">
          <div class="tourtitel"><span>Corrupted Blood Records presents</span></div>
        </article></body></html>
        """.trimIndent()

    @BeforeEach
    fun setUp() {
        importer = HuxleysWebsiteImporter(htmlFetcher)

        coEvery { htmlFetcher.fetch(overviewUrl, any(), any()) } returns
            FetchResult.Success(
                document = fixtureDocument("huxleys/huxleys-overview.html", overviewUrl),
                etag = "\"huxleys-etag\"",
                lastModified = "Sat, 01 Aug 2026 03:00:00 GMT"
            )

        stubFetcher(
            thieveryUrl to "huxleys/huxleys-detail-soldout.html",
            kardUrl to "huxleys/huxleys-detail-simple.html",
            currentJoysUrl to "huxleys/huxleys-detail-relocated.html",
            rockLegendsUrl to "huxleys/huxleys-detail-cancelled.html",
            fetcher = htmlFetcher
        )

        val stubbed = setOf(thieveryUrl, kardUrl, currentJoysUrl, rockLegendsUrl)
        coEvery { htmlFetcher.fetchDocument(match { it !in stubbed }) } returns Jsoup.parse("<html><body></body></html>", overviewUrl)
    }

    private fun event(
        result: ImportResult,
        slug: String
    ): ScrapedEvent {
        result.shouldBeInstanceOf<ImportResult.Success>()
        return result.events.first { it.sourceId == "huxleys:$slug" }
    }

    @Test
    fun `imports all events and propagates conditional headers`() =
        runTest {
            val result = importer.importEvents(overviewUrl)
            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 107
            result.etag shouldBe "\"huxleys-etag\""
            result.lastModified shouldBe "Sat, 01 Aug 2026 03:00:00 GMT"
        }

    @Test
    fun `merges the detail page's tour name, image, genre and promoter onto the listing`() =
        runTest {
            val thievery = event(importer.importEvents(overviewUrl), "2026-08-02-thievery-corporation")
            // Only the detail page carries these:
            thievery.description.shouldNotBeNull()
            thievery.imageUrl.shouldNotBeNull()
            thievery.ticketUrl.shouldNotBeNull()
            thievery.genre shouldBe "Electronic, Fusion, Indietronica"
            thievery.promoters shouldContainExactly listOf("Trinity Music")
            // The subtitle combines the detail page's tour name with the listing's support line.
            thievery.subtitle shouldBe "30TH ANNIVERSARY TOUR | + Support: PECES RAROS"
            thievery.soldOut shouldBe true
            thievery.eventDate shouldBe LocalDate.of(2026, 8, 2)
            thievery.startTime shouldBe LocalTime.of(20, 0)
        }

    @Test
    fun `keeps the listing's title, since the detail page has no heading`() =
        runTest {
            // og:title would give the same act here, but the listing is the venue's own display text.
            event(importer.importEvents(overviewUrl), "2026-09-01-kard").title shouldBe "KARD"
        }

    @Test
    fun `keeps the listing's support acts through the merge`() =
        runTest {
            event(importer.importEvents(overviewUrl), "2026-08-02-thievery-corporation").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Thievery Corporation", ArtistRole.HEADLINER, titleDerived = true),
                    ScrapedArtist("PECES RAROS", ArtistRole.SUPPORT)
                )
        }

    @Test
    fun `stores no artist for a label showcase, whose credit only the detail page carries`() =
        runTest {
            // The listing shows a bare concert title and would mint the night's own name as a
            // performer; only `.tourtitel` says the label is presenting. Neither page can reach that
            // conclusion alone, which is why the merge rebuilds the lineup instead of picking one.
            coEvery { htmlFetcher.fetchDocument(corruptedBloodUrl) } returns
                Jsoup.parse(labelShowcaseDetailPage, corruptedBloodUrl)

            val showcase = event(importer.importEvents(overviewUrl), "2026-09-04-corrupted-blood-club-show")
            showcase.title shouldBe "Corrupted Blood Club Show"
            showcase.subtitle shouldBe "Corrupted Blood Records presents"
            showcase.eventType shouldBe "CONCERT"
            showcase.artists.shouldBeEmpty()
        }

    @Test
    fun `keeps a podcast tour a show and bills its host through the merge`() =
        runTest {
            // Event 14046: the listing types the bare title a concert; only the detail page's `podcast` tag says otherwise.
            val zeiglerUrl = "https://huxleysneuewelt.de/event/2027-12-07-arnd-zeigler"
            val listing =
                """
                <html><body><ul><li class="event-item">
                <a href="$zeiglerUrl">
                <div class="date">07<span>Dezember</span></div>
                <div class="details"><div class="time">Beginn: 20:00</div><span class="eventname">Arnd Zeigler</span></div>
                </a></li></ul></body></html>
                """.trimIndent()
            val detail =
                """
                <html><head><meta property="og:title" content="Arnd Zeigler - Huxleys Neue Welt"></head>
                <body><article class="event event-tags-podcast"></article></body></html>
                """.trimIndent()
            coEvery { htmlFetcher.fetch(overviewUrl, any(), any()) } returns
                FetchResult.Success(Jsoup.parse(listing, overviewUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(zeiglerUrl) } returns Jsoup.parse(detail, zeiglerUrl)

            val zeigler = event(importer.importEvents(overviewUrl), "2027-12-07-arnd-zeigler")
            zeigler.eventType shouldBe "SHOW"
            zeigler.artists.map { it.name } shouldContainExactly listOf("Arnd Zeigler")
        }

    @Test
    fun `keeps an interpretation credit a show with no act through the merge`() =
        runTest {
            // Event 18794: the listing types the work's title a concert; only the detail page's tour name credits the company (#6680).
            val weckerUrl = "https://huxleysneuewelt.de/event/2027-12-06-die-drei-und-der-seltsame-wecker"
            val listing =
                """
                <html><body><ul><li class="event-item">
                <a href="$weckerUrl">
                <div class="date">06<span>Dezember</span></div>
                <div class="details"><div class="time">Beginn: 20:00</div><span class="eventname">Die drei ??? und der seltsame Wecker</span></div>
                </a></li></ul></body></html>
                """.trimIndent()
            coEvery { htmlFetcher.fetch(overviewUrl, any(), any()) } returns
                FetchResult.Success(Jsoup.parse(listing, overviewUrl), etag = null, lastModified = null)
            stubFetcher(weckerUrl to "huxleys/huxleys-detail-interpretiert.html", fetcher = htmlFetcher)

            val wecker = event(importer.importEvents(overviewUrl), "2027-12-06-die-drei-und-der-seltsame-wecker")
            wecker.title shouldBe "Die drei ??? und der seltsame Wecker"
            wecker.subtitle shouldBe "DAS VPT INTERPRETIERT:"
            wecker.eventType shouldBe "SHOW"
            wecker.artists.shouldBeEmpty()
        }

    // #5809: the merge joins the tour name to the listing's support line, so the bare `+` is no longer at the start.
    @Test
    fun `bills a bare plus support act after the detail page's tour name`() =
        runTest {
            val betontodUrl = "https://huxleysneuewelt.de/event/2026-10-17-betontod"
            val listing =
                """
                <html><body><ul><li class="event-item">
                <a href="$betontodUrl">
                <div class="details"><div class="time">Beginn: 20:00</div><span class="eventname">Betontod</span>
                <span class="support">+ ROGERS</span></div>
                </a></li></ul></body></html>
                """.trimIndent()
            val detail =
                """
                <html><head><meta property="og:title" content="Betontod - Huxleys Neue Welt"></head>
                <body><article class="event"><div class="tourtitel"><span>Tour 2026</span></div></article></body></html>
                """.trimIndent()
            coEvery { htmlFetcher.fetch(overviewUrl, any(), any()) } returns
                FetchResult.Success(Jsoup.parse(listing, overviewUrl), etag = null, lastModified = null)
            coEvery { htmlFetcher.fetchDocument(betontodUrl) } returns Jsoup.parse(detail, betontodUrl)

            val betontod = event(importer.importEvents(overviewUrl), "2026-10-17-betontod")
            betontod.subtitle shouldBe "Tour 2026 | + ROGERS"
            betontod.artists shouldContainExactly
                listOf(
                    ScrapedArtist("Betontod", ArtistRole.HEADLINER, titleDerived = true),
                    ScrapedArtist("ROGERS", ArtistRole.SUPPORT)
                )
        }

    @Test
    fun `keeps the relocation the detail page does not know about`() =
        runTest {
            // The note lives only on the listing; the detail page would report SCHEDULED.
            val currentJoys = event(importer.importEvents(overviewUrl), "2026-08-18-current-joys")
            currentJoys.status shouldBe "RELOCATED"
            // …while still taking that page's price and promoter.
            currentJoys.priceNote shouldBe "VVK: 28 € (zzgl. Gebühr)"
            currentJoys.promoters shouldContainExactly listOf("Puschen")
        }

    @Test
    fun `keeps the cancelled status through the merge`() =
        runTest {
            event(importer.importEvents(overviewUrl), "2026-11-06-rock-legends").status shouldBe "CANCELLED"
        }

    @Test
    fun `stores no act for a package tour through the merge`() =
        runTest {
            // The merge rebuilds the lineup from the listing's title, so the detail page alone proves nothing (#4513).
            val rockLegends = event(importer.importEvents(overviewUrl), "2026-11-06-rock-legends")
            rockLegends.title shouldBe "Rock Legends"
            rockLegends.artists.shouldBeEmpty()
        }

    @Test
    fun `keeps a card whose permalink is a bare post id, dated from its detail page`() =
        runTest {
            // The live card as the listing prints it: a year-less `.date` cell and no ISO prefix in the link.
            val listing =
                """
                <html><body><ul><li class="event-item">
                <a href="https://huxleysneuewelt.de/event/9740">
                <div class="date">10<span>März</span></div>
                <div class="details"><div class="time">Beginn: 20:00 | Einlass: 19:00</div><span class="eventname">PALACE</span></div>
                </a></li></ul></body></html>
                """.trimIndent()
            val palaceUrl = "https://huxleysneuewelt.de/event/9740"
            coEvery { htmlFetcher.fetch(overviewUrl, any(), any()) } returns
                FetchResult.Success(Jsoup.parse(listing, overviewUrl), etag = null, lastModified = null)
            stubFetcher(palaceUrl to "huxleys/huxleys-detail-id-only.html", fetcher = htmlFetcher)

            val palace = event(importer.importEvents(overviewUrl), "9740")
            palace.title shouldBe "PALACE"
            palace.eventDate shouldBe LocalDate.of(2027, 3, 10)
            palace.startTime shouldBe LocalTime.of(20, 0)
            palace.promoters shouldContainExactly listOf("Trinity Music")
        }

    @Test
    fun `degrades to listing data when a detail page is unavailable`() =
        runTest {
            val other = event(importer.importEvents(overviewUrl), "2026-08-07-electric-bassboy")
            other.title shouldBe "Electric Bassboy"
            other.eventDate shouldBe LocalDate.of(2026, 8, 7)
            other.soldOut shouldBe true
            other.genre.shouldBeNull()
        }
}
