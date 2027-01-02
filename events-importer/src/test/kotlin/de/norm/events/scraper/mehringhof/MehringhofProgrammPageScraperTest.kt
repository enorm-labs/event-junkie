package de.norm.events.scraper.mehringhof

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class MehringhofProgrammPageScraperTest {
    private val scraper = MehringhofProgrammPageScraper()
    private val url = "https://www.mehringhoftheater.de/programm/"

    private fun scrape(name: String) = scraper.scrape(fixtureDocument("mehringhof/$name", url), url)

    @Test
    fun `reads the performances and skips the dark days`() {
        val events = scrape("mehringhof-programm.html")

        events.size shouldBe 22
        events.map { it.eventDate.dayOfMonth } shouldContainExactly events.map { it.eventDate.dayOfMonth }.sorted()
    }

    @Test
    fun `reads a row with the year from its ticket link`() {
        val show = scrape("mehringhof-programm.html").first { it.eventDate == LocalDate.of(2026, 10, 2) }

        show.title shouldBe "Hinnerk Köhn mit NOIR (Berlin Premiere)"
        show.eventType shouldBe "COMEDY"
        show.startTime shouldBe LocalTime.of(20, 0)
        show.sourceId shouldBe "mehringhof:94723"
        show.ticketUrl shouldBe show.sourceUrl
        show.soldOut shouldBe true
        show.artists.map { it.name } shouldContainExactly listOf("Hinnerk Köhn")
    }

    @Test
    fun `reads plenty of tickets as not sold out and bills a series' guest, not the series`() {
        val flash = scrape("mehringhof-programm.html").first { it.eventDate == LocalDate.of(2026, 10, 3) }
        val funFacts = scrape("mehringhof-programm-dezember.html").first { it.title.startsWith("FUN FACTS") }

        flash.soldOut shouldBe false
        funFacts.title shouldBe "FUN FACTS mit Bahar Kizil & Live Show"
        funFacts.artists.map { it.name } shouldContainExactly listOf("Bahar Kizil")
    }

    @Test
    fun `keys a show row without a shop link by its date and clock`() {
        val show = scrape("mehringhof-programm.html").first { it.eventDate == LocalDate.of(2026, 10, 11) }

        show.title shouldBe "Dota Kehr & Regis Damasceno - Liederabend"
        show.sourceId shouldBe "mehringhof:2026-10-11-18"
        show.ticketUrl shouldBe null
        show.sourceUrl shouldBe url
    }

    private fun row(
        clock: String,
        title: String
    ) = scraper.scrape(
        Jsoup.parse(
            "<table><tr><td>$clock</td><td><a href=\"/produkte/104730-tickets-am-10-02-2027\">$title</a></td><td></td></tr></table>",
            url
        ),
        url
    )

    @Test
    fun `reads a start at half past, whose row was dropped as hour 30`() {
        val show = row("10.02. 19.30 Uhr", "FUN FACTS mit Anne Brorhilker").single()

        show.eventDate shouldBe LocalDate.of(2027, 2, 10)
        show.startTime shouldBe LocalTime.of(19, 30)
        show.artists.map { it.name } shouldContainExactly listOf("Anne Brorhilker")
    }

    @Test
    fun `skips a dark day that carries a clock (event 22818)`() {
        row("28.02. 20 Uhr", "keine Vorstellung").shouldBeEmpty()
    }

    @Test
    fun `types a row as a concert only where its title says so`() {
        row("01.02. 20 Uhr", "Max Prosa mit Wildwuchs (Konzert)").single().eventType shouldBe "CONCERT"
        scrape("mehringhof-programm.html").single { it.title.endsWith("Liederabend") }.let { evening ->
            evening.eventType shouldBe "CONCERT"
            evening.artists.map { it.name } shouldContainExactly listOf("Dota Kehr", "Regis Damasceno")
        }
    }

    private fun acts(
        title: String,
        description: String? = null
    ) = mehringhofActs(title, description).map { it.name }

    @Test
    fun `bills the act before mit and not its programme`() {
        acts("Eva Karl Faltermeier mit Ding Dong") shouldContainExactly listOf("Eva Karl Faltermeier")
        acts("Kawus Kalantar & Ivan Thieme mit Eine Frage noch") shouldContainExactly listOf("Kawus Kalantar", "Ivan Thieme")
        acts("Fil mit Lieder of the World") shouldContainExactly listOf("Fil")
    }

    @Test
    fun `bills the guests of a series, without their other name`() {
        acts("FUN FACTS mit Victoria Reichelt & Maik Martschinkowsky") shouldContainExactly listOf("Victoria Reichelt", "Maik Martschinkowsky")
        acts("FUN FACTS mit Tüllin Sezgin aka Conny from the Block") shouldContainExactly listOf("Tüllin Sezgin")
        acts("FUN FACTS mit Oliver Kalkofe und Comic Lesung von Hauck & Bauer", "Fun Facts ist ein neues Nachrichtenformat.").shouldBeEmpty()
    }

    @Test
    fun `bills a stage name or a duo that the ticket page confirms`() {
        acts("AHNE mit Bananen sind aus").shouldBeEmpty()
        acts("AHNE mit Bananen sind aus", "Das neue Programm von Ahne ist sehr gut.") shouldContainExactly listOf("Ahne")
        acts("Plewka & Schmedtje mit Between the Lights", "So verzauberten Plewka und Schmedtje ihr Publikum.") shouldContainExactly
            listOf("Plewka & Schmedtje")
        acts("Verprügelt mit Drachen - Podcast Aufzeichnung", "Verprügelt mit Drachen goes live!").shouldBeEmpty()
    }
}
