package de.norm.events.scraper.bluemaxtheater

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class BlueMaxTheaterOverviewPageScraperTest {
    private val url = "https://showslot.com/de/staedte/berlin/bluemax-theater/"
    private val scraper = BlueMaxTheaterOverviewPageScraper()
    private val runs = scraper.scrape(fixtureDocument("bluemaxtheater/bluemaxtheater-overview.html", url), url)

    @Test
    fun `reads every run with its first and last day`() {
        runs.map { Triple(it.title, it.eventDate, it.endDate) } shouldContainExactly
            listOf(
                Triple("Der kleine Lord", LocalDate.of(2026, 11, 13), LocalDate.of(2026, 12, 30)),
                Triple("Die Schöne und das Biest", LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 23)),
                Triple("Drei Haselnüsse für Aschenbrödel", LocalDate.of(2027, 2, 28), LocalDate.of(2027, 4, 4)),
                Triple("Sebastian Fitzeks Die Einladung", LocalDate.of(2027, 4, 8), LocalDate.of(2027, 5, 8)),
                Triple("Rapunzel", LocalDate.of(2027, 5, 14), LocalDate.of(2027, 6, 6)),
                Triple("Dracula", LocalDate.of(2027, 9, 10), LocalDate.of(2027, 10, 3)),
                Triple("TITANIC - Die letzte Nacht", LocalDate.of(2028, 1, 14), LocalDate.of(2028, 2, 6)),
                Triple("Agatha Christies MORD IM ORIENTEXPRESS", LocalDate.of(2028, 5, 19), LocalDate.of(2028, 6, 11))
            )
    }

    @Test
    fun `a run is a show with its page, teaser and picture, and no invented time`() {
        val lord = runs.first()
        lord.eventType shouldBe EventType.SHOW.name
        lord.sourceId shouldBe "bluemax_theater:der-kleine-lord-2026"
        lord.sourceUrl shouldBe "https://showslot.com/de/musicals-shows/der-kleine-lord/"
        lord.description!! shouldStartWith "Die Weltpremiere im BlueMax Theater Berlin"
        lord.imageUrl!! shouldStartWith "https://img.showslot.com/"
        lord.startTime.shouldBeNull()
    }

    @Test
    fun `a run over New Year starts in the year before`() {
        val run = scraper.scrape(card("20.12. - 10.01.2028, BlueMax Theater Berlin"), url).single()
        run.eventDate shouldBe LocalDate.of(2027, 12, 20)
        run.endDate shouldBe LocalDate.of(2028, 1, 10)
        run.sourceId shouldBe "bluemax_theater:dracula-2027"
    }

    @Test
    fun `leaves out a show in another city and a card without days`() {
        scraper.scrape(card("01.03. - 10.03.2027, Capitol Theater Düsseldorf"), url).shouldBeEmpty()
        scraper.scrape(card("bald, BlueMax Theater Berlin"), url).shouldBeEmpty()
    }

    private fun card(line: String) =
        Jsoup.parse(
            """<ul><li data-item="item-grid-media-text"><h3>Dracula</h3><p><span class="lead">$line</span></p>
            <a href="/de/musicals-shows/dracula/">Infos</a></li></ul>""",
            url
        )
}
