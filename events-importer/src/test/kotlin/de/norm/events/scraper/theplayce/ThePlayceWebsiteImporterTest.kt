package de.norm.events.scraper.theplayce

import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The clock is pinned to Monday 2026-12-21, so the next two game nights fall on Christmas Eve and New Year's Eve. */
class ThePlayceWebsiteImporterTest {
    private val url = "https://www.potsdamerplatz.de/de/events/"
    private val clock = Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneId.of("Europe/Berlin"))

    @Test
    fun `keeps the events at The Playce and leaves out the market, the classes and the shows elsewhere`() =
        runTest {
            events().map { it.title }.distinct() shouldContainExactly listOf("Kids Noon Year's Party", "Kneipenabend in der SOOT Bar", "SOOT Game Night")
        }

    @Test
    fun `the children's party is one dated event in Berlin time`() =
        runTest {
            val party = events().single { it.sourceId == "the_playce:kids-noon-years-party-2026" }
            party.eventType shouldBe EventType.PARTY.name
            party.eventDate shouldBe LocalDate.of(2026, 12, 31)
            party.startTime shouldBe LocalTime.of(10, 0)
            party.endTime shouldBe LocalTime.of(14, 0)
            party.features.map { it.feature } shouldContainExactly listOf(EventFeature.FOR_CHILDREN)
            party.free shouldBe true
            party.sourceUrl shouldBe "https://www.potsdamerplatz.de/de/events/kids-noon-years-party-2026"
            party.description!! shouldContain "Radio Teddy sorgen"
            party.description shouldNotContain "**"
            party.description shouldNotContain "Foto Credits"
        }

    @Test
    fun `the game night runs every Thursday but not on Christmas Eve or New Year's Eve`() =
        runTest {
            val nights = events().filter { it.title == "SOOT Game Night" }
            nights.map { it.eventDate } shouldContainExactly (0L..5L).map { LocalDate.of(2027, 1, 7).plusWeeks(it) }
            val first = nights.first()
            first.sourceId shouldBe "the_playce:soot-game-night-2027-01-07"
            first.eventType shouldBe EventType.QUIZ.name
            // The series began in summer time, and its hour does not move with the clocks.
            first.startTime shouldBe LocalTime.of(17, 0)
            first.endTime shouldBe LocalTime.of(20, 0)
            first.endDate shouldBe first.eventDate
        }

    @Test
    fun `the pub night runs every Wednesday with an open end`() =
        runTest {
            val nights = events().filter { it.title == "Kneipenabend in der SOOT Bar" }
            nights.map { it.eventDate } shouldContainExactly (0L..7L).map { LocalDate.of(2026, 12, 23).plusWeeks(it) }
            nights.first().eventType shouldBe EventType.OTHER.name
            nights.first().startTime shouldBe LocalTime.of(17, 0)
            nights.first().endTime.shouldBeNull()
            nights.first().endDate.shouldBeNull()
        }

    @Test
    fun `the place line decides over a building named in the prose`() =
        runTest {
            events(entry("text" to "Nach The Playce geht es weiter.\\n📍 Marlene-Dietrich-Platz")).shouldBeEmpty()
            events(entry("text" to "Konzert in The Playce")).single().title shouldBe "Late Night"
        }

    @Test
    fun `a free tag makes the event free, and a weekly night stops with its series`() =
        runTest {
            val freeTag = """"tag":[1,[[0,{"name":[0,"Kostenlos"]}]]]"""
            val weekly = """"recurring":[0,true],"recurringText":[0,"Jeden Montag"],"end":[0,"2027-01-05T19:00:00.000Z"],$freeTag"""
            val nights = events(entry("text" to "The Playce", extra = weekly))
            nights.map { it.eventDate } shouldContainExactly listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 28), LocalDate.of(2027, 1, 4))
            nights.all { it.free } shouldBe true
        }

    @Test
    fun `an entry with another rhythm is skipped and the rest is kept`() =
        runTest {
            val monthly = """"recurring":[0,true],"recurringText":[0,"Jeden ersten Montag"]"""
            events(entry("text" to "The Playce", extra = monthly), entry("text" to "The Playce")).size shouldBe 1
        }

    private suspend fun events(): List<ScrapedEvent> = import(stubFetcher(url to "theplayce/theplayce-events.html"))

    private suspend fun events(vararg entries: String): List<ScrapedEvent> {
        val island = Element("astro-island").attr("props", """{"entries":[1,[${entries.joinToString(",")}]]}""")
        val fetcher: HtmlFetcher = mockk()
        coEvery { fetcher.fetchDocument(url) } returns Jsoup.parse(island.outerHtml(), url)
        return import(fetcher)
    }

    private suspend fun import(fetcher: HtmlFetcher): List<ScrapedEvent> =
        (ThePlayceWebsiteImporter(fetcher, clock).importEvents(url) as ImportResult.Success).events

    private fun entry(
        text: Pair<String, String>,
        extra: String = """"end":[0,null]"""
    ): String = """[0,{"name":[0,"Late Night"],"slug":[0,"late-night"],"start":[0,"2026-12-21T19:00:00.000Z"],"${text.first}":[0,"${text.second}"],$extra}]"""
}
