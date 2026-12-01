package de.norm.events.scraper.gaertenderwelt

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [GaertenDerWeltOverviewPageScraper], parsing saved snapshots of the park's
 * `/events/veranstaltungen/` listing (captured 6 August 2026).
 *
 * The first-page snapshot is the breadth filter's regression guard: of its five rows, four are
 * guided tours and workshops and only the games night is programme.
 */
class GaertenDerWeltOverviewPageScraperTest {
    private val scraper = GaertenDerWeltOverviewPageScraper()
    private val overviewHtml = "gaertenderwelt/gaertenderwelt-overview.html"
    private val page2Html = "gaertenderwelt/gaertenderwelt-overview-page2.html"
    private val lastHtml = "gaertenderwelt/gaertenderwelt-overview-last.html"
    private val runsHtml = "gaertenderwelt/gaertenderwelt-overview-runs.html"
    private val runsPage2Html = "gaertenderwelt/gaertenderwelt-overview-runs-page2.html"

    @Test
    fun `keeps only the staged programme on a listing page`() {
        val events = scraper.scrape(fixtureDocument(overviewHtml, LISTING_URL), LISTING_URL)

        // Five rows: two Führungen, two Workshops, and the uncategorised games night.
        events shouldHaveSize 1
        events.single().title shouldBe "Spieleabend"
    }

    @Test
    fun `parses a concert row in full`() {
        val events = scraper.scrape(fixtureDocument(page2Html, LISTING_URL), LISTING_URL)
        val concert = events.single { it.title == "Agnes Obel" }

        concert.eventType shouldBe EventType.CONCERT.name
        concert.eventDate shouldBe LocalDate.of(2026, 8, 15)
        concert.startTime shouldBe LocalTime.of(19, 0)
        concert.sourceUrl shouldBe "$LISTING_URL/detail/2026-08-15_1900/agnes-obel/"
        concert.sourceId shouldBe "gaerten_der_welt:2026-08-15_1900/agnes-obel"
        concert.imageUrl shouldBe
            "https://www.gaertenderwelt.de/fileadmin/_processed_/f/0/csm_gdw_events_AgnesObel_2025__Alex_Bruel_Flagstad___1__a0332c56eb.png"
        concert.ticketUrl?.startsWith("https://www.eventim.de/event/agnes-obel-gaerten-der-welt-21055531/") shouldBe true
        concert.soldOut shouldBe false
    }

    @Test
    fun `types the open-air cinema from the park's category rather than the title`() {
        val events = scraper.scrape(fixtureDocument(page2Html, LISTING_URL), LISTING_URL)
        val screening = events.single { it.title.startsWith("Wanderkino") }

        screening.eventType shouldBe EventType.SCREENING.name
        screening.eventDate shouldBe LocalDate.of(2026, 8, 20)
        screening.startTime shouldBe LocalTime.of(21, 0)
        // The park sells no ticket for this one.
        screening.ticketUrl.shouldBeNull()
    }

    @Test
    fun `infers a type from the title when the park files a row under no category`() {
        val gamesNight = scraper.scrape(fixtureDocument(overviewHtml, LISTING_URL), LISTING_URL).single()

        // "Spieleabend": a games night is a quiz.
        gamesNight.eventType shouldBe EventType.QUIZ.name
        gamesNight.eventDate shouldBe LocalDate.of(2026, 8, 14)
        gamesNight.startTime shouldBe LocalTime.of(17, 30)
        // "17.30 – 21 Uhr": the stamp gives the start, the cell the end (#2970).
        gamesNight.endDate shouldBe LocalDate.of(2026, 8, 14)
        gamesNight.endTime shouldBe LocalTime.of(21, 0)
        gamesNight.subtitle shouldBe "Jeden 2. Freitag im Monat"
    }

    @Test
    fun `keeps no end for a row whose time cell is a single clock`() {
        val screening = scraper.scrape(fixtureDocument(page2Html, LISTING_URL), LISTING_URL).single { it.title.startsWith("Wanderkino") }

        // "21.00 Uhr".
        screening.endDate.shouldBeNull()
        screening.endTime.shouldBeNull()
    }

    @Test
    fun `rolls an end before the start to the next morning`() {
        val lateNight = scraper.scrape(row(stamp = "2026-12-31_2200", time = "22 – 2 Uhr"), LISTING_URL).single()

        lateNight.eventDate shouldBe LocalDate.of(2026, 12, 31)
        lateNight.endDate shouldBe LocalDate.of(2027, 1, 1)
        lateNight.endTime shouldBe LocalTime.of(2, 0)
    }

    private fun row(
        stamp: String,
        time: String
    ): Document =
        Jsoup.parse(
            """
            <html><body><div class="tx-events2"><div class="list">
              <div class="eventWrapper">
                <div class="category">Konzerte</div>
                <div class="eventInner">
                  <h3 class="media-heading"><a href="/events/veranstaltungen/detail/$stamp/silvester/">Silvester</a></h3>
                  <div class="time">$time</div>
                </div>
              </div>
            </div></div></body></html>
            """.trimIndent(),
            LISTING_URL
        )

    @Test
    fun `types an uncategorised classical open-air as a concert with the genre Klassik (event 16278)`() {
        val html =
            """
            <html><body><div class="tx-events2"><div class="list">
              <div class="eventWrapper">
                <div class="category"></div>
                <div class="eventInner">
                  <h3 class="media-heading"><a href="/events/veranstaltungen/detail/2027-08-28_1900/viva-la-musica-2027-summertime/">Viva la musica 2027 – Summertime</a></h3>
                  <div class="time">19.00 Uhr</div>
                  <p class="textMedium">Jährliches Klassik-Open-Air-Highlight mit großem Feuerwerk</p>
                </div>
              </div>
            </div></div></body></html>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html, LISTING_URL), LISTING_URL).single()

        event.eventType shouldBe EventType.CONCERT.name
        event.genre shouldBe "Klassik"
    }

    @Test
    fun `stores the row teaser as the subtitle`() {
        val events = scraper.scrape(fixtureDocument(lastHtml, LISTING_URL), LISTING_URL)

        events.single().subtitle shouldBe "Treibende Beats, legendäre Hits und euphorische Partystimmung!"
    }

    @Test
    fun `follows the paginator's next link`() {
        val page1 = fixtureDocument(overviewHtml, LISTING_URL)

        scraper.nextPageUrl(page1, LISTING_URL) shouldBe "https://www.gaertenderwelt.de/events/veranstaltungen/page2/"
    }

    @Test
    fun `reports no next page on the last one`() {
        val last = fixtureDocument(lastHtml, LISTING_URL)

        scraper.nextPageUrl(last, LISTING_URL).shouldBeNull()
        last.select(".paginationWrapper").isEmpty() shouldBe false
    }

    @Test
    fun `returns no events for a listing with no rows`() {
        val empty = Jsoup.parse("""<html><body><div class="tx-events2"><div class="list"></div></div></body></html>""", LISTING_URL)

        scraper.scrape(empty, LISTING_URL) shouldHaveSize 0
        scraper.nextPageUrl(empty, LISTING_URL).shouldBeNull()
    }

    @Test
    fun `skips a row whose detail link carries no date stamp`() {
        val unstamped =
            Jsoup.parse(
                """
                <html><body><div class="tx-events2"><div class="list">
                  <div class="eventWrapper">
                    <div class="category">Konzerte</div>
                    <div class="eventInner">
                      <h3 class="media-heading"><a href="/events/veranstaltungen/detail/some-band/">Some Band</a></h3>
                    </div>
                  </div>
                </div></div></body></html>
                """.trimIndent(),
                LISTING_URL
            )

        scraper.scrape(unstamped, LISTING_URL) shouldHaveSize 0
    }

    @Test
    fun `stores an exhibition listed with its whole run as one event from the first day to the last`() {
        // Captured 4 October 2026: the row's href stamps the next open day, its date cell the run.
        val run = scraper.scrape(fixtureDocument(runsHtml, LISTING_URL), LISTING_URL).single { it.eventType == EventType.EXHIBITION.name }

        run.title shouldBe "Zwischen Himmel und Erde: Ausstellung"
        run.eventDate shouldBe LocalDate.of(2026, 9, 1)
        run.endDate shouldBe LocalDate.of(2026, 11, 1)
        run.startTime shouldBe LocalTime.of(9, 0)
        run.endTime.shouldBeNull()
        run.sourceId shouldBe "gaerten_der_welt:zwischen-himmel-und-erde-ausstellung"
        run.sourceUrl shouldBe "$LISTING_URL/detail/2026-10-04_0900/zwischen-himmel-und-erde-ausstellung/"
    }

    @Test
    fun `keeps a one-day row on the same page dated and keyed by its stamp`() {
        val gamesNight = scraper.scrape(fixtureDocument(runsHtml, LISTING_URL), LISTING_URL).single { it.title == "Spieleabend" }

        gamesNight.eventDate shouldBe LocalDate.of(2026, 10, 9)
        gamesNight.endDate shouldBe LocalDate.of(2026, 10, 9)
        gamesNight.sourceId shouldBe "gaerten_der_welt:2026-10-09_1730/spieleabend-1-1"
    }

    @Test
    fun `keeps the stamped night of a show listed over several nights`() {
        val droneShow = scraper.scrape(fixtureDocument(runsPage2Html, LISTING_URL), LISTING_URL).single { it.title.startsWith("Drone Art Show") }

        // "22.10.2026 - 24.10.2026" under "Konzerte": each night is its own show.
        droneShow.eventType shouldBe EventType.CONCERT.name
        droneShow.eventDate shouldBe LocalDate.of(2026, 10, 22)
        droneShow.endDate shouldBe LocalDate.of(2026, 10, 22)
        droneShow.endTime shouldBe LocalTime.of(21, 0)
        droneShow.sourceId shouldBe "gaerten_der_welt:2026-10-22_2000/drone-art-show-harry-potter"
    }

    @Test
    fun `reads the park-events markup, and a run stamped without a time has no start`() {
        // Event 11795: the page after the plugin change has no tx-events2 wrapper.
        val page =
            Jsoup.parse(
                """<html><body><div class="list scroll-container"><div class="eventWrapper "><div class="date">04.11.2026 - 17.01.2027</div>
                <div class="category">Ausstellungen</div><h3 class="media-heading">
                <a href="/events/veranstaltungen/detail/2026-11-04_0000/bestehendes-bewahren/">Bestehendes bewahren</a></h3>
                </div></div></body></html>""",
                LISTING_URL
            )

        val run = scraper.scrape(page, LISTING_URL).single()

        run.eventDate shouldBe LocalDate.of(2026, 11, 4)
        run.endDate shouldBe LocalDate.of(2027, 1, 17)
        run.startTime.shouldBeNull()
        run.sourceId shouldBe "gaerten_der_welt:bestehendes-bewahren"
    }

    private companion object {
        private const val LISTING_URL = "https://www.gaertenderwelt.de/events/veranstaltungen"
    }
}
