package de.norm.events.scraper.gedaechtniskirche

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class GedaechtniskircheEventPageScraperTest {
    private val scraper = GedaechtniskircheEventPageScraper()
    private val base = "https://www.gedaechtniskirche-berlin.de/programm/veranstaltungsueberblick/veranstaltung"
    private val event =
        ScrapedEvent(
            title = "listing",
            eventDate = LocalDate.of(2027, 1, 25),
            startTime = LocalTime.of(20, 0),
            sourceUrl = "$base/53261705",
            sourceId = "gedaechtniskirche:53261705"
        )

    @Test
    fun `reads the doors, the length, the price, the shop and the image, and leaves them out of the text`() {
        val page = fixtureDocument("gedaechtniskirche/gedaechtniskirche-kali-malone.html", "$base/53261705")

        val malone = scraper.scrape(event, page)!!

        malone.doorsTime shouldBe LocalTime.of(19, 0)
        malone.endDate shouldBe LocalDate.of(2027, 1, 25)
        malone.endTime shouldBe LocalTime.of(21, 30)
        malone.pricePresale shouldBe BigDecimal("35")
        malone.priceNote shouldBe "Tickets: 35€/29€ erm."
        malone.free shouldBe false
        malone.imageUrl!! shouldStartWith "https://edge.churchdesk.com/event-53261705/"
        malone.ticketUrl!! shouldStartWith "https://ctm.stager.co/shop/tickets/events/111699262"
        malone.description!! shouldStartWith "CTM Festival 2027 | Kali Malone presents"
        malone.description.contains("Einlass") shouldBe false
    }

    @Test
    fun `a page with a blank image and a shop link`() {
        val page = fixtureDocument("gedaechtniskirche/gedaechtniskirche-felix-raeuber.html", "$base/43114116")

        val felix = scraper.scrape(event.copy(startTime = LocalTime.of(20, 0)), page)!!

        felix.imageUrl.shouldBeNull()
        felix.ticketUrl shouldBe "https://felixraeuber.com/events/"
        felix.doorsTime shouldBe LocalTime.of(19, 0)
        felix.description!! shouldStartWith "Die festliche Jahreszeit kehrt ein"
    }

    @Test
    fun `a page without the article yields nothing`() {
        scraper.scrape(event, Jsoup.parse("<main></main>", base)).shouldBeNull()
    }
}
