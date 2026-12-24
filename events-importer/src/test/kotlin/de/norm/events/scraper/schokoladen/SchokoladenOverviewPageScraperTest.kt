package de.norm.events.scraper.schokoladen

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.paragraphText
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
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

/** Uses a static HTML snapshot of the real Schokoladen Mitte homepage. */
class SchokoladenOverviewPageScraperTest {
    private val scraper = SchokoladenOverviewPageScraper()
    private val baseUrl = "https://www.schokoladen-mitte.de/"

    private fun scrape() = scraper.scrape(fixtureDocument("schokoladen/schokoladen-overview.html", baseUrl), baseUrl)

    @Test
    fun `scrape extracts all events from fixture`() {
        scrape() shouldHaveSize 10
    }

    @Nested
    inner class Pagination {
        @Test
        fun `parses a later page in the next year`() {
            val url = "https://www.schokoladen-mitte.de/?page=8"
            val events = scraper.scrape(fixtureDocument("schokoladen/schokoladen-overview-page-last.html", url), url)

            events shouldHaveSize 8
            events.first().eventDate shouldBe LocalDate.of(2027, 2, 6)
        }
    }

    @Nested
    inner class ConcertParsing {
        @Test
        fun `parses a Musik concert with full data`() {
            val concert = scrape().first { it.sourceId == "schokoladen:e20260711" }

            concert.title shouldBe "MOLOCH (punk, bln) + PINK WONDER (scumpunk, bln)"
            concert.eventType shouldBe "CONCERT"
            concert.eventDate shouldBe LocalDate.of(2026, 7, 11)
            concert.doorsTime shouldBe LocalTime.of(19, 0)
            concert.startTime shouldBe LocalTime.of(20, 0)
            concert.sourceUrl shouldBe "https://www.schokoladen-mitte.de/#e20260711"
            concert.ticketUrl shouldBe "https://vvk.link/4g2kjio"
            concert.imageUrl shouldBe
                "https://www.schokoladen-mitte.de/media/images/3jbQKL49TtTIfkYKypZqNuwmESVzGAI4F0Sm0VVG.jpg"
            concert.subtitle shouldContain "after 22h"
            concert.description shouldContain "Punk in Moll"
            concert.promoters shouldContainExactly listOf("lose temper")
            concert.soldOut shouldBe false
            // The "(genre, origin)" annotations name the genres; "bln" is an origin, not a genre (#1495).
            // The aftershow DJs' note in the subtitle adds its known genres; "punk" is not repeated.
            concert.genre shouldBe "punk, scumpunk, post-punk, new-wave, disco"
        }

        @Test
        fun `reads the sold-out banner and the title genres of a sold-out show`() {
            // 17 September 2026 (#1495): the banner is the subtitle and the last description paragraph.
            val autumn = fixtureDocument("schokoladen/schokoladen-overview-sold-out.html", baseUrl)
            val events = scraper.scrape(autumn, baseUrl)
            val rabbits = events.first { it.sourceId == "schokoladen:e20260917" }

            rabbits.title shouldBe "1000 Rabbits (art-pop, uk) + Lande Hekt (indie-pop/songwriter, uk)"
            rabbits.soldOut shouldBe true
            // The page keeps its shop button; its own words are "10 Tickets on the Doors".
            rabbits.ticketUrl.shouldBeNull()
            rabbits.genre shouldBe "art-pop, indie-pop/songwriter"
            // What the shared normalizer makes of them is its own call; this pins the hand-over.
            normalizeGenre(rabbits.genre) shouldContainExactly listOf("Art-Pop", "Indie", "Singer-Songwriter")

            // Lothario's bio says a tape "sold out in a record 3 months"; that is prose, not the banner.
            val lothario = events.first { it.title.startsWith("Lothario") }
            lothario.soldOut shouldBe false
            lothario.ticketUrl shouldBe "https://vvk.link/4hkv9w0"
        }

        @Test
        fun `reads a bracketed title note as sold out and keeps it out of the artist names`() {
            // 30 September 2026: "[ausverkauft]" was minted into "Please Louise [ausverkauft]"; the page later said the longer form.
            listOf(
                "The Blood Arm (indie/us) + Please Louise [ausverkauft]",
                "The Blood Arm (indie, us/bln) + Please Louise [pre-sale sold out, 10 tix on the doors]"
            ).forEach { title ->
                val event =
                    scraper
                        .scrape(
                            Jsoup.parse(
                                """
                                <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">$title</h2>
                                  <a class="ticket-btn" href="https://vvk.link/4edjm0g">Tickets</a>
                                  <div class="event-info" id="e20260930" data-event-date="2026-09-30"></div></div>
                                """.trimIndent(),
                                baseUrl
                            ),
                            baseUrl
                        ).single()

                event.title shouldBe title
                event.artists.map { it.name } shouldContainExactly listOf("The Blood Arm", "Please Louise")
                event.soldOut shouldBe true
                event.ticketUrl.shouldBeNull()
            }
        }

        @Test
        fun `reads a banged sold-out prefix as sold out and keeps it out of the artist names`() {
            // Event 4479, 20 November 2026: "AUSVERKAUFT! ParkPunk" was minted beside ParkPunk (#5271).
            val title = "AUSVERKAUFT! ParkPunk (deutschpunk, regensburg) + FCKSCHNTZL (punk-rock, bln)"
            val event =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">$title</h2>
                              <a class="ticket-btn" href="https://vvk.link/4edjm0g">Tickets</a>
                              <div class="event-info" id="e20261120" data-event-date="2026-11-20"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()

            event.artists.map { it.name } shouldContainExactly listOf("ParkPunk", "FCKSCHNTZL")
            event.soldOut shouldBe true
            event.ticketUrl.shouldBeNull()
            event.toEventEntity(venueId = 1L, venueSlug = "schokoladen", eventSourceId = 1L).title shouldBe
                "ParkPunk (deutschpunk, regensburg) + FCKSCHNTZL (punk-rock, bln)"
        }

        @Test
        fun `bills nobody from a title's after-show tail`() {
            fun artistsOf(
                title: String,
                subtitle: String = ""
            ): List<String> =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">$title</h2>
                              <h6 class="subtitle">$subtitle</h6>
                              <div class="event-info" id="e20270123" data-event-date="2027-01-23"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()
                    .artists
                    .map { it.name }

            assertSoftly {
                // 23 January 2027, as printed (#6210).
                artistsOf("[sold out] Sudden Infant + Eure Wunden -&gt; ab 22uhr Contravolta DJ Chaos") shouldContainExactly
                    listOf("Sudden Infant", "Eure Wunden")
                artistsOf("Sudden Infant (noise, ch) + Eure Wunden --&gt; after 22h: DJ Chaos") shouldContainExactly listOf("Sudden Infant", "Eure Wunden")
                artistsOf("Sudden Infant + Eure Wunden → ab 22 Uhr Party") shouldContainExactly listOf("Sudden Infant", "Eure Wunden")
                artistsOf("Sudden Infant + Eure Wunden – ab 22:00 Disko") shouldContainExactly listOf("Sudden Infant", "Eure Wunden")
                // The subtitle's after-show DJs still bill.
                artistsOf("Eure Wunden -&gt; ab 22uhr Contravolta DJ Chaos", "&amp; after 22h: DJ Mietze Fiebels") shouldContainExactly
                    listOf("Eure Wunden", "Mietze Fiebels")
                // No clock, no tail: a dash before a word that starts with "ab" is part of the bill.
                artistsOf("Sudden Infant + Abba - Abbey Road") shouldContainExactly listOf("Sudden Infant", "Abba - Abbey Road")
            }
        }

        @Test
        fun `bills the acts of a night title, not the night, its album or a placeholder for more`() {
            fun artistsOf(title: String): List<String> =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">$title</h2>
                              <div class="event-info" id="e20261031" data-event-date="2026-10-31"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()
                    .artists
                    .map { it.name }

            // 29 September and 31 October 2026, as printed.
            artistsOf(
                "15 Jahre Gut Drauf – Jubiläum der Jubiläen mit mOck (math-rock, comeback!) &amp; Petula (lofi-indie-pop, 25 years!)"
            ) shouldContainExactly listOf("mOck", "Petula")
            artistsOf("halloween special w/ Nothing Works (post-hc, bln) &amp; more") shouldContainExactly listOf("Nothing Works")
            // Event 13219: "members of" a band bills the band.
            artistsOf("°new years eve° soli cover night w/ members of Big Eater + Van Urst + Fevering + Milemarker [so far]") shouldContainExactly
                listOf("Big Eater", "Van Urst", "Fevering", "Milemarker")
            // 25 December 2026: "mit:" frames the bill like "mit", and "& more live acts" is a placeholder like "& more" (#4183).
            artistsOf("Weihnachtstrinken mit: Klinge Komplex (rap, le) &amp; more live acts") shouldContainExactly listOf("Klinge Komplex")
            artistsOf("Van Urst x Fevering &amp; Co (cover set!) + Third Lung (weirdo mutant punk) live") shouldContainExactly
                listOf("Van Urst", "Fevering", "Third Lung")
            artistsOf("Winterfest mit: Act One (punk, bln), Act Two &amp; Act Three + more acts") shouldContainExactly
                listOf("Act One", "Act Two", "Act Three")
            artistsOf("Soli-Abend mit Act One &amp; Act Two (punk, bln) &amp; more live acts") shouldContainExactly listOf("Act One", "Act Two")
            // "mit" or "more" inside an act's own name is no frame and no placeholder.
            artistsOf("Mitski Tribute (indie, bln) + Moretti (folk, bln)") shouldContainExactly listOf("Mitski Tribute", "Moretti")
            // "& friends" is the act's own company, kept on its name by the shared splitter, not a placeholder.
            artistsOf("Weihnachtstrinken mit: Klinge Komplex &amp; friends") shouldContainExactly listOf("Klinge Komplex & friends")
            // 9 December 2026: the act follows "Release Show von", and the quoted part after "w/" is the album (#2099).
            artistsOf("Berlin Release Show von Angela Aux w/ \"Das Nichts macht Kopien von sich selbst\" + TBA") shouldContainExactly
                listOf("Angela Aux")
            // 15 February 2027: a quoted album's tour after the act is no act (event 12195).
            artistsOf("GLUT 'BURN' Tour 2027 + special guest") shouldContainExactly listOf("GLUT")
            // Event 13880: a quoted show name right after the annotation is no part of the act.
            artistsOf("ASTORE (P38 GANG, IT) \"Non è un live rap\" - ONE STEP FORWARD Tour") shouldContainExactly listOf("ASTORE")
            // The contracted presents verb and its colon frame the bill, not the promoter (#3213).
            artistsOf("M:Soundtrack prsts: Dark Selbo Release Show (Bln) + CHEEKY (US/Bln)") shouldContainExactly listOf("Dark Selbo", "CHEEKY")
            // Event 12252, 29 January 2027: the contraction "prstns", and genre notes in square brackets.
            artistsOf("wello rausch prstns: remine [clickier voodoo noisepop°da] + Emperor X [experimental folk pop°jacksonville°bln]") shouldContainExactly
                listOf("remine", "Emperor X")
            // A cancelled act the venue brackets ahead of its note is the act, not a genre.
            artistsOf("CANCELLED (Melanie Baker) - Kneipenabend ab 20:00") shouldContainExactly listOf("Melanie Baker")
        }

        @Test
        fun `keeps an origin out of the genres whichever way the venue wrote the annotation`() {
            fun genreOf(title: String): String? =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">$title</h2>
                              <div class="event-info" id="e20260101" data-event-date="2026-01-01"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()
                    .genre

            genreOf("CÚT LỘN (Ho Chi Minh City, hardcore punk) + I HATE THE BOUNCERS (Bln, punk)") shouldBe "hardcore punk, punk"
            genreOf("OCCRASY (SWE) + Social Torsten (Alternative-Punkrock/ Bernau)") shouldBe "Alternative-Punkrock"
            genreOf("BELAKO (Post-Punk/New-Wave, Basque Country) + Ghosts of Berlin (neo grunge)") shouldBe "Post-Punk/New-Wave, neo grunge"
            genreOf("Karaoke Night w/ KJ Der Käpt'n").shouldBeNull()
            // A three-letter genre is not a code, and Leipzig is a place (#2327).
            genreOf("The Groovy Cellar (Beat/Mod)") shouldBe "Beat/Mod"
            genreOf("Awesome Scampis (ska- + pop-punk) + Buster Beat (Ska)") shouldBe "ska- + pop-punk, Ska"
            genreOf("SOKO LiNX - PUNK FÜR LEUTE, DIE PUNK HASZEN - TOUR 2026 + leavr (Leipzig)").shouldBeNull()
            // An annotation of genres only keeps its last part: events 14178 and 14179 lost their reggae.
            genreOf("Wood In Di Fire (Rocksteady, Reggae & Jamaican Jazz)") shouldBe "Rocksteady, Reggae & Jamaican Jazz"
            genreOf("Hot Pursuits (Americana, Soft-Rock, Psychedelic Folk)") shouldBe "Americana, Soft-Rock, Psychedelic Folk"
            // A place the venue spells out stays out, beside a genre or on its own.
            genreOf("Kazamatek (powerpop, punk - Athen)") shouldBe "powerpop"
            genreOf("Grumpy (deutschpunk, regensburg)") shouldBe "deutschpunk"
            genreOf("Sludgeworth (Noise-Rock/Sludge, Norwich/UK)") shouldBe "Noise-Rock/Sludge"
            // Event 14564 stored both towns as genres.
            genreOf("Dosenstolz (Punk/Dresden) + Eddie (Punk/Neuruppin)") shouldBe "Punk"
            genreOf("DORFTERROR (Punkrock/Oberbillig) + special guest") shouldBe "Punkrock"
            // Event 4489 stored the town and dropped the genre: HC is hardcore, not a code.
            genreOf("ANTILLECTUAL (punkrock, NL) + unease (HC/ Potsdam)") shouldBe "punkrock, HC"
        }

        @Test
        fun `stores no genre from a one-part annotation that names none`() {
            fun eventOf(title: String): ScrapedEvent =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">$title</h2>
                              <div class="event-info" id="e20261127" data-event-date="2026-11-27"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()

            // Events 4482 and 4483: a release note, not a genre (#5563).
            eventOf("CAVA (Record Release Day 1) &amp; APOLLO").genre.shouldBeNull()
            eventOf("CAVA (Record Release Day 2) &amp; Catch As Catch Can").genre.shouldBeNull()
            // Event 10888: the status word is no genre, and the night stays sold out.
            val soldOut = eventOf("Live: The TCHIK, SCHIMPFEN und eine ganze geheime Geheimband (ausverkauft)")
            soldOut.genre.shouldBeNull()
            soldOut.soldOut shouldBe true
            eventOf("X (sold out)").genre.shouldBeNull()
            // A one-part genre stays, a coined one too.
            eventOf("Boris Bond (surf) &amp; Thee B.T's (trash/beat/garage)").genre shouldBe "surf, trash/beat/garage"
            eventOf("The Black Elephant Band (AntiFolk) + Gutter Romance (Akustikpunk)").genre shouldBe "AntiFolk, Akustikpunk"
        }

        @Test
        fun `reads every genre of an annotation that names no place`() {
            normalizeGenre("Rocksteady, Reggae & Jamaican Jazz") shouldContainAll listOf("Rocksteady", "Reggae")
        }

        // Events 15460 and 15461: the aftershow DJ's note names the night's genres too. A word the vocabulary does not know
        // (`Psycho Keller`, `glam-punk`, `gay`, `vinyl`) is dropped.
        @Test
        fun `adds the known genres of the aftershow DJ's note in the subtitle`() {
            fun genreOf(
                title: String,
                subtitle: String
            ): String? =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">$title</h2>
                              <h6 class="subtitle">$subtitle</h6>
                              <div class="event-info" id="e20261226" data-event-date="2026-12-26"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()
                    .genre

            assertSoftly {
                genreOf(
                    "Weihnachtstrinken II mit: Menstruationsmassaker (feminist punk, x-berg) + tba",
                    "&amp; after 22h: DJ Sol Tight (Psycho Keller) (glam-punk, soul, indie-rock, disco)"
                ) shouldBe "feminist punk, soul, indie-rock, disco"
                genreOf(
                    "SHEENA IS - Open Stage Punk Drag Night - hosted by Bleach",
                    "&amp; after 22h: DJ Anita Drink (gay / glam / punk / disco / wave / house ... vinyl)"
                ) shouldBe "glam, punk, disco, wave, house"
                // A note that names no genre adds nothing.
                genreOf("Live: The TCHIK", "&amp; after 22h: DJs Mark Fotze x Herpes Kerkeling (Nur Hits - von ikkimel zu Vicky Leandros)").shouldBeNull()
                // A subtitle without the lead-in is not read.
                genreOf("in between days special w/ DJs future sailor &amp; monophonic", "indie / postpunk / new wave / soul ...").shouldBeNull()
            }
        }

        @Test
        fun `derives headliner artists from co-billed title, stripping genre annotations`() {
            val concert = scrape().first { it.sourceId == "schokoladen:e20260711" }

            // The subtitle's "& after 22h: No Tears For The Creatures Of The Night DJs (punk, …)" names the night, not its DJs.
            concert.artists shouldContainExactly
                listOf(
                    ScrapedArtist(name = "MOLOCH", role = ArtistRole.HEADLINER, titleDerived = true),
                    ScrapedArtist(name = "PINK WONDER", role = ArtistRole.HEADLINER, titleDerived = true)
                )
        }

        @Test
        fun `strips a set-count note from a title-derived headliner`() {
            val event = scrape().first { it.sourceId == "schokoladen:e20260715" }
            event.title shouldBe "Toshìn & The Teleporters - 2 Sets!"
            // The subtitle "+ DJ Calamidades Lola" bills the DJ after the show.
            event.artists shouldContainExactly
                listOf(
                    ScrapedArtist(name = "Toshìn & The Teleporters", role = ArtistRole.HEADLINER, titleDerived = true),
                    ScrapedArtist(name = "Calamidades Lola", role = ArtistRole.DJ)
                )
        }

        @Test
        fun `bills the aftershow DJs a subtitle names after its lead-in`() {
            fun djsOf(subtitle: String): List<String> =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">Some Band (punk, bln)</h2>
                              <h6 class="subtitle">$subtitle</h6>
                              <div class="event-info" id="e20261003" data-event-date="2026-10-03"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()
                    .artists
                    .filter { it.role == ArtistRole.DJ }
                    .map { it.name }

            // Subtitles as the venue printed them between 2026-09-05 and 2026-10-02 (#2327).
            assertSoftly {
                djsOf("&amp; after 22h: DJ Mietze Fiebels (post-punk / new wave / disco / indie / mutant pop)") shouldContainExactly
                    listOf("Mietze Fiebels")
                djsOf("&amp; after 22h: Kreuzgut.Disko &amp; DJ Monophonic (post-punk / britpop / indie / 60s ...)") shouldContainExactly
                    listOf("Kreuzgut.Disko", "Monophonic")
                djsOf("&amp; after 22h: Under the Wires w/ DJs Mr Cigarette Butt &amp; Moppi Galoppi (punk, wave, garage, sex-beat)") shouldContainExactly
                    listOf("Mr Cigarette Butt", "Moppi Galoppi")
                djsOf("&amp; after 22h: DJs N'Djinn &amp; Lou Raw (funk / disco / house)") shouldContainExactly listOf("N'Djinn", "Lou Raw")
                djsOf("&amp; after 22h: DJs Suzy Creamcheese &amp; Dörte Linke") shouldContainExactly listOf("Suzy Creamcheese", "Dörte Linke")
                djsOf("&amp; after 22h: DJ Suzy Creamcheese (Berlin Beat Invasion) &amp; Guests (psych, garage, beat)") shouldContainExactly
                    listOf("Suzy Creamcheese")
                djsOf("&amp; after 22h: Everything Crash DJ-Set (ska, rocksteady, early reggae, rare soul &amp; funk)") shouldContainExactly
                    listOf("Everything Crash")
                djsOf("&amp; after 22h: fragil/stabil DJ night (indie-rock, punk, new wave, ndw ...)") shouldContainExactly listOf("fragil/stabil")
                djsOf("&amp; after 22h: Fish'n'Candy DJ-Team (wave, punk, tanz)") shouldContainExactly listOf("Fish'n'Candy")
                djsOf("&amp; after 22h: DJ Don Kamisi aka Schapur (punk, post-punk, ndw… )") shouldContainExactly listOf("Don Kamisi")
                djsOf("&amp; after 22h: DJs Whywolf (sonic sisters) &amp; guest") shouldContainExactly listOf("Whywolf")
                // 20 November 2026: a guest slot keeps no role word in the name (#4886).
                djsOf("&amp; after 22h: Kreuzgut.Disko DJs + Gast DJ Christian Krach (post-punk / indie-pop / shoegaze ...)") shouldContainExactly
                    listOf("Kreuzgut.Disko", "Christian Krach")
                djsOf("+ Gast DJ Christian Krach") shouldContainExactly listOf("Christian Krach")
                djsOf("+ Gast-DJ Christian Krach") shouldContainExactly listOf("Christian Krach")
                // 5 December 2026: the role label carries a colon.
                djsOf("&amp; after 22h: DJ: Kingston Headroll &amp; Berlitonian") shouldContainExactly listOf("Kingston Headroll", "Berlitonian")
                djsOf("&amp; after 22h: DJ TBA").shouldBeEmpty()
                // Event 21207: the bar's DJ after `w/`.
                djsOf("+ bar dj-set w/ DJ Pris V!") shouldContainExactly listOf("Pris V!")
                djsOf("+ aftershow bar-dj-set w/ crunch tapes very own Covvboy").shouldBeEmpty()
                // No lead-in, no lineup: a cancellation note and the sold-out banner are not DJs.
                djsOf("[unfortunately Cool Sorcery had to cancel their EU-Tour]").shouldBeEmpty()
                djsOf("---&gt; Ausverkauft / Sold Out / 10 Tickets on the Doors at 19:00 &lt;---").shouldBeEmpty()
            }
        }

        @Test
        fun `parts two acts at a conjunction after a genre note, and bills a description line's aftershow DJs`() {
            // Event 16741: billed as one act, `Spy & The Groovy Cellar`, and no DJs.
            val event =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6>
                              <h2 class="fw-bold">Spy (60s Power Pop) &amp; The Groovy Cellar (Mod Pop)</h2>
                              <h6 class="subtitle">Suzy Creamcheese (60's), Emily Jones aka Natalie Stardust (Indie) &amp; Smoke Turner (60's)</h6>
                              <div class="event-info" id="e20270115" data-event-date="2027-01-15"><div class="event-description">
                                <p>Spy wurden in den späten 90ern gegründet.</p>
                                <p>Aftershow DJ's, Suzy Creamcheese (60's), Emily Jones aka Natalie Stardust (Indie) &amp; Smoke Turner (60's)</p>
                              </div></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()

            event.artists.map { it.name to it.role } shouldContainExactly
                listOf(
                    "Spy" to ArtistRole.HEADLINER,
                    "The Groovy Cellar" to ArtistRole.HEADLINER,
                    "Suzy Creamcheese" to ArtistRole.DJ,
                    "Emily Jones" to ArtistRole.DJ,
                    "Smoke Turner" to ArtistRole.DJ
                )
        }

        @Test
        fun `parts two acts at a doubled conjunction after a genre note`() {
            fun actsOf(title: String): List<String> =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><h6 class="category">Musik</h6><h2 class="fw-bold">$title</h2>
                              <div class="event-info" id="e20270130" data-event-date="2027-01-30"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()
                    .artists
                    .map { it.name }

            assertSoftly {
                // 30 January 2027: the venue typed the `&` twice, and the second act was billed as `& Zigaretti` (#6048).
                actsOf("Whippets (grunge-gaze / garage-post-punk, us) &amp; &amp; ZIGARETTI (dadaistic post-punk, bln)") shouldContainExactly
                    listOf("Whippets", "ZIGARETTI")
                actsOf("Whippets (grunge-gaze, us) und &amp; ZIGARETTI (post-punk, bln)") shouldContainExactly listOf("Whippets", "ZIGARETTI")
                // A word after the conjunction opens the next act's name.
                actsOf("Whippets (grunge-gaze, us) &amp; And Also The Trees (post-punk, uk)") shouldContainExactly
                    listOf("Whippets", "And Also The Trees")
            }
        }

        @Test
        fun `extracts no artist from an anniversary Hoffest title`() {
            val hoffest = scrape().first { it.sourceId == "schokoladen:e20260717" }
            hoffest.title shouldBe "36 Jahre Schokoladen - Hoffest"
            hoffest.artists.shouldBeEmpty()
        }

        @Test
        fun `parses times given in the German Einlass and h-suffixed form`() {
            // "36 Jahre Schokoladen - Hoffest" lists only "Einlass: 18:30 Uhr" — a doors time, no show time.
            val hoffest = scrape().first { it.sourceId == "schokoladen:e20260717" }
            hoffest.doorsTime shouldBe LocalTime.of(18, 30)
            hoffest.startTime.shouldBeNull()

            // "LSD" lists "Einlass 19h Beginn 20h" — h-suffixed doors and show.
            val lsd = scrape().first { it.sourceId == "schokoladen:e20260721" }
            lsd.doorsTime shouldBe LocalTime.of(19, 0)
            lsd.startTime shouldBe LocalTime.of(20, 0)
        }

        @Test
        fun `reads times written before their labels, with Konzert as the start`() {
            // Revolte Tanzbein, 5 September 2026: "19:00 Einlass - 20:00 Konzert - 22:00 DJ-Set" (#1141).
            val autumn = fixtureDocument("schokoladen/schokoladen-overview-time-line.html", baseUrl)
            val revolte = scraper.scrape(autumn, baseUrl).first { it.sourceId == "schokoladen:e20260905" }
            revolte.doorsTime shouldBe LocalTime.of(19, 0)
            revolte.startTime shouldBe LocalTime.of(20, 0)
        }

        @Test
        fun `reads a clock-first line without dashes time-first, with Lesung as the start`() {
            // October 2026: the dashes are gone, and label-first read "Einlass 20:00" and "Konzert 22:00" (#3157).
            assertSoftly {
                timesOf("19:00 Einlass 20:00 Konzert 22:00 Dj-Set") shouldBe (LocalTime.of(19, 0) to LocalTime.of(20, 0))
                timesOf("19:00 Doors 20:00 Konzert 22:00 Dj-Set") shouldBe (LocalTime.of(19, 0) to LocalTime.of(20, 0))
                timesOf("19:00 Einlass 20:00 Lesung") shouldBe (LocalTime.of(19, 0) to LocalTime.of(20, 0))
                timesOf("Einlass 19h Beginn 20h") shouldBe (LocalTime.of(19, 0) to LocalTime.of(20, 0))
                timesOf("doors 19:00 - show 20:00 - DJs after 22:00") shouldBe (LocalTime.of(19, 0) to LocalTime.of(20, 0))
            }
        }

        private fun timesOf(timeLine: String): Pair<LocalTime?, LocalTime?> {
            val page =
                """
                <div class="event"><div class="container"><h2 class="fw-bold">Night</h2></div>
                <div class="container"><div class="event-info" id="e20261018" data-event-date="2026-10-18">
                <div class="event-facts"><p><strong>Time</strong><br><span>$timeLine</span></p></div>
                </div></div></div>
                """.trimIndent()
            val event = scraper.scrape(Jsoup.parse(page, baseUrl), baseUrl).single()
            return event.doorsTime to event.startTime
        }
    }

    @Nested
    inner class OtherCategories {
        @Test
        fun `maps a Lesung category to READING and bills the Lesebühne its description repeats (#5722)`() {
            val reading = scrape().first { it.sourceId == "schokoladen:e20260721" }

            reading.title shouldBe "LSD - liebe statt drogen"
            reading.eventType shouldBe "READING"
            reading.promoters shouldContainExactly listOf("die lesebühne")
            reading.artists.map { it.name } shouldContainExactly listOf("LSD")
        }

        private fun punkReading(authorParagraph: String) =
            scraper
                .scrape(
                    Jsoup.parse(
                        """
                        <div class="event"><div class="container"><h6 class="category">Lesung</h6>
                        <h2 class="fw-bold">Lesung: Punktraditionen Alles, wirklich alles, was man über Punks wissen muss - Joachim Hiller</h2></div>
                        <div class="container"><div class="event-info" id="e20270411" data-event-date="2027-04-11">
                        <div class="event-description"><p>Punktraditionen<br>Alles, wirklich alles, was man über Punks wissen muss</p>
                        $authorParagraph<p>50 Einblicke in die Welt der nicht so raren Spezies Punk</p></div>
                        </div></div></div>
                        """.trimIndent(),
                        baseUrl
                    ),
                    baseUrl
                ).single()

        @Test
        fun `bills a reading's author named after the title's last dash (event 20279)`() {
            val reading = punkReading("<p>Joachim Hiller</p>")

            reading.eventType shouldBe "READING"
            reading.artists shouldContainExactly listOf(ScrapedArtist(name = "Joachim Hiller", role = ArtistRole.HEADLINER, titleDerived = true))
        }

        @Test
        fun `bills no author after the dash unless the description gives the name a paragraph (event 20279)`() {
            punkReading("").artists.shouldBeEmpty()
        }

        @Test
        fun `leaves a Spezial category unmapped so it defaults to OTHER downstream`() {
            val special = scrape().first { it.sourceId == "schokoladen:e20260724" }

            special.title shouldContain "SHEENA IS"
            special.eventType.shouldBeNull()
            special.ticketUrl.shouldBeNull()
            // The title is a night, not an act; the subtitle's "& after 22h: DJ Anita Drink" is the one billed name.
            special.artists shouldContainExactly listOf(ScrapedArtist(name = "Anita Drink", role = ArtistRole.DJ))
        }

        @Test
        fun `bills the DJ of a bar night and reads the DJ's label note as no genre`() {
            fun nightOf(
                category: String,
                title: String
            ) = scraper
                .scrape(
                    Jsoup.parse(
                        """
                        <div class="event"><h6 class="category">$category</h6><h2 class="fw-bold">$title</h2>
                          <h6 class="subtitle">cozy bar night &amp; indie, grunge, shoegaze, emo, post-punk vinyl listening evening</h6>
                          <div class="event-info" id="e20261125" data-event-date="2026-11-25"></div></div>
                        """.trimIndent(),
                        baseUrl
                    ),
                    baseUrl
                ).single()

            // Event 14987: the note names the DJ's record label and agency.
            val barNight = nightOf("Kneipe", "Kneipenabend / Bar Night + DJ Pivnoy Cowboy (Crunch Tapes / LVFT)")
            barNight.genre.shouldBeNull()
            barNight.artists shouldContainExactly listOf(ScrapedArtist(name = "Pivnoy Cowboy", role = ArtistRole.DJ))
            // A DJ's note that names a known genre stays a genre, and a band's coined genre is kept.
            nightOf("Kneipe", "Kneipenabend + DJ Mietze Fiebels (post-punk / new wave)").genre shouldBe "post-punk/new wave"
            nightOf("Musik", "Daniel Benyamin (ghost-pop)").genre shouldBe "ghost-pop"
        }
    }

    @Nested
    inner class Robustness {
        @Test
        fun `strips a trailing presents flourish from the promoter`() {
            val event = scrape().first { it.sourceId == "schokoladen:e20260723" }
            event.promoters shouldContainExactly listOf("little league shows")
        }

        @Test
        fun `splits co-promoters the venue joins with commas and ampersands`() {
            val autumn = fixtureDocument("schokoladen/schokoladen-overview-time-line.html", baseUrl)
            val event = scraper.scrape(autumn, baseUrl).first { it.sourceId == "schokoladen:e20260910" }
            event.promoters shouldContainExactly listOf("beav boloney", "wild wax", "little league shows")
        }

        @Test
        fun `cuts the promoter span at its presents word or tagline and splits every co-promoter`() {
            // Spans as the venue printed them on 2026-09-30 and 2026-10-03.
            fun promotersOf(span: String): List<String> =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><span class="promoter">$span</span><h2 class="fw-bold">Some Act</h2>
                              <div class="event-info" id="e20261001" data-event-date="2026-10-01"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()
                    .promoters

            assertSoftly {
                promotersOf("m:soundtrack prsnts a friends celebrating friends festival:") shouldContainExactly listOf("m:soundtrack")
                promotersOf("m:soundtrack prsnts: Falling into Autumn: Dreamy Indie &amp; Late-Night Happenings &nbsp;") shouldContainExactly
                    listOf("m:soundtrack")
                promotersOf("m:soundtrack: bridging the psychedelic traditions of Latin America") shouldContainExactly listOf("m:soundtrack")
                promotersOf("little league shows present: &nbsp;") shouldContainExactly listOf("little league shows")
                promotersOf("bricks agency &amp; little league shows present: &nbsp;") shouldContainExactly
                    listOf("bricks agency", "little league shows")
                promotersOf("thirsty &amp; miserable + crunch tapes presents: &nbsp;") shouldContainExactly
                    listOf("thirsty & miserable", "crunch tapes")
                promotersOf("Trust + thirsty &amp; miserable presents: &nbsp;") shouldContainExactly listOf("Trust", "thirsty & miserable")
                promotersOf("old &amp; fast prsnts: &nbsp;") shouldContainExactly listOf("old & fast")
                promotersOf("punkfilmfest berlin booking + the living proof prsnt: &nbsp;") shouldContainExactly
                    listOf("punkfilmfest berlin booking", "the living proof")
                promotersOf("amadis, dynamite konzerte &amp; lls prsnt: &nbsp;") shouldContainExactly
                    listOf("amadis", "dynamite konzerte", "little league shows")
                promotersOf("n.e.s.t.a. &amp; little league shows prsnt: &nbsp;") shouldContainExactly listOf("n.e.s.t.a.", "little league shows")
                promotersOf("offbeatclub prsnts &nbsp;") shouldContainExactly listOf("offbeatclub")
                promotersOf("Sonic Boom &nbsp;") shouldContainExactly listOf("Sonic Boom")
                // 25 December 2026: the German invitation, cut like a presents word (#4183).
                promotersOf("Beatz aus der Kurve &amp; Else Jahn Kurve laden ein zum &nbsp;") shouldContainExactly
                    listOf("Beatz aus der Kurve", "Else Jahn Kurve")
                promotersOf("Kiezkollektiv lädt ein zur Soliparty: &nbsp;") shouldContainExactly listOf("Kiezkollektiv")
                // 2 January 2027: co-promoters joined by a spaced slash (#5556). A bare slash is part of a name.
                promotersOf("Ready Steady Go / Pleasure Seekers Club") shouldContainExactly listOf("Ready Steady Go", "Pleasure Seekers Club")
                promotersOf("Punk/Hardcore Booking + Trust presents: &nbsp;") shouldContainExactly listOf("Punk/Hardcore Booking", "Trust")
            }
        }

        @Test
        fun `stores a door-ticket notice in the promoter span as the price note, not as a promoter`() {
            // 20 November 2026 (#4886).
            val event =
                scraper
                    .scrape(
                        Jsoup.parse(
                            """
                            <div class="event"><span class="promoter">Nur 10 Tickets an der Abendkasse!</span><h2 class="fw-bold">ParkPunk (deutschpunk, regensburg)</h2>
                              <div class="event-info" id="e20261120" data-event-date="2026-11-20"></div></div>
                            """.trimIndent(),
                            baseUrl
                        ),
                        baseUrl
                    ).single()

            event.promoters.shouldBeEmpty()
            event.priceNote shouldBe "Nur 10 Tickets an der Abendkasse!"
        }

        @Test
        fun `all events carry the required identity fields`() {
            val events = scrape()
            events.forEach { event ->
                event.title.isNotBlank() shouldBe true
                event.sourceId.startsWith("schokoladen:e") shouldBe true
                event.sourceUrl.startsWith("https://www.schokoladen-mitte.de/#") shouldBe true
            }
        }

        @Test
        fun `returns no events for a page without event blocks`() {
            val empty = scraper.scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl)
            empty.shouldBeEmpty()
        }
    }

    // The closing lines of upcoming nights on 2026-11-12: Death Party (event 13788), 4477, 4635, 4501, 4505.
    @Test
    fun `drops the closing ticket and Facebook links, and keeps every other closing line`() {
        val body = "DEATH PARTY is an Austin, TX based garage punk trio."
        val footer = SchokoladenOverviewPageScraper::withoutLinkFooter

        footer("$body\n---\nvvk.link/4qvl66o") shouldBe body
        footer("$body\n---\nvvk.link/4gtf6wg / fb.com/events/4380841088843558") shouldBe body
        footer("$body\n—\n/ vvk.link/4nrptm8 /\n—") shouldBe body
        footer("$body\nTickets hier: https://vvk.link/4mtd40g") shouldBe body
        footer("$body\nhttps://pekingrecords.bandcamp.com/album/x\nticket s: ---> https://vvk.link/4qq1u9c") shouldBe
            "$body\nhttps://pekingrecords.bandcamp.com/album/x"
        // A link inside a sentence, and a rule with no link after it, are the venue's text.
        footer("$body\nTremors (Punk, Osnabrück) Tickets: https://vvk.link/4okamnk") shouldBe
            "$body\nTremors (Punk, Osnabrück) Tickets: https://vvk.link/4okamnk"
        footer("$body\n---") shouldBe "$body\n---"
    }

    @Test
    fun `keeps the line breaks and blank lines of a one-paragraph description (event 17090)`() {
        val info =
            Jsoup
                .parse(
                    """
                    <div class="event-info" id="e20270113" data-event-date="2027-01-13"><div class="event-description">
                    <p><strong>Kolosser</strong> (Noiserock, Berlin)<br /><a href="https://kolosser.bandcamp.com">https://kolosser.bandcamp.com</a><br /><br />doors 19:00 - show 20:00<br /><br /><br /><strong>Kolosser</strong> is a noise rock band.</p>
                    </div></div>
                    """.trimIndent(),
                    baseUrl
                ).selectFirst(".event-info")

        scraper.parseDescription(info) shouldBe
            "**Kolosser** (Noiserock, Berlin)\nhttps://kolosser.bandcamp.com\n\ndoors 19:00 - show 20:00\n\n**Kolosser** is a noise rock band."
    }

    // The venue bolds each band where the text introduces it (#6023).
    @Test
    fun `keeps the bold of the description`() {
        val descriptions = scrape().mapNotNull { it.description }

        descriptions.single { "Ghosts of Berlin" in it } shouldContain "**Ghosts of Berlin**"
    }

    // Every fixture strips to the words it stored before #6023, whitespace aside: the description now keeps the venue's line breaks.
    @Test
    fun `strips the markup to the plain description stored before`() {
        FIXTURES.forEach { fixture ->
            fixtureDocument("schokoladen/$fixture", baseUrl).select(".event-info").forEach { info ->
                val before =
                    info
                        .selectFirst(".event-description")
                        ?.select("p")
                        ?.paragraphText()
                        ?.let(SchokoladenOverviewPageScraper::withoutLinkFooter)
                stripMarkupOrNull(scraper.parseDescription(info))?.collapsed() shouldBe before?.collapsed()
            }
        }
    }

    private fun String.collapsed() = replace(Regex("""\s+"""), " ").trim()

    private companion object {
        val FIXTURES =
            listOf(
                "schokoladen-overview.html",
                "schokoladen-overview-page-2.html",
                "schokoladen-overview-page-last.html",
                "schokoladen-overview-sold-out.html",
                "schokoladen-overview-time-line.html"
            )
    }
}
