package de.norm.events.scraper.scala

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class ScalaApiScraperTest {
    private val events =
        ScalaApiScraper().scrape(fixtureText("scala/scala-showings-future.json"), fixtureText("scala/scala-contents.json"))

    private fun event(titleStart: String): ScrapedEvent = events.first { it.title.startsWith(titleStart) }

    private fun acts(titleStart: String): List<String> = event(titleStart).artists.map { it.name }

    @Test
    fun `keeps the stage shows and drops the films`() {
        events shouldHaveSize 12
        events.none { it.title == "The Cat in the Hat" || it.title == "Dune: Part Three" } shouldBe true
    }

    @Test
    fun `a show carries its Berlin time, page, ticket link, text and poster`() {
        val show = event("RANZ UND MAY")

        show.title shouldBe "RANZ UND MAY - ICH KÖNNT SCHON WIEDER"
        show.eventDate shouldBe LocalDate.of(2026, 12, 31)
        show.startTime shouldBe LocalTime.of(17, 0)
        show.sourceId shouldBe "scala:45740609"
        show.sourceUrl shouldBe "https://www.scala-werder.de/de/programm/1816032"
        show.ticketUrl shouldBe "https://www.kinoheld.de/kino/werder/scala-kulturpalast-werder?rb=0&mode=widget&showId=3417136377"
        show.imageUrl shouldBe "https://cdn.cineamo.com/content-poster-image/d3827ebd-2e3a-4cb9-9dd4-aaabeff224e7"
        show.description!! shouldStartWith "Ja, was denn?"
        show.status shouldBe EventStatus.SCHEDULED.name
    }

    @Test
    fun `the title's format word types the show`() {
        event("JODY COOPER").eventType shouldBe EventType.CONCERT.name
        event("SCALA BLUES NIGHT: DIETMAR").eventType shouldBe EventType.CONCERT.name
        event("JULIA ALSHEIMER").eventType shouldBe EventType.COMEDY.name
        event("LEIPZIGER PFEFFERMÜHLE").eventType shouldBe EventType.COMEDY.name
        event("WINFRIED GLATZEDER").eventType shouldBe EventType.READING.name
        event("SEBASTIAN KLUSSMANN").eventType shouldBe EventType.READING.name
        event("WERDER POETRY SLAM DER LIEBE").eventType shouldBe EventType.READING.name
        event("RANZ UND MAY").eventType shouldBe EventType.OTHER.name
    }

    @Test
    fun `the act heads the title, de-shouted`() {
        acts("JODY COOPER") shouldContainExactly listOf("Jody Cooper")
        acts("JULIA ALSHEIMER") shouldContainExactly listOf("Julia Alsheimer")
        acts("LEIPZIGER PFEFFERMÜHLE") shouldContainExactly listOf("Leipziger Pfeffermühle")
        acts("WINFRIED GLATZEDER") shouldContainExactly listOf("Winfried Glatzeder")
        acts("RANZ UND MAY") shouldContainExactly listOf("Ranz und May")
        acts("CARMEN-MAJA ANTONI") shouldContainExactly listOf("Carmen-Maja Antoni", "Jürgen R. Naumann")
    }

    @Test
    fun `a blues night bills the bands after its colon`() {
        acts("SCALA BLUES NIGHT: PASSOVER") shouldContainExactly listOf("Passover Blues", "Josa")
        acts("SCALA BLUES NIGHT: DIETMAR") shouldContainExactly listOf("Dietmar&Klaus")
    }

    @Test
    fun `a poetry slam bills no one`() {
        event("WERDER POETRY SLAM - DIE").artists.shouldBeEmpty()
    }

    @Test
    fun `a malformed response is no events`() {
        ScalaApiScraper().scrape("not json", "{}").shouldBeEmpty()
        ScalaApiScraper().scrape("{}", "{}").shouldBeEmpty()
    }
}
