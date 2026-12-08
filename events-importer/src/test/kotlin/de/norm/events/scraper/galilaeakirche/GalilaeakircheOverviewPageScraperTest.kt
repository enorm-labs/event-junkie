package de.norm.events.scraper.galilaeakirche

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class GalilaeakircheOverviewPageScraperTest {
    private val baseUrl = "https://galilaea-kirche.de/programm/"
    private val events = scrape(fixtureText("galilaeakirche/galilaeakirche-overview.html"))

    private fun scrape(html: String) = GalilaeakircheOverviewPageScraper().scrape(Jsoup.parse(html, baseUrl), baseUrl)

    private fun bySlug(slug: String): ScrapedEvent = events.single { it.sourceId == "galilaeakirche:$slug" }

    @Test
    fun `reads each upcoming event once and skips the archive`() {
        events shouldHaveSize 10
        events.map { it.eventDate }.min() shouldBe LocalDate.of(2026, 10, 16)
        events.none { it.sourceId == "galilaeakirche:pulp-what-do-you-do-for-an-encore" } shouldBe true
    }

    @Test
    fun `reads a concert with its date, start, category and image`() {
        val event = bySlug("mikail-yakut-kintos-dance-album-release")

        event.title shouldBe "Mikail Yakut: Kinto’s Dance – Album Release"
        event.eventDate shouldBe LocalDate.of(2026, 10, 17)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.eventType shouldBe EventType.CONCERT.name
        event.typeIsFallback shouldBe false
        event.status shouldBe EventStatus.SCHEDULED.name
        event.sourceUrl shouldBe "https://galilaea-kirche.de/event/mikail-yakut-kintos-dance-album-release/"
        event.imageUrl shouldBe "https://galilaea-kirche.de/wp-content/uploads/2026/09/mikail-yakut-nikodemuskirche-2-A2VJS3V9.webp"
        event.artists.map { it.name } shouldContainExactly listOf("Mikail Yakut")
    }

    @Test
    fun `bills the head of the title before the night's name`() {
        bySlug("david-moore-bing-ruth-graze-the-bell-solo-piano").artists.map { it.name } shouldContainExactly listOf("David Moore")
        bySlug("jimi-tenor-wormhole-mystic-record-release-show").artists.map { it.name } shouldContainExactly listOf("Jimi Tenor")
        bySlug("aniqo-pre-album-releaseshow-featuring-love-supreme-jonny").artists.map { it.name } shouldContainExactly listOf("ANIQO")
        bySlug("chorlibri-frauenchor-berlin-soloartists-2").artists.map { it.name } shouldContainExactly listOf("Chorlibri")
        bySlug("borderless-creatures-praesentiert-hybrid-concert-series-tag-3").artists.shouldBeEmpty()
    }

    @Test
    fun `bills each act of a pipe co-bill in title order`() {
        fun acts(title: String) = scrape(page(item("x", title, "Konzert"))).single().artists

        val duo = acts("Maurizio Ravalico | Isambard Khroustaliov – XX anniversary re-release concert")
        duo.map { it.name } shouldContainExactly listOf("Maurizio Ravalico", "Isambard Khroustaliov")
        duo.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.HEADLINER)

        acts("Zea | Jimi Tenor | Mikail Yakut – Live").map { it.name } shouldContainExactly listOf("Zea", "Jimi Tenor", "Mikail Yakut")
        acts("Zea – Live | Berlin").map { it.name } shouldContainExactly listOf("Zea")
        acts("Mikail Yakut: Kinto’s Dance – Album Release").map { it.name } shouldContainExactly listOf("Mikail Yakut")
    }

    @Test
    fun `maps the venue's categories and falls back on the title without one`() {
        bySlug("zeralda").eventType shouldBe EventType.SHOW.name
        bySlug("zeralda").artists.shouldBeEmpty()
        val uncategorised = bySlug("jimi-tenor-wormhole-mystic-record-release-show")
        uncategorised.eventType shouldBe EventType.CONCERT.name
        uncategorised.typeIsFallback shouldBe true
    }

    @Test
    fun `an event filed under two types takes the one its title names`() {
        val reading = scrape(page(item("lesung-am-abend", "Lesung am Abend", "Konzert", "Lesung"))).single()
        reading.eventType shouldBe EventType.READING.name
        reading.artists.shouldBeEmpty()

        val concert = scrape(page(item("zea-live", "Zea – Live", "Konzert", "Lesung"))).single()
        concert.eventType shouldBe EventType.CONCERT.name
        concert.artists.map { it.name } shouldBe listOf("Zea")
    }

    @Test
    fun `skips a market or an auction, whatever it is filed under`() {
        // The D.I.Y. market Saturdays of Nov–Dec 2026 are filed under `Konzert` and `Sonstiges` (#4041).
        val html =
            page(
                item("d-i-y-kunst-und-wintermarkt-6", "D.I.Y. Kunst und Wintermarkt", "Konzert", "Sonstiges"),
                item("czentrifuga-siebdruck-auktion", "CZentrifuga Siebdruck Auktion", "Sonstiges"),
                item("zea-live", "Zea – Live", "Konzert")
            )

        scrape(html).map { it.title } shouldContainExactly listOf("Zea – Live")
        isOutOfScope("Flohmarkt im Kirchhof") shouldBe true
        isOutOfScope("Jimi Tenor “Wormhole Mystic” Record Release Show") shouldBe false
    }

    @Test
    fun `leaves the start empty when the event states no time`() {
        bySlug("david-moore-bing-ruth-graze-the-bell-solo-piano").startTime.shouldBeNull()
    }

    @Test
    fun `reads a cancellation, a run of days and the venue's other time spellings`() {
        val html =
            """
            <div id="vsel">
              ${row(1, "a", "Sa. 07.11.26", "abgesagt", "Konzert")}
              ${row(2, "b", "Sa. 14.11.26", "Begin: 19:30 Uhr", "Film")}
              <div id="event-3" class="vsel-content vsel-upcoming vsel-future"><h3 class="vsel-meta-title"><a href="/event/c/">C</a></h3>
                <div class="vsel-meta-date vsel-meta-start-date"><span>Start: 20.11.26</span></div>
                <div class="vsel-meta-date vsel-meta-end-date"><span>Ende: 22.11.26</span></div>
                <div class="vsel-meta-time"><span>12:00 bis 18:00 Uhr</span></div>
                <div class="vsel-meta-cats"><span><a href="/event_cat/sonstiges/">Sonstiges</a></span></div></div>
              ${row(4, "d", "So. 15.11.26", "Beginn: 20:00 Uhr", null)}
            </div>
            """.trimIndent()

        val parsed = scrape(html).associateBy { it.title }

        parsed.getValue("A").status shouldBe EventStatus.CANCELLED.name
        parsed.getValue("A").startTime.shouldBeNull()
        parsed.getValue("B").startTime shouldBe LocalTime.of(19, 30)
        parsed.getValue("B").eventType shouldBe EventType.SCREENING.name
        parsed.getValue("C").eventDate shouldBe LocalDate.of(2026, 11, 20)
        parsed.getValue("C").endDate shouldBe LocalDate.of(2026, 11, 22)
        parsed.getValue("C").startTime shouldBe LocalTime.of(12, 0)
        parsed.getValue("C").eventType shouldBe EventType.OTHER.name
        parsed.getValue("D").artists.map { it.name } shouldContainExactly listOf("D")
    }

    @Test
    fun `types a Sonstiges row by its title, and reads the run of a combined date cell (event 17217)`() {
        val html =
            """
            <div id="event-4648" class="vsel-content sonstiges vsel-upcoming vsel-future"><h3 class="vsel-meta-title">
              <a href="https://galilaea-kirche.de/event/ausstellung-aus-erinnerung-waechst-verantwortung/">Ausstellung: Aus Erinnerung wächst Verantwortung</a></h3>
              <div class="vsel-meta-date vsel-meta-combined-date"><span>Sa. 19.12.26</span> - <span>So. 20.12.26</span></div>
              <div class="vsel-meta-time"><span>Öffnungszeiten: Samstag von 17:00 bis 22:00 Uhr &amp; Sonntag von 15:00 bis 18:00 Uhr</span></div>
              <div class="vsel-meta-cats"><span><a href="https://galilaea-kirche.de/event_cat/sonstiges/">Sonstiges</a></span></div></div>
            """.trimIndent()

        val exhibition = scrape(page(html)).single()

        exhibition.eventType shouldBe EventType.EXHIBITION.name
        exhibition.eventDate shouldBe LocalDate.of(2026, 12, 19)
        exhibition.endDate shouldBe LocalDate.of(2026, 12, 20)
        exhibition.startTime shouldBe LocalTime.of(17, 0)
    }

    @Test
    fun `returns nothing for a page without events`() {
        scrape("<html><body><p class=\"vsel-no-events\">Es wurden keine Ereignisse gefunden.</p></body></html>").shouldBeEmpty()
    }

    private fun page(vararg items: String) = "<html><body>${items.joinToString("")}</body></html>"

    private fun item(
        slug: String,
        title: String,
        vararg categories: String
    ): String {
        val cats = categories.joinToString(", ") { """<a href="/event_cat/${it.lowercase()}/">$it</a>""" }
        return """<div id="event-$slug" class="vsel-content vsel-upcoming vsel-future"><h3 class="vsel-meta-title"><a href="/event/$slug/">$title</a></h3>""" +
            """<div class="vsel-meta-date vsel-meta-single-date"><span>Sa. 19.12.26</span></div><div class="vsel-meta-time"><span>15:00 Uhr</span></div>""" +
            """<div class="vsel-meta-cats"><span>$cats</span></div></div>"""
    }

    private fun row(
        id: Int,
        slug: String,
        date: String,
        time: String,
        category: String?
    ): String {
        val cats = category?.let { """<div class="vsel-meta-cats"><span><a href="/event_cat/x/">$it</a></span></div>""" }.orEmpty()
        return """<div id="event-$id" class="vsel-content vsel-upcoming vsel-future">""" +
            """<h3 class="vsel-meta-title"><a href="/event/$slug/">${slug.uppercase()}</a></h3>""" +
            """<div class="vsel-meta-date vsel-meta-single-date"><span>$date</span></div><div class="vsel-meta-time"><span>$time</span></div>$cats</div>"""
    }
}
