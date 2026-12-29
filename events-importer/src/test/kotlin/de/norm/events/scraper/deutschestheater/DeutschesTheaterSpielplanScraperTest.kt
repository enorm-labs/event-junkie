package de.norm.events.scraper.deutschestheater

import de.norm.events.event.EventFeature
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class DeutschesTheaterSpielplanScraperTest {
    private val baseUrl = "https://www.deutschestheater.de/programm/spielplan"
    private val scraper = DeutschesTheaterSpielplanScraper()
    private val events by lazy { scraper.scrape(fixtureDocument("deutschestheater/deutschestheater-spielplan.html", baseUrl), baseUrl) }

    private fun event(id: Int) = events.single { it.sourceId == "deutsches_theater:$id" }

    /** One listing row in the site's markup, for the shapes the saved page does not hold. */
    private fun row(
        title: String = "Ein Stück",
        credits: String = "von A REGIE B",
        stage: String = "DT Bühne",
        time: String = "19:30 Uhr",
        tag: String = "",
        hint: String = "",
        button: String = ""
    ) = scraper
        .scrape(
            Jsoup.parse(
                """
                <ul><li class="singleEntryWrapper singleEntryWrapper--event">
                <h3><a href="/programm/produktionen/ein-stueck">$title</a></h3><p class="description">$credits</p>
                <ul class="list list--tags"><li class="tag">$tag</li></ul>
                <ul><li class="dtb-tooltip-list__item" data-bs-title="$hint"></li></ul>
                <p class="place">$stage</p><p class="date">22.12.2026</p><p class="time">$time</p>
                <a href="/?do=downloadEvent&amp;uid=1" class="downloadEvent button"></a><p class="button button--extrapadding">$button</p>
                </li></ul>
                """.trimIndent(),
                baseUrl
            ),
            baseUrl
        )

    @Test
    fun `parses every performance at the house and none of the school visits`() {
        events shouldHaveSize 128
        events.map { it.sourceId }.distinct() shouldHaveSize events.size
        events.mapNotNull { it.room }.distinct() shouldContainExactlyInAnyOrder listOf("DT Bühne", "Kammer", "Box", "Rangfoyer")
    }

    @Test
    fun `parses a play with its stage, end time and ticket link`() {
        val play = event(3355)

        play.title shouldBe "Spirit And The Dust"
        play.subtitle shouldBe "von Noah Haidle · Regie: Anna Bergmann"
        play.eventType shouldBe EventType.SHOW.name
        play.eventDate shouldBe LocalDate.of(2026, 12, 22)
        play.startTime shouldBe LocalTime.of(19, 30)
        play.endDate shouldBe LocalDate.of(2026, 12, 22)
        play.endTime shouldBe LocalTime.of(21, 40)
        play.room shouldBe "DT Bühne"
        play.sourceUrl shouldBe "https://www.deutschestheater.de/programm/produktionen/spirit-and-the-dust"
        play.ticketUrl shouldBe "https://ticket.deutschestheater.de/eventim.webshop/webticket/shop?event=22175"
        play.soldOut shouldBe false
        play.free shouldBe false
        play.status shouldBe EventStatus.SCHEDULED.name
        play.artists.shouldBeEmpty()
        play.features.shouldBeEmpty()
    }

    @Test
    fun `names the English surtitles in the subtitle`() {
        event(3354).subtitle shouldBe "von Caren Jeß · Regie: Jorinde Dröse · Englische Übertitel"
    }

    @Test
    fun `reads the plain button labels as sold out and free`() {
        events.count { it.soldOut } shouldBe 19
        events.count { it.free } shouldBe 14
        event(3352).let {
            it.soldOut shouldBe true
            it.ticketUrl.shouldBeNull()
        }
        event(3435).let {
            it.free shouldBe true
            it.ticketUrl.shouldBeNull()
        }
    }

    @Test
    fun `bills the act of a labelled concert`() {
        val concert = events.single { it.eventType == EventType.CONCERT.name }

        concert.title shouldBe "Weihnachtskonzert: Nichtseattle"
        concert.artists.map { it.name } shouldContainExactly listOf("Nichtseattle")
    }

    @Test
    fun `types talks and readings, with or without a format tag`() {
        event(3411).eventType shouldBe EventType.READING.name
        event(3455).eventType shouldBe EventType.READING.name
        event(3478).eventType shouldBe EventType.READING.name
        event(3441).eventType shouldBe EventType.READING.name
        event(3475).eventType shouldBe EventType.READING.name
        event(3489).eventType shouldBe EventType.SHOW.name
        // Event 21729: a book presentation, `Es liest Maren Eggert`, under a publisher's tag.
        row(
            title = "Buchpräsentation: Lady First – Autobiografie",
            credits = "von und mit <strong>Christine Lagarde</strong>. Es liest Maren Eggert.",
            tag = "Der große Sachbuchabend von Piper Verlag und Berlin Verlag"
        ).single().eventType shouldBe EventType.READING.name
        events.map { it.eventType }.distinct() shouldContainExactlyInAnyOrder listOf(EventType.SHOW.name, EventType.READING.name, EventType.CONCERT.name)
    }

    @Test
    fun `keeps a premiere that has no start time yet`() {
        val premiere = event(3304)

        premiere.title shouldBe "König Ubu"
        premiere.eventDate shouldBe LocalDate.of(2027, 4, 30)
        premiere.startTime.shouldBeNull()
        premiere.endDate.shouldBeNull()
    }

    @Test
    fun `keeps a performance that names no stage`() {
        event(3490).room.shouldBeNull()
    }

    @Test
    fun `ends a performance past midnight on the next day`() {
        val late = row(time = "20:00 → 00:30 Uhr").single()

        late.endDate shouldBe LocalDate.of(2026, 12, 23)
        late.endTime shouldBe LocalTime.of(0, 30)
    }

    @Test
    fun `drops another house, a tour and a workshop`() {
        row(stage = "Thalia Theater Hamburg").shouldBeEmpty()
        row(title = "Führung durch das Haus").shouldBeEmpty()
        row(title = "Workshop: Stimme").shouldBeEmpty()
        row(title = "Die Verführung").shouldHaveSize(1)
    }

    @Test
    fun `marks a show for primary school children only`() {
        row(hint = "Altersempfehlung: ab Klasse 1").single().features.map { it.feature } shouldContainExactly listOf(EventFeature.FOR_CHILDREN)
        row(hint = "Altersempfehlung: ab Klasse 9").single().features.shouldBeEmpty()
        events.flatMap { it.features }.shouldBeEmpty()
    }

    @Test
    fun `reads a cancelled performance from its tag or its button`() {
        row(tag = "Vorstellung entfällt").single().status shouldBe EventStatus.CANCELLED.name
        row(button = "Abgesagt").single().status shouldBe EventStatus.CANCELLED.name
    }
}
