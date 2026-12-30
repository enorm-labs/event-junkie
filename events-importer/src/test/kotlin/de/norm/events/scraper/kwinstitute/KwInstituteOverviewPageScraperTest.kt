package de.norm.events.scraper.kwinstitute

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class KwInstituteOverviewPageScraperTest {
    private val baseUrl = "https://www.kw-berlin.de/en/events"
    private val events = KwInstituteOverviewPageScraper().scrape(fixtureDocument("kwinstitute/kw-overview.html", baseUrl), baseUrl)

    @Test
    fun `keeps the stage programme and drops the tours, the workshops and the uncategorised opening hours`() {
        events.map { it.title } shouldContainExactly
            listOf("7038634357", "Alina Schmuch – Mouth of the Waterway", "Sickness International", "Lauryn Youden")
    }

    @Test
    fun `reads a concert teaser in full`() {
        val concert = events.first()
        concert.eventType shouldBe EventType.CONCERT.name
        concert.eventDate shouldBe LocalDate.of(2027, 1, 8)
        concert.startTime shouldBe LocalTime.of(20, 0)
        concert.endTime shouldBe LocalTime.of(21, 30)
        concert.endDate shouldBe LocalDate.of(2027, 1, 8)
        concert.subtitle.shouldBeNull()
        concert.sourceUrl shouldBe "https://www.kw-berlin.de/en/events/703863457-concert"
        concert.sourceId shouldBe "kw_institute:703863457-concert"
        concert.imageUrl shouldBe "https://www.kw-berlin.de/images/09.01._Concert_703_Neo_Gibson_Portrait._Photo_Carter_Seddon_2.webp?w=4000"
        concert.artists shouldContainExactly listOf(ScrapedArtist("7038634357", ArtistRole.HEADLINER))
    }

    @Test
    fun `bills the name before the work and the conversation partners as guests`() {
        val launch = events.first { it.title.startsWith("Alina") }
        launch.eventType shouldBe EventType.READING.name
        launch.extraEventTypes shouldBe emptySet()
        launch.subtitle shouldBe "In conversation with Beny Wagner, Britta Peters and Jan Wenzel"
        launch.artists.map { it.name to it.role } shouldContainExactly
            listOf(
                "Alina Schmuch" to ArtistRole.HEADLINER,
                "Beny Wagner" to ArtistRole.GUEST,
                "Britta Peters" to ArtistRole.GUEST,
                "Jan Wenzel" to ArtistRole.GUEST
            )
    }

    @Test
    fun `takes the type from the first category and keeps the others`() {
        val youden = events.first { it.title == "Lauryn Youden" }
        youden.eventType shouldBe EventType.SHOW.name
        youden.extraEventTypes shouldBe setOf(EventType.READING)
        youden.subtitle shouldBe "gravel-soaked ribbon"
        youden.artists.map { it.name } shouldContainExactly listOf("Lauryn Youden")

        val lecture = events.first { it.title == "Sickness International" }
        lecture.eventType shouldBe EventType.READING.name
        lecture.extraEventTypes shouldBe setOf(EventType.SHOW)
    }

    @Test
    fun `bills no act for a talk whose title names no work`() {
        val html =
            """<div class="block--teaser--event"><a href="/en/events/open-talk" class="teaser__inner">
            <div class="teaser__label">Talk</div><div class="teaser__meta">Thu, 14.01.27, 19:00  (en)</div>
            <div class="teaser__title"><div><p>An Evening on Archives</p></div></div></a></div>"""
        val talk = KwInstituteOverviewPageScraper().scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        talk.artists shouldBe emptyList()
        talk.startTime shouldBe LocalTime.of(19, 0)
        talk.endTime.shouldBeNull()
    }

    @Test
    fun `skips a teaser whose date does not parse`() {
        val html =
            """<div class="block--teaser--event"><a href="/en/events/x" class="teaser__inner">
            <div class="teaser__label">Concert</div><div class="teaser__meta">soon</div>
            <div class="teaser__title"><div><p>Someone</p></div></div></a></div>"""
        KwInstituteOverviewPageScraper().scrape(Jsoup.parse(html, baseUrl), baseUrl) shouldHaveSize 0
    }

    @Test
    fun `types the Pogo Bar series as a show`() {
        val html =
            """<div class="block--teaser--event"><a href="/en/events/pogo-bar-x" class="teaser__inner">
            <div class="teaser__label">Pogo Bar</div><div class="teaser__meta">Thu, 21.01.27, 21:00  (en)</div>
            <div class="teaser__title"><div><p>Hassina Taalbi<br>Cosmic Arbeitsamt</p></div></div></a></div>"""
        val event = KwInstituteOverviewPageScraper().scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
        event.eventType shouldBe EventType.SHOW.name
        event.artists.map { it.name } shouldContainExactly listOf("Hassina Taalbi")
    }

    @Test
    fun `counts a teaser with no category or only tours and workshops as a participation format`() {
        isParticipationFormat(emptyList()) shouldBe true
        isParticipationFormat(listOf("Tour", "Workshop")) shouldBe true
        isParticipationFormat(listOf("Tour", "Performance")) shouldBe false
    }
}
