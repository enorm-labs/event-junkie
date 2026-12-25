package de.norm.events.scraper.supamolly

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Uses saved snapshots of the real Supamolly programme page as regression fixtures: September
 * 2026 bills the café social with its time in the name, October 2026 without, and November 2026
 * bills party names, a `Lieve:` label and a DJ list, and December 2026 a poster row stamped 23:30. Every row id
 * carries a full `YYYYMMDDHHMM` stamp, so no clock injection is needed for date inference.
 */
class SupamollyOverviewPageScraperTest {
    private val baseUrl = "https://www.supamolly.de/?p=programm"
    private val scraper = SupamollyOverviewPageScraper()

    private fun scrape(fixture: String = SEPTEMBER): List<ScrapedEvent> = scraper.scrape(fixtureDocument("supamolly/$fixture", baseUrl), baseUrl)

    private fun eventWithStamp(
        stamp: String,
        fixture: String = SEPTEMBER
    ) = scrape(fixture).first { it.sourceId == "supamolly:$stamp" }

    @Test
    fun `scrape extracts every event row except the monthly programme posters`() {
        // 10 rows carry an event id; two of them announce the month's printed programme.
        scrape() shouldHaveSize 8
    }

    @Test
    fun `scrape extracts every row of the current page except its programme poster`() {
        // 11 rows carry an event id; one announces the month's printed programme.
        scrape(OCTOBER) shouldHaveSize 10
    }

    @Test
    fun `scrape extracts every row of the December page except the January poster`() {
        // 13 rows carry an event id; the January poster is stamped 23:30.
        scrape(DECEMBER) shouldHaveSize 12
    }

    @Nested
    inner class ConcertParsing {
        @Test
        fun `parses a fully populated concert`() {
            val event = eventWithStamp("202609112130")

            event.title shouldBe "Edelfaul 7th Anniversary, DIKDaeDØR, Shoee, Celine Demon, Coasta"
            event.eventType shouldBe "CONCERT"
            event.eventDate shouldBe LocalDate.of(2026, 9, 11)
            event.startTime shouldBe LocalTime.of(21, 30)
            event.sourceUrl shouldBe "https://www.supamolly.de/?p=programm#202609112130"
            event.sourceId shouldBe "supamolly:202609112130"
            event.status shouldBe "SCHEDULED"
            event.soldOut shouldBe false
            event.free shouldBe false
        }

        @Test
        fun `bills the first act as headliner and the rest as support`() {
            eventWithStamp("202609192130").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Headbutt", ArtistRole.HEADLINER),
                    ScrapedArtist("Banana Of Death", ArtistRole.SUPPORT),
                    ScrapedArtist("Moloch", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `resolves the full-size flyer from the thumbnail path`() {
            eventWithStamp("202609112130").imageUrl shouldBe "https://www.supamolly.de/flyer/202609112130.jpg"
        }

        @Test
        fun `leaves the flyer null for a row without one`() {
            eventWithStamp("202609182130").imageUrl.shouldBeNull()
        }

        @Test
        fun `keeps a band name whose conjunction is a backing-act tail intact`() {
            eventWithStamp("202609262130").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Feo & Friends", ArtistRole.HEADLINER),
                    ScrapedArtist("La Mula Santa", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `ignores extra reference-link blocks that bill no act`() {
            // The 03.09 row holds three `.even` blocks: one act plus two bare link blocks.
            val event = eventWithStamp("202609032100")

            event.title shouldBe "Skarface est.1991 La France"
            // The founding tagline is not part of the band's name.
            event.artists shouldContainExactly listOf(ScrapedArtist("Skarface", ArtistRole.HEADLINER))
        }

        @Test
        fun `drops a bare support placeholder from the lineup but keeps it in the title`() {
            val event = eventWithStamp("202609182130")

            event.title shouldBe "Monde de Merde, & Support"
            event.artists shouldContainExactly listOf(ScrapedArtist("Monde de Merde", ArtistRole.HEADLINER))
        }

        @Test
        fun `leaves prices and ticket url unset since the venue publishes neither`() {
            val event = eventWithStamp("202609112130")

            event.pricePresale.shouldBeNull()
            event.priceBoxOffice.shouldBeNull()
            event.priceNote.shouldBeNull()
            event.ticketUrl.shouldBeNull()
        }

        @Test
        fun `reads the genre from the acts' style notes, in billing order`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202610102130"><td class="evcont">
                       <div class="even"><div class="tit"><b>Circus Rhapsody</b></div><div class="beschr">Folk Punk</div></div>
                       <div class="even"><div class="tit"><b>FONA</b></div><div class="beschr">Emo / Alternative</div></div>
                       <div class="even"><div class="tit"><b>Missstand</b></div><div class="beschr">Punk Rock</div></div>
                       </td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).single().genre shouldBe "Folk, Punk, Emo, Alternative"
        }

        @Test
        fun `reads Experimental from an act note that opens with it`() {
            // Bebawinigi's note: "experimental singer, composer, multi-instrumentalist".
            eventWithStamp("202610182100", OCTOBER).genre shouldBe "Experimental"
        }

        @Test
        fun `keeps the notes as the description when they carry a style`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202610102130"><td class="evcont">
                       <div class="even"><div class="tit"><b>Missstand</b></div><div class="beschr">Punk Rock</div></div>
                       </td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).single().description shouldBe "Punk Rock"
        }

        @Test
        fun `leaves the genre unset when no act has a note`() {
            eventWithStamp("202609112130").genre.shouldBeNull()
        }

        @Test
        fun `excludes the reference urls from the description`() {
            // Every `.even` block on this row carries a Bandcamp/Instagram link and no note.
            eventWithStamp("202609112130").description.shouldBeNull()
        }
    }

    @Nested
    inner class NonConcertParsing {
        // Event 21375 was a night with the act `Kneipe offen heute, Bar opens 20:30`.
        @Test
        fun `skips a row that names only the bar's opening`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202612242030"><td class="evcont">
                       <div class="even"><div class="tit"><b>Kneipe offen heute</b></div></div>
                       <div class="even"><div class="tit"><b>Bar opens 20:30</b></div></div></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).shouldBeEmpty()
        }

        @Test
        fun `types an artist-less service night as OTHER rather than a concert`() {
            val event = eventWithStamp("202609061530")

            event.title shouldBe "Kuchen & Kaffee 15:30 Uhr"
            event.eventType shouldBe "OTHER"
            event.eventDate shouldBe LocalDate.of(2026, 9, 6)
            event.startTime shouldBe LocalTime.of(15, 30)
        }

        @Test
        fun `never mints a schedule note as an artist`() {
            eventWithStamp("202609061530").artists.shouldBeEmpty()
        }

        @Test
        fun `keeps the accompanying note as the description`() {
            eventWithStamp("202609061530").description shouldContain "Pizza (Alles auch vegan)"
        }

        @Test
        fun `reads no genre from a prose note`() {
            eventWithStamp("202609061530").genre.shouldBeNull()
        }

        @Test
        fun `types the cafe social billed without a time as OTHER`() {
            val event = eventWithStamp("202610041530", OCTOBER)

            event.title shouldBe "Kuchen & Kaffee"
            event.eventType shouldBe "OTHER"
            event.eventDate shouldBe LocalDate.of(2026, 10, 4)
            event.startTime shouldBe LocalTime.of(15, 30)
        }

        @Test
        fun `never mints the cafe social billed without a time as an artist`() {
            eventWithStamp("202610041530", OCTOBER).artists.shouldBeEmpty()
        }

        @Test
        fun `keeps the cafe social's note as the description and reads no genre from it`() {
            val event = eventWithStamp("202610041530", OCTOBER)

            event.description shouldBe "Kaffee & Kuchen ab 19:30 Pizza (alles auch vegan)"
            event.genre.shouldBeNull()
        }

        @Test
        fun `recognises the cafe social in either word order`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202610111530"><td class="evcont">
                       <div class="even"><div class="tit"><b>Kaffee und Kuchen</b></div></div></td></tr></table>""",
                    baseUrl
                )

            val event = scraper.scrape(document, baseUrl).single()

            event.eventType shouldBe "OTHER"
            event.artists.shouldBeEmpty()
        }

        @Test
        fun `recognises the cafe social with Kaffee misspelt`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202611011530"><td class="evcont">
                       <div class="even"><div class="tit"><b>Kuchen & Kaffe</b></div></div></td></tr></table>""",
                    baseUrl
                )

            val event = scraper.scrape(document, baseUrl).single()

            event.title shouldBe "Kuchen & Kaffe"
            event.eventType shouldBe "OTHER"
            event.artists.shouldBeEmpty()
        }

        @Test
        fun `keeps an act whose name only contains the cafe words`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202610112130"><td class="evcont">
                       <div class="even"><div class="tit"><b>Kaffee & Kuchen Kollektiv</b></div></div></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).single().artists shouldContainExactly
                listOf(ScrapedArtist("Kaffee & Kuchen Kollektiv", ArtistRole.HEADLINER))
        }

        @Test
        fun `skips the monthly programme poster rows`() {
            val stamps = scrape().map { it.sourceId }

            stamps.contains("supamolly:202609022359") shouldBe false
            stamps.contains("supamolly:202609172359") shouldBe false
            scrape(OCTOBER).map { it.sourceId }.contains("supamolly:202610022359") shouldBe false
        }

        @Test
        fun `skips a poster row stamped 23_59 whatever follows the month name, or one that opens with Programm`() {
            // Event 14534 was "Programm Nov 2026".
            listOf("Oktober Supamolly", "Programm Nov 2026", "Oktober Flyer").forEach { title ->
                scraper.scrape(posterRow("202610082359", title), baseUrl) shouldBe emptyList()
            }
        }

        @Test
        fun `skips the January poster row stamped 23_30`() {
            // Event 19250 (#6839).
            scrape(DECEMBER).map { it.sourceId }.contains("supamolly:202701012330") shouldBe false
        }

        @Test
        fun `skips a poster wording at any stamp`() {
            listOf("Januar Programm 2027", "September Prog 2026", "Prog. Sept. 2026", "Programm Nov 2026", "Oktober Supamolly", "Maerz Programm")
                .forEach { title ->
                    scraper.scrape(posterRow("202701012130", title), baseUrl) shouldBe emptyList()
                }
        }

        @Test
        fun `keeps a night whose name only opens with a month at its real time`() {
            listOf("Oktober Flyer", "Mai Supamolly Festival", "Januar Programm Party").forEach { title ->
                scraper.scrape(posterRow("202610172130", title), baseUrl).single().title shouldBe title
            }
        }

        private fun posterRow(
            stamp: String,
            title: String
        ) = Jsoup.parse(
            """<table><tr class="event" id="$stamp"><td class="evcont"><div class="even">
               <div class="tit"><b>$title<div class="progln" alt=""> </div></b></div>
               <div class="beschr  empty"><div class="lin"><div></div></div></div></div></td></tr></table>""",
            baseUrl
        )
    }

    @Nested
    inner class PartyNightsAndRoleLabels {
        @Test
        fun `bills a misspelt live label as LIVE and a DJ list as DJs, never the party's name`() {
            val event = eventWithStamp("202611062200", NOVEMBER)

            event.title shouldBe "Bassfieber: Drum & Bass Party, Lieve: Subact, Djs Bain, Berry T, Kite & Domske"
            event.artists shouldContainExactly
                listOf(
                    ScrapedArtist("Subact", ArtistRole.LIVE),
                    ScrapedArtist("Bain", ArtistRole.DJ),
                    ScrapedArtist("Berry T", ArtistRole.DJ),
                    ScrapedArtist("Kite", ArtistRole.DJ),
                    ScrapedArtist("Domske", ArtistRole.DJ)
                )
        }

        @Test
        fun `keeps a soli party's name in the title only`() {
            val event = eventWithStamp("202611202130", NOVEMBER)

            event.title shouldBe "Soliparty Linienhof, Neofarius Orchestra #249, Option Weg"
            event.artists shouldContainExactly
                listOf(
                    ScrapedArtist("Neofarius Orchestra #249", ArtistRole.HEADLINER),
                    ScrapedArtist("Option Weg", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `drops a soli party named after its beneficiary`() {
            eventWithStamp("202610242130", NOVEMBER).artists.map { it.name }.contains("Sea Punks Soliparty") shouldBe false
        }

        @Test
        fun `bills the act behind an after-party lead-in by its own name, a DJ as DJ`() {
            val event = eventWithStamp("202610242130", NOVEMBER)

            event.title shouldBe
                "Sea Punks Soliparty, Brezel Göring & Psychoanalyse, Ben Bloodygrave, Schnauze, Danach Party mit DJ Spikey Mikey"
            event.artists shouldContainExactly
                listOf(
                    ScrapedArtist("Brezel Göring & Psychoanalyse", ArtistRole.HEADLINER),
                    ScrapedArtist("Ben Bloodygrave", ArtistRole.SUPPORT),
                    ScrapedArtist("Schnauze", ArtistRole.SUPPORT),
                    ScrapedArtist("DJ Spikey Mikey", ArtistRole.DJ)
                )
        }

        @Test
        fun `bills a non-DJ act behind any after-party lead-in as support`() {
            billing("Anschließend Party mit Kapelle Petra", "Aftershow-Party MIT dj Ruth").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Kapelle Petra", ArtistRole.SUPPORT),
                    ScrapedArtist("dj Ruth", ArtistRole.DJ)
                )
        }

        @Test
        fun `bills a night's DJ from its note and keeps the night's name in the title only`() {
            for ((stamp, fixture) in listOf("202610172130" to OCTOBER, "202610172200" to NOVEMBER)) {
                val event = eventWithStamp(stamp, fixture)

                event.title shouldBe "Flowers of Romance, Live: MNGLXMPLR"
                event.artists shouldContainExactly
                    listOf(
                        ScrapedArtist("MNGLXMPLR", ArtistRole.LIVE),
                        ScrapedArtist("DJ Terror Wave", ArtistRole.DJ)
                    )
            }
        }

        @Test
        fun `keeps an act whose note opens with DJ and a style`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202611272130"><td class="evcont"><div class="even"><div class="tit"><b>Some Band</b></div>
                       <div class="beschr">DJ antiauthoritarian decolonial</div></div></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).single().artists shouldContainExactly listOf(ScrapedArtist("Some Band", ArtistRole.HEADLINER))
        }

        @Test
        fun `keeps a band whose name only ends in Party`() {
            billing("The Birthday Party", "Bloc Party").artists shouldContainExactly
                listOf(
                    ScrapedArtist("The Birthday Party", ArtistRole.HEADLINER),
                    ScrapedArtist("Bloc Party", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `keeps an evening's name in the title only, and bills the acts after it`() {
            // Event 17594.
            val event = billing("Klavier Punk Abend", "Leonore Lilia", "The B-Sides Gang", "Niki Smirnoff")

            event.title shouldBe "Klavier Punk Abend, Leonore Lilia, The B-Sides Gang, Niki Smirnoff"
            event.eventType shouldBe "CONCERT"
            event.artists shouldContainExactly
                listOf(
                    ScrapedArtist("Leonore Lilia", ArtistRole.HEADLINER),
                    ScrapedArtist("The B-Sides Gang", ArtistRole.SUPPORT),
                    ScrapedArtist("Niki Smirnoff", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `recognises a hyphenated soli party and a DJ list without a comma`() {
            billing("Soli-Party für den Kiezladen", "DJ's Anna & Bo").artists shouldContainExactly
                listOf(ScrapedArtist("Anna", ArtistRole.DJ), ScrapedArtist("Bo", ArtistRole.DJ))
        }

        @Test
        fun `bills a labelled support and an after-show's DJs, and types the night by its concert`() {
            // Event 15310.
            val event =
                billing("Downtown Steppas", "Vorprogram: Wolara Drums", "Aftershow Djs Antamauna (Soullab) und Bass-T")

            event.eventType shouldBe "CONCERT"
            event.title shouldBe "Downtown Steppas, Vorprogram: Wolara Drums, Aftershow Djs Antamauna (Soullab) und Bass-T"
            event.artists shouldContainExactly
                listOf(
                    ScrapedArtist("Downtown Steppas", ArtistRole.HEADLINER),
                    ScrapedArtist("Wolara Drums", ArtistRole.SUPPORT),
                    ScrapedArtist("Antamauna", ArtistRole.DJ),
                    ScrapedArtist("Bass-T", ArtistRole.DJ)
                )
        }

        @Test
        fun `bills the band behind the Skanta Klaus festival, and keeps a mit inside a band's name`() {
            // Event 15311.
            billing("Skanta Klaus mit Les Calcatoggios", "Port Royal", "Kapelle mit Hut").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Les Calcatoggios", ArtistRole.HEADLINER),
                    ScrapedArtist("Port Royal", ArtistRole.SUPPORT),
                    ScrapedArtist("Kapelle mit Hut", ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `cuts an origin after the act's name`() {
            // Event 15312.
            billing("Necromorph", "St Mincer aus Prag", "Raus aus dem Haus").artists shouldContainExactly
                listOf(
                    ScrapedArtist("Necromorph", ArtistRole.HEADLINER),
                    ScrapedArtist("St Mincer", ArtistRole.SUPPORT),
                    ScrapedArtist("Raus aus dem Haus", ArtistRole.SUPPORT)
                )
        }

        private fun billing(vararg acts: String): ScrapedEvent {
            val blocks = acts.joinToString("") { """<div class="even"><div class="tit"><b>$it</b></div></div>""" }
            val document = Jsoup.parse("""<table><tr class="event" id="202611272130"><td class="evcont">$blocks</td></tr></table>""", baseUrl)
            return scraper.scrape(document, baseUrl).single()
        }
    }

    @Nested
    inner class MalformedInput {
        @Test
        fun `returns an empty list for a page without event rows`() {
            val document = Jsoup.parse("<html><body><table></table></body></html>", baseUrl)

            scraper.scrape(document, baseUrl).shouldBeEmpty()
        }

        @Test
        fun `skips a row whose id is not a date stamp`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="latest"><td class="evcont">
                       <div class="even"><div class="tit"><b>Some Band</b></div></div></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).shouldBeEmpty()
        }

        @Test
        fun `skips a row whose stamp is not a real calendar date`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202613352130"><td class="evcont">
                       <div class="even"><div class="tit"><b>Some Band</b></div></div></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).shouldBeEmpty()
        }

        @Test
        fun `skips a row that bills no act`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202609112130"><td class="date">
                       <div class="uhr">21:30</div></td><td class="evcont"></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).shouldBeEmpty()
        }

        @Test
        fun `falls back to the stamp time when the displayed time is missing`() {
            val document =
                Jsoup.parse(
                    """<table><tr class="event" id="202609112130"><td class="date"></td><td class="evcont">
                       <div class="even"><div class="tit"><b>Some Band</b></div></div></td></tr></table>""",
                    baseUrl
                )

            scraper.scrape(document, baseUrl).single().startTime shouldBe LocalTime.of(21, 30)
        }
    }

    private companion object {
        /** The café social billed as "Kuchen & Kaffee 15:30 Uhr", time in the name. */
        const val SEPTEMBER = "supamolly-overview-2026-09.html"

        /** The café social billed as "Kuchen & Kaffee", time only in the date cell. */
        const val OCTOBER = "supamolly-overview-2026-10.html"

        /** Party names, a `Lieve:` label and a `Djs` list as act blocks. */
        const val NOVEMBER = "supamolly-overview-2026-11.html"

        /** The January poster row stamped 23:30, not 23:59 (#6839). */
        const val DECEMBER = "supamolly-overview-2026-12.html"
    }
}
