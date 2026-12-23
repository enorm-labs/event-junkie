package de.norm.events.scraper.arcanoa

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * Parses the real `veranst.htm` snapshot (July–September) plus synthetic fragments for the
 * edge cases the live page does not currently show. The clock is pinned to 2026-07-20 —
 * before the fixture's earliest date (22.07.) — so weekday-based year inference is
 * deterministic. The scraper returns every dated entry as-is; dropping past-dated events is
 * the persistence layer's concern (`EventUpsertService`).
 */
class ArcanoaOverviewPageScraperTest {
    private val baseUrl = "https://www.ssi-media.com/arcanoa/veranst.htm"

    // 22 July 2026 is a Wednesday, matching the fixture's "Mi 22.07." line.
    private val clock: Clock = Clock.fixed(Instant.parse("2026-07-20T10:00:00Z"), ZoneOffset.UTC)
    private val scraper = ArcanoaOverviewPageScraper(clock)

    /**
     * Parses the snapshot from its bytes with no charset override, exactly as `HtmlFetcher`
     * does — the page declares `iso-8859-1` in a meta tag only, so Jsoup has to detect it.
     */
    private fun programme(): Document = fixtureDocument("arcanoa/arcanoa-overview.html", baseUrl, charset = null)

    @Nested
    inner class RealSnapshot {
        @Test
        fun `parses every dated entry from the three month blocks`() {
            val events = scraper.scrape(programme(), baseUrl)

            // 8 (July, from the 22nd) + 24 (August) + 23 (September), less the one private function.
            events shouldHaveSize 54
            events.map { it.eventDate }.distinct() shouldHaveSize 54
        }

        @Test
        fun `maps a plain concert line onto title, subtitle and headliner`() {
            val event = scraper.scrape(programme(), baseUrl).single { it.eventDate == LocalDate.of(2026, 8, 15) }

            event.title shouldBe "Jesse Cotton Stone"
            // The style tail stays the subtitle; only the genre words it runs together become the genre (#2397).
            event.subtitle shouldBe "HellCountryBlues"
            event.genre shouldBe "Country, Blues"
            event.eventType shouldBe EventType.CONCERT.name
            // The page publishes one time for the whole month block ("Veranstaltungsbeginn: 20 Uhr").
            event.startTime shouldBe LocalTime.of(20, 0)
            event.doorsTime.shouldBeNull()
            // No per-event pages, images, tickets or prices exist on this site.
            event.sourceUrl shouldBe baseUrl
            event.imageUrl.shouldBeNull()
            event.ticketUrl.shouldBeNull()
            event.sourceId shouldBe "arcanoa:2026-08-15-jesse-cotton-stone"
            event.artists.map { it.name } shouldContainExactly listOf("Jesse Cotton Stone")
        }

        @Test
        fun `keeps a hyphenated name whole and splits only at the spaced dash`() {
            val event = scraper.scrape(programme(), baseUrl).single { it.eventDate == LocalDate.of(2026, 8, 5) }

            event.title shouldBe "Mittelalter-Irish Folk"
            event.subtitle shouldBe "freie Bühne - SpielleuteSession"
        }

        @Test
        fun `splits a co-billed line into one artist per act`() {
            val event = scraper.scrape(programme(), baseUrl).single { it.eventDate == LocalDate.of(2026, 8, 29) }

            event.title shouldBe "Grizzly & the Duck of Death + Fred Barolo"
            event.subtitle.shouldBeNull()
            // The "& the …" backing-band tail stays attached; only the "+" co-bill splits.
            event.artists.map { it.name } shouldContainExactly listOf("Grizzly & the Duck of Death", "Fred Barolo")
        }

        @Test
        fun `mints no artist for the venue's recurring formats`() {
            val events = scraper.scrape(programme(), baseUrl)

            // Monday open stage, Wednesday medieval session, Tuesday jam — programmes, not performers.
            events.single { it.eventDate == LocalDate.of(2026, 8, 3) }.artists.shouldHaveSize(0)
            events.single { it.eventDate == LocalDate.of(2026, 9, 16) }.artists.shouldHaveSize(0)
            events.single { it.eventDate == LocalDate.of(2026, 9, 8) }.artists.shouldHaveSize(0)
        }

        @Test
        fun `types the venue's format nights as concerts with no act`() {
            val events = scraper.scrape(programme(), baseUrl)

            // Monday open stage, Tuesday jam, Wednesday freie Bühne session.
            listOf(LocalDate.of(2026, 8, 3), LocalDate.of(2026, 8, 4), LocalDate.of(2026, 8, 5)).forEach { date ->
                events.single { it.eventDate == date }.eventType shouldBe EventType.CONCERT.name
            }
        }

        @Test
        fun `titles a labelled programme line by its label, not the whole blurb`() {
            val event = scraper.scrape(programme(), baseUrl).single { it.eventDate == LocalDate.of(2026, 8, 4) }

            event.title shouldBe "JAM für Alle"
            event.subtitle shouldBe
                "19-21 Uhr: Songwriting workshop mit Dave Benjoya anschließend Karaoke - open stage"
        }

        @Test
        fun `decodes the Latin-1 page's umlauts`() {
            val event = scraper.scrape(programme(), baseUrl).single { it.eventDate == LocalDate.of(2026, 9, 18) }

            event.title shouldBe "Eddie & die Bäänd"
            event.artists.map { it.name } shouldContainExactly listOf("Eddie & die Bäänd")
        }

        @Test
        fun `skips the night booked as a private function`() {
            val events = scraper.scrape(programme(), baseUrl)

            // "Fr 25.09.Live: geschlossene Gesellschaft" — the venue is taken, but nothing is public.
            events.none { it.eventDate == LocalDate.of(2026, 9, 25) } shouldBe true
        }

        @Test
        fun `ignores the Mittelaltertreffen recap that repeats Wednesdays already listed`() {
            val events = scraper.scrape(programme(), baseUrl)

            // The recap lists 05/12/19/26 August a second time; each must appear exactly once.
            events.filter { it.eventDate.monthValue == 8 && it.eventDate.dayOfWeek.value == 3 } shouldHaveSize 4
        }
    }

    /** The page as saved on 2026-12-16, December to March, read with the clock on that day (#6677). */
    @Nested
    inner class WinterSnapshot {
        private val winterClock: Clock = Clock.fixed(Instant.parse("2026-12-16T10:00:00Z"), ZoneOffset.UTC)

        private fun events() =
            ArcanoaOverviewPageScraper(winterClock).scrape(
                fixtureDocument("arcanoa/arcanoa-overview-2027.html", baseUrl, charset = null),
                baseUrl
            )

        @Test
        fun `skips the closed day`() {
            // "Fr 01.01.Live: geschlossener Ruhetag" (event 18646).
            events().none { it.eventDate == LocalDate.of(2027, 1, 1) } shouldBe true
        }

        @Test
        fun `reads the workshop's hours written with h, with and without a space`() {
            // "19-21h:Songwriting workshop" (event 18649) and "19-21 h: Songwriting workshop" (event 18671).
            listOf(LocalDate.of(2027, 1, 5), LocalDate.of(2027, 2, 2)).forEach { date ->
                val event = events().single { it.eventDate == date }

                event.title shouldBe "Songwriting workshop mit Dave"
                event.startTime shouldBe LocalTime.of(19, 0)
                event.endDate shouldBe date
                event.endTime shouldBe LocalTime.of(21, 0)
                event.artists.shouldBeEmpty()
            }
        }

        @Test
        fun `keeps the songwriting workshop that karaoke follows`() {
            // EVENT_SCOPE.md §3.2: a workshop is out, karaoke is in, so the night that pairs them stays.
            events()
                .filter { it.title == "Songwriting workshop mit Dave" }
                .map { it.eventDate } shouldContainExactly
                listOf(LocalDate.of(2027, 1, 5), LocalDate.of(2027, 2, 2), LocalDate.of(2027, 3, 2))
        }

        @Test
        fun `reads the market's hours with no colon after them`() {
            // "So 10.01. 15-20 Uhr Handwerker-Mittelalter-Markt" (event 18654).
            val event = events().single { it.eventDate == LocalDate.of(2027, 1, 10) }

            event.title shouldBe "Handwerker-Mittelalter-Markt"
            event.startTime shouldBe LocalTime.of(15, 0)
            event.endTime shouldBe LocalTime.of(20, 0)
            event.artists.shouldBeEmpty()
        }

        @Test
        fun `titles no night by its hours or by the closed day`() {
            events().filter { it.title.first().isDigit() || it.title.contains("geschlossen", ignoreCase = true) }.shouldBeEmpty()
        }
    }

    @Nested
    inner class EdgeCases {
        private fun fragment(programmeLines: String) =
            Jsoup.parse(
                """
                <table><tr><td>
                  <p><font class="gesperrt"><b>Oktober</b></font></p>
                  <p><font><b>Live Musik:</b><br>$programmeLines</font></p>
                  <p>Veranstaltungsbeginn: 20 Uhr</p>
                </td></tr></table>
                """.trimIndent(),
                baseUrl
            )

        @Test
        fun `returns nothing for a page with no month blocks`() {
            scraper
                .scrape(Jsoup.parse("<html><body><p>Keine Termine</p></body></html>", baseUrl), baseUrl)
                .shouldHaveSize(0)
        }

        @Test
        fun `returns nothing for a month block whose programme paragraph is missing`() {
            val document =
                Jsoup.parse(
                    """<table><tr><td><p><font class="gesperrt"><b>Oktober</b></font></p></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).shouldHaveSize(0)
        }

        @Test
        fun `bills no act for a night named as a format`() {
            val event = scraper.scrape(fragment("Fr 02.10.Live: Arcana A Night Of Flow<br>Sa 03.10.Live: Patch of Green"), baseUrl)

            event.map { it.title to it.artists.map { a -> a.name } } shouldBe
                listOf("Arcana A Night Of Flow" to emptyList(), "Patch of Green" to listOf("Patch of Green"))
        }

        @Test
        fun `bills no act for the Wednesday session billed as Irish Folk (events 18706, 18711, 18716)`() {
            val event = scraper.scrape(fragment("Mi 03.03.Live: Irish Folk -<br>SpielleuteSession -Mittelaltermusik"), baseUrl).single()

            event.title shouldBe "Irish Folk"
            event.artists.shouldBeEmpty()
        }

        @Test
        fun `skips an entry whose date does not exist`() {
            val events = scraper.scrape(fragment("Do 31.10.Live: Real Band<br>Fr 32.10.Live: Impossible Band"), baseUrl)

            events shouldHaveSize 1
            events.single().title shouldBe "Real Band"
        }

        @Test
        fun `handles an entry with no style tail and no Live label`() {
            val events = scraper.scrape(fragment("Sa 03.10. Solo Act"), baseUrl)

            val event = events.single()
            event.title shouldBe "Solo Act"
            event.subtitle.shouldBeNull()
            event.eventDate shouldBe LocalDate.of(2026, 10, 3)
        }

        @Test
        fun `skips a private function wherever the marker sits in the line`() {
            val page =
                fragment(
                    "Fr 16.10. Larp Taverne zur schwarzen Tatze - geschlossene Gesellschaft<br>" +
                        "Sa 17.10.Live: Real Band<br>" +
                        "Sa 19.12.Live: -- geschlossene Gesellschaft --"
                )

            scraper.scrape(page, baseUrl).map { it.title } shouldContainExactly listOf("Real Band")
        }

        @Test
        fun `skips the bar open with a cocktail offer and no act (events 7723, 20795, 20796)`() {
            val page =
                fragment(
                    "Do 24.12.Live: wie immer Weihnachten: Kommt gerne vorbei! " +
                        "Cocktail Weltfrieden: speziell kreative Überraschungscocktails - werdet selbst kreativ<br>" +
                        "Fr 25.12.Live: Cocktail Weltfrieden: speziell kreative Überraschungscocktails - werdet selbst kreativ<br>" +
                        "Sa 26.12.Live: Lobitos live - Latin & Cocktails<br>" +
                        "So 27.12.Live: Open Stage - Cocktails für alle"
                )

            scraper.scrape(page, baseUrl).map { it.title } shouldContainExactly listOf("Lobitos live", "Open Stage")
        }

        @Test
        fun `strips a leading plus from the style tail`() {
            val events = scraper.scrape(fragment("Sa 03.10.Live: Some Band - + open stage"), baseUrl)

            events.single().subtitle shouldBe "open stage"
        }

        @Test
        fun `reads a leading time range as the night's hours, not its title`() {
            val events =
                scraper.scrape(
                    fragment(
                        "Di 06.10.Live: 19-21Uhr: Songwriting workshop mit Dave Benjoya - anschließend Karaoke open stage<br>" +
                            "Di 03.11.Live: 19-21Uhr : Songwriting workshop mit Dave Benjoya - anschließend Karaoke open stage"
                    ),
                    baseUrl
                )

            events shouldHaveSize 2
            events.forEach { event ->
                event.title shouldBe "Songwriting workshop mit Dave Benjoya"
                event.subtitle shouldBe "anschließend Karaoke open stage"
                event.startTime shouldBe LocalTime.of(19, 0)
                event.endDate shouldBe event.eventDate
                event.endTime shouldBe LocalTime.of(21, 0)
                event.eventType shouldBe EventType.CONCERT.name
                event.artists.shouldHaveSize(0)
            }
            events.first().sourceId shouldBe "arcanoa:2026-10-06-songwriting-workshop-mit-dave-benjoya"
        }

        @Test
        fun `reads leading hours followed by a dash`() {
            val event = scraper.scrape(fragment("Di 06.10.Live: 19-21h - Songwriting workshop - Karaoke"), baseUrl).single()

            event.title shouldBe "Songwriting workshop"
            event.startTime shouldBe LocalTime.of(19, 0)
            event.endTime shouldBe LocalTime.of(21, 0)
        }

        @Test
        fun `skips a night that is only a workshop, and keeps one a performance follows`() {
            val page =
                fragment(
                    "Di 06.10.Live: 19-21h: Songwriting workshop mit Dave<br>" +
                        "Mi 07.10.Live: Liederwerkstatt - Lieder schreiben für Anfänger<br>" +
                        "Di 13.10.Live: 19-21h: Songwriting workshop mit Dave - danach Karaoke<br>" +
                        "Di 20.10.Live: Gitarren-Workshop - anschließend open stage<br>" +
                        "Di 27.10.Live: Trommel-Workshop - danach Jam"
                )

            scraper.scrape(page, baseUrl).map { it.eventDate.dayOfMonth } shouldContainExactly listOf(13, 20, 27)
        }

        @Test
        fun `keeps a title that only starts with a number`() {
            val event = scraper.scrape(fragment("Sa 03.10.Live: 4 Hands Band - Rock"), baseUrl).single()

            event.title shouldBe "4 Hands Band"
            event.startTime shouldBe LocalTime.of(20, 0)
        }

        @Test
        fun `skips a closed day but keeps a night that only mentions closing`() {
            val page =
                fragment(
                    "Fr 01.01.Live: geschlossener Ruhetag<br>" +
                        "Sa 02.01.Live: -- geschlossen --<br>" +
                        "Mo 04.01.Live: Real Band - ab Mitternacht geschlossen"
                )

            scraper.scrape(page, baseUrl).map { it.title } shouldContainExactly listOf("Real Band")
        }

        @Test
        fun `reads a leading single hour as the start and sets no end`() {
            val event = scraper.scrape(fragment("Sa 03.10.Live: 21.30 Uhr: Some Band - Rock"), baseUrl).single()

            event.title shouldBe "Some Band"
            event.startTime shouldBe LocalTime.of(21, 30)
            event.endDate.shouldBeNull()
            event.endTime.shouldBeNull()
        }

        @Test
        fun `leaves startTime null when the month block publishes none`() {
            val document =
                Jsoup.parse(
                    """
                    <table><tr><td>
                      <p><font class="gesperrt"><b>Oktober</b></font></p>
                      <p><font><b>Live Musik:</b><br>Sa 03.10.Live: Some Band</font></p>
                    </td></tr></table>
                    """.trimIndent(),
                    baseUrl
                )

            scraper
                .scrape(document, baseUrl)
                .single()
                .startTime
                .shouldBeNull()
        }

        @Test
        fun `reads a start time given with minutes`() {
            val document =
                Jsoup.parse(
                    """
                    <table><tr><td>
                      <p><font class="gesperrt"><b>Oktober</b></font></p>
                      <p><font><b>Live Musik:</b><br>Sa 03.10.Live: Some Band</font></p>
                      <p>Veranstaltungsbeginn: 20.30 Uhr</p>
                    </td></tr></table>
                    """.trimIndent(),
                    baseUrl
                )

            scraper.scrape(document, baseUrl).single().startTime shouldBe LocalTime.of(20, 30)
        }

        @Test
        fun `types a party night from its title instead of defaulting to concert`() {
            val events = scraper.scrape(fragment("Sa 03.10.Live: Halloween Party - Disco"), baseUrl)

            val event = events.single()
            event.eventType shouldBe EventType.PARTY.name
            // A party's title names the night, not a performer.
            event.artists.shouldHaveSize(0)
        }

        @Test
        fun `types the Monday open stage as a concert and mints no artist`() {
            val events =
                scraper.scrape(fragment("Mo 05.10.Live: ARCANOA- Open Stage - SingerSongwriter/Poets mit Moderation"), baseUrl)

            val event = events.single()
            event.title shouldBe "ARCANOA - Open Stage"
            event.eventType shouldBe EventType.CONCERT.name
            event.artists.shouldHaveSize(0)
        }

        @Test
        fun `types a jam session as a concert with no act`() {
            val events = scraper.scrape(fragment("Di 06.10.Live: JamSession - offen für alle"), baseUrl)

            val event = events.single()
            event.eventType shouldBe EventType.CONCERT.name
            event.artists.shouldHaveSize(0)
        }

        @Test
        fun `keeps a billed act a concert beside an open stage`() {
            val events = scraper.scrape(fragment("Sa 03.10.Live: Some Band + open stage - IndieRock"), baseUrl)

            val event = events.single()
            event.eventType shouldBe EventType.CONCERT.name
            event.artists.map { it.name } shouldContainExactly listOf("Some Band")
        }

        @Test
        fun `splits a night whose weekday carries a dot, and reads its start and its reading (event 15277)`() {
            val events =
                scraper.scrape(
                    fragment("Sa 05.12.Live: Captain Zorx Stimmungskanone<br>So. 06.12. Live: ab 18 Uhr Zarras - Lesung \"Mieser Strudel ohne Sahne\""),
                    baseUrl
                )

            events.map { it.title } shouldContainExactly listOf("Captain Zorx Stimmungskanone", "Zarras")
            events.map { it.eventDate } shouldContainExactly listOf(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 6))
            events.map { it.eventType } shouldContainExactly listOf(EventType.CONCERT.name, EventType.READING.name)
            events.last().startTime shouldBe LocalTime.of(18, 0)
            events.last().endTime.shouldBeNull()
            events.last().subtitle shouldBe "Lesung \"Mieser Strudel ohne Sahne\""
            events.last().artists.map { it.name } shouldContainExactly listOf("Zarras")
        }

        @Test
        fun `ignores a gesperrt heading that is not a month name`() {
            val document =
                Jsoup.parse(
                    """<table><tr><td><p><font class="gesperrt"><b>LINKS</b></font></p>
                       <p><font>Live Musik:<br>Sa 03.10.Live: Some Band</font></p></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).shouldHaveSize(0)
        }
    }
}
