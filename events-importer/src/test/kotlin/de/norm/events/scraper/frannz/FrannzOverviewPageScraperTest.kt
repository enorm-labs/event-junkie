package de.norm.events.scraper.frannz

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Uses a saved snapshot of the real Frannz homepage as a regression fixture. The
 * clock is pinned to 2026-07-01 so the year-rollover date inference is
 * deterministic against the fixture's Juli-onward dates.
 */
class FrannzOverviewPageScraperTest {
    private val baseUrl = "https://frannz.eu/"

    // Fixed just before the fixture's earliest event (08 Juli) so July dates stay in 2026.
    private val clock =
        Clock.fixed(
            ZonedDateTime.of(2026, 7, 1, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant(),
            ZoneId.systemDefault()
        )
    private val scraper = FrannzOverviewPageScraper(clock = clock)
    private lateinit var html: String

    @BeforeEach
    fun setUp() {
        html = fixtureText("frannz/frannz-overview.html")
    }

    private fun scrape() = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl)

    // 89 plain articles and 11 the venue flags `highlight` while giving them full event data; the
    // 7 carousel teasers carry neither a title nor a date and stay out (#1797). Three Swing Patrol
    // classes are participation formats and stay out too.
    @Test
    fun `scrape extracts every article carrying an event, whatever its class`() {
        scrape() shouldHaveSize 97
    }

    // The class says which nights the venue promotes, not which markup it rendered. Excluding it
    // dropped these four touring concerts, each present in this fixture all along.
    @Test
    fun `scrape reads a promoted night that carries full event data`() {
        val titles = scrape().map { it.title }

        titles shouldContainAll listOf("Klez.e", "The Bones Of J.R. Jones", "Henrik Freischlader", "Clan Of Xymox")
    }

    // A teaser renders a date and a name into a slider and nothing else, so it is not an event.
    @Test
    fun `scrape skips a carousel teaser`() {
        val teaser =
            """
            <html><body>
              <article class="highlight post-1 events type-events" id="post-1">
                <div class="slider-infos top"><span class="date">25.09.</span></div>
                <div class="event-slider-img"></div>
              </article>
            </body></html>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(teaser, baseUrl), baseUrl).shouldBeEmpty()
    }

    @Nested
    inner class ConcertParsing {
        @Test
        fun `parses concert with promoter, image and inferred year`() {
            val concert = scrape().first { it.title == "Freshlyground" }

            concert.eventType shouldBe "CONCERT"
            concert.eventDate shouldBe LocalDate.of(2026, 7, 9)
            concert.doorsTime shouldBe LocalTime.of(19, 0)
            concert.startTime shouldBe LocalTime.of(20, 0)
            concert.sourceUrl shouldBe "https://frannz.eu/#post-9708"
            concert.sourceId shouldBe "frannz:9708"
            concert.imageUrl shouldContain "images.copilot.events"
            concert.description shouldContain "Apartheid"
            concert.promoters shouldContainExactly listOf("Friendly Reminder", "rausgegangen")
        }

        @Test
        fun `extracts the title as headliner for concerts`() {
            val concert = scrape().first { it.title == "Freshlyground" }

            concert.artists shouldContainExactly listOf(ScrapedArtist(name = "Freshlyground", role = ArtistRole.HEADLINER, titleDerived = true))
        }
    }

    @Nested
    inner class PartyParsing {
        @Test
        fun `parses party with subtitle, box-office price and ticket link`() {
            val party = scrape().first { it.title == "Tannz im Frannz -auf 2 Floors" }

            party.eventType shouldBe "PARTY"
            party.eventDate shouldBe LocalDate.of(2026, 7, 11)
            party.doorsTime.shouldBeNull()
            party.startTime shouldBe LocalTime.of(22, 0)
            party.subtitle shouldBe "1st floor: DJ Dr.M (Pop, Dance, HipHop) / 2nd floor: Rock/Indie mit DJ Stan"
            party.priceBoxOffice shouldBe BigDecimal("10.00")
            party.pricePresale.shouldBeNull()
            party.ticketUrl shouldBe "https://shop.copilot.events/frannz/events/7cb59a74-6fa0-421b-b534-9162d0bc9c16"
        }

        // The DJs of a party come from its subtitle, one per floor, with the floor as the stage (#5299).
        @Test
        fun `a party bills the DJs its floors name`() {
            val party = scrape().first { it.title == "Tannz im Frannz -auf 2 Floors" }

            party.artists shouldContainExactly
                listOf(
                    ScrapedArtist(name = "DJ Dr.M", role = ArtistRole.DJ, stage = "1st floor"),
                    ScrapedArtist(name = "DJ Stan", role = ArtistRole.DJ, stage = "2nd floor")
                )
        }

        // `auf 1 Floor:` is a floor label without a floor's name, so the act gets no stage.
        @Test
        fun `a party on one unnamed floor bills its DJ without a stage`() {
            val party = scrape().first { it.title == "Rebel Yell – Vamos a la Playa!" }

            party.artists shouldContainExactly listOf(ScrapedArtist(name = "DJ Hey, my Commander", role = ArtistRole.DJ))
        }

        @Test
        fun `drops the raw ticket-markdown line from the description`() {
            val party = scrape().first { it.title == "Tannz im Frannz -auf 2 Floors" }

            party.description shouldContain "auf 2 Floors"
            party.description shouldNotContain "shop.copilot.events"
        }
    }

    @Nested
    inner class UntypedEvent {
        @Test
        fun `infers the type from the title when the article has no event_typ taxonomy class`() {
            // Frannz omits the taxonomy class for this quiz, so the venue-level
            // mapping yields null; the title-based fallback classifies it as QUIZ
            // (and extracts no artists, since a quiz names an event, not an act).
            val quiz = scrape().first { it.title == "Quiz Night Show" }

            quiz.eventType shouldBe "QUIZ"
            quiz.doorsTime shouldBe LocalTime.of(18, 0)
            quiz.startTime shouldBe LocalTime.of(19, 0)
            quiz.promoters.shouldBeEmpty()
            quiz.artists.shouldBeEmpty()
        }
    }

    @Nested
    inner class TitleCleaning {
        @Test
        fun `strips the trailing Nachholtermin reschedule note from titles`() {
            val titles = scrape().map { it.storedTitle() }
            // The three rescheduled shows keep only the act name.
            titles shouldContainAll listOf("Iggi Kelly", "The Dear Hunter", "Pohlmann")
            titles.forEach { it shouldNotContain "Nachholtermin" }
        }

        @Test
        fun `drops a trailing sold-out annotation from the title and its derived headliner`() {
            // A "(ausverkauft)" suffix must not fork the act into a second artist row.
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">Pohlmann (ausverkauft)</h2>
                    <div class="event-day">10</div>
                    <div class="event-month">Dezember</div>
                </article>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.title shouldBe "Pohlmann"
            event.title shouldNotContain "ausverkauft"
            event.artists shouldContainExactly listOf(ScrapedArtist(name = "Pohlmann", role = ArtistRole.HEADLINER, titleDerived = true))
            event.soldOut shouldBe true
        }

        // The sing-along is a format with no performer named, and stays a concert as the venue types it (#1902).
        @Test
        fun `bills no act for a sing-along night`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">SingAlong – Das große Mitsing-Event</h2>
                    <h4 class="event-utitle">Reise durch die größten Hits von ABBA</h4>
                    <div class="event-day">25</div>
                    <div class="event-month">September</div>
                </article>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.eventType shouldBe "CONCERT"
            event.artists.shouldBeEmpty()
        }

        // Event 4674 is a class, taken part in rather than watched (EVENT_SCOPE.md §3.2).
        @Test
        fun `skips a dance class`() {
            listOf("Learn to Swing Dance mit Swing Patrol", "Tanzkurs Standard").forEach { title ->
                scraper.scrape(Jsoup.parse(article(title), baseUrl), baseUrl).shouldBeEmpty()
            }
        }

        @Test
        fun `keeps the swing night after the class, the sing-along and a party with a sing-along floor`() {
            val titles =
                listOf(
                    "Red RHYTHM – Swing Dance Night",
                    "SingAlong – Das große Mitsing-Konzert in Berlin",
                    "Die Schöne Silvesterparty 2026 – Sing it back! & SingAlong Special im Salon!",
                    "Dirty Dancing Party"
                )

            titles.forEach { title ->
                scraper.scrape(Jsoup.parse(article(title), baseUrl), baseUrl).single().title shouldBe title
            }
        }

        private fun article(title: String) =
            """
            <article id="post-1" class="events event_typ-ballroomparty">
                <h2 class="event-title">$title</h2>
                <div class="event-day">29</div>
                <div class="event-month">Oktober</div>
            </article>
            """.trimIndent()

        // Production stored "Haken -ausverkauft" as the act and the show as on sale (#1840).
        @Test
        fun `reads a dash-framed sold-out note as sold out and keeps it out of the act`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">Haken -ausverkauft-</h2>
                    <div class="event-day">6</div>
                    <div class="event-month">Oktober</div>
                </article>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.title shouldBe "Haken"
            event.soldOut shouldBe true
            event.artists shouldContainExactly listOf(ScrapedArtist(name = "Haken", role = ArtistRole.HEADLINER, titleDerived = true))
        }

        @Test
        fun `leaves a title without a note on sale`() {
            scrape().filter { !it.title.contains("ausverkauft", ignoreCase = true) }.forEach { it.soldOut shouldBe false }
        }
    }

    @Nested
    inner class ClosureNotice {
        private val notice = fixtureText("frannz/frannz-closure-notice.html")

        private fun titled(title: String) =
            """
            <article id="post-1" class="events event_typ-konzert">
                <h2 class="event-title">$title</h2>
                <div class="event-day">26</div>
                <div class="event-month">September</div>
            </article>
            """.trimIndent()

        // Stored as a CONCERT with its title as the act (#3669).
        @Test
        fun `skips an article whose title closes the house`() {
            scraper.scrape(Jsoup.parse(notice, baseUrl), baseUrl).shouldBeEmpty()
        }

        // The fixture is a whole article: under another title it is an event, so the title is what drops it.
        @Test
        fun `reads the same article under an act's title`() {
            val renamed = notice.replace("Frannz Biergarten bleibt heute geschlossen!", "Rebel Yell")

            scraper.scrape(Jsoup.parse(renamed, baseUrl), baseUrl).single().title shouldBe "Rebel Yell"
        }

        @Test
        fun `skips the short and plural forms of the notice`() {
            listOf("Biergarten bleibt heute zu", "CLUB UND BIERGARTEN BLEIBEN GESCHLOSSEN").forEach { title ->
                scraper.scrape(Jsoup.parse(titled(title), baseUrl), baseUrl).shouldBeEmpty()
            }
        }

        @Test
        fun `keeps a title that says geschlossen, bleiben or zu in another sense`() {
            val titles =
                listOf(
                    "Geschlossene Gesellschaft",
                    "Wir bleiben zu Hause",
                    "Die Tür bleibt geschlossen – Live",
                    "Augen zu und durch"
                )

            titles.forEach { title ->
                scraper.scrape(Jsoup.parse(titled(title), baseUrl), baseUrl).single().title shouldBe title
            }
        }
    }

    @Nested
    inner class RelocationStatus {
        // The venue announces a show that moved *out* of the house as a title suffix. Left unread
        // it was stored SCHEDULED at a venue it will not play, with the note baked into both the
        // title and the title-derived headliner ("Mad Tsai -verlegt ins Gretchen-" as an artist).
        @Test
        fun `reads a moved-out show as RELOCATED and keeps the note out of the title and artist`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">MAD TSAI -verlegt ins Gretchen-</h2>
                    <div class="event-day">26</div>
                    <div class="event-month">September</div>
                </article>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.status shouldBe "RELOCATED"
            event.storedTitle() shouldBe "MAD TSAI"
            event.artists shouldContainExactly listOf(ScrapedArtist(name = "MAD TSAI", role = ArtistRole.HEADLINER, titleDerived = true))
            // The raw title is the note; the boundary reads the destination off it (#1551).
            event.statusNote shouldBe "MAD TSAI -verlegt ins Gretchen-"
            event.toEventEntity(venueId = 1L, venueSlug = "frannz-club", eventSourceId = 1L).relocatedTo shouldBe "Gretchen"
        }

        @Test
        fun `reads a destination-first move note as RELOCATED and keeps it out of the act`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">Georgia Cavallo -ins Lido verlegt-</h2>
                    <div class="event-day">9</div>
                    <div class="event-month">Dezember</div>
                </article>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.status shouldBe "RELOCATED"
            event.storedTitle() shouldBe "Georgia Cavallo"
            event.artists shouldContainExactly listOf(ScrapedArtist(name = "Georgia Cavallo", role = ArtistRole.HEADLINER, titleDerived = true))
            event.toEventEntity(venueId = 1L, venueSlug = "frannz-club", eventSourceId = 1L).relocatedTo shouldBe "Lido"
        }

        // Event 17444: a show moved *into* the house says so in the title. It plays here, and the note is neither title nor act.
        @Test
        fun `keeps a show moved in by its title SCHEDULED, with the note out of the title and the act`() {
            val html =
                """
                <article id="post-10155" class="events event_typ-konzert">
                    <h2 class="event-title">Girl In The Year Above -verlegt in den Frannz-</h2>
                    <div class="event-day">3</div>
                    <div class="event-month">März</div>
                </article>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()
            val entity = event.toEventEntity(venueId = 1L, venueSlug = "frannz-club", eventSourceId = 1L)

            event.storedTitle() shouldBe "Girl In The Year Above"
            event.artists.map { it.name } shouldContainExactly listOf("Girl In The Year Above")
            entity.status shouldBe "SCHEDULED"
        }

        // The mirror case, and the reason the status is read from the title and never the subtitle:
        // every "verlegt" in the fixture belongs to a show that moved *into* Frannz and is stated
        // in the sub-title ("Die Show wird aus dem Prachtwerk ins Frannz verlegt!"). Those do take
        // place here and must stay SCHEDULED. This event also carries a "– HOCHVERLEGUNG" title
        // tail, which cleanEventTitle strips without it becoming a status.
        @Test
        fun `keeps a show that moved into the house SCHEDULED`() {
            val movedIn = scrape().first { it.storedTitle() == "OCT (ON COMPANY TIME)" }

            movedIn.subtitle shouldContain "ins Frannz verlegt"
            movedIn.status shouldBe "SCHEDULED"
        }

        @Test
        fun `leaves an ordinary show SCHEDULED`() {
            scrape().first { it.title == "Freshlyground" }.status shouldBe "SCHEDULED"
        }
    }

    // The venue bolds the DJs it names in prose (#6074).
    @Test
    fun `keeps the bold the venue sets on a DJ's name`() {
        scrape().mapNotNull { it.description }.single { "**DJ Pasi**" in it } shouldContain
            "Auf dem Mainfloor spielt **DJ Pasi** den Schöne-Party-Mix"
    }

    @Test
    fun `strips the marked description to the plain one on every fixture, and changes no other field`() {
        FIXTURES.forEach { fixture ->
            val document = fixtureDocument("frannz/$fixture", baseUrl)
            val plain = FrannzOverviewPageScraper(clock, keepMarkup = false).scrape(document, baseUrl)
            val marked = scraper.scrape(document, baseUrl)
            marked.map { it.copy(description = stripMarkupOrNull(it.description)) } shouldBe plain
        }
    }

    @Nested
    inner class DescriptionCleaning {
        // Regression for the copilot.events Markdown that Frannz renders raw: a leading `-` list
        // bullet on the "Tickets im VVK …" line hid it from the strip, and inline `[label](url)`
        // link syntax leaked into the stored description.
        @Test
        fun `strips ticket promo lines (all phrasings), list bullets and inline markdown links`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">Markdown Blurb</h2>
                    <div class="event-day">10</div>
                    <div class="event-month">Dezember</div>
                    <div class="entry-content">
                        <div class="entry-content-wrap">
                            <div class="content">
                                <div class="sidebar"><span class="sidebar-val">Ort: Club</span></div>
                                -Tickets im VVK gibt es bei [<a href="https://www.eventim.de">eventim.de</a>](<a href="https://www.eventim.de">eventim.de</a>) -<br />
                                Tickets gibt es im VVK unter [<a href="https://shop.copilot.events">shop.copilot.events</a>](<a href="https://shop.copilot.events">shop.copilot.events</a>)<br />
                                Tickets im VVK gibt es hier: [<a href="https://shop.copilot.events">shop.copilot.events</a>](<a href="https://shop.copilot.events">shop.copilot.events</a>)<br />
                                - Einlass ab 19 Uhr<br />
                                Tickets für den 01.01. behalten ihre Gültigkeit.<br />
                                Mehr Infos auf [<a href="https://frannz.eu">frannz.eu</a>](<a href="https://frannz.eu">frannz.eu</a>).
                            </div>
                        </div>
                    </div>
                </article>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            // Both promo phrasings dropped (incl. their shop URLs); bullet stripped; link unwrapped to its label;
            // the genuine ticket-validity sentence is kept.
            event.description shouldBe
                "Einlass ab 19 Uhr\nTickets für den 01.01. behalten ihre Gültigkeit.\nMehr Infos auf frannz.eu."
            event.description shouldNotContain "im VVK gibt es"
            event.description shouldNotContain "gibt es im VVK"
            event.description shouldNotContain "eventim"
            event.description shouldNotContain "shop.copilot.events"
            event.description shouldNotContain "]("
            // Sidebar facts never leak into the blurb.
            event.description shouldNotContain "Ort: Club"
        }

        @Test
        fun `keeps a blank line in the body as a paragraph break (event 17145)`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">Point North</h2>
                    <div class="event-day">9</div>
                    <div class="event-month">Juni</div>
                    <div class="entry-content">
                        <div class="entry-content-wrap">
                            <div class="content">
                                <div class="sidebar"><span class="sidebar-val">Ort: Club</span></div>
                                Tickets im VVK bei [<a href="https://www.eventim.de">www.eventim.de</a>](<a href="https://www.eventim.de">www.eventim.de</a>)<br />
                                <br />
                                &nbsp;<br />
                                <br />
                                Seit Beginn ihrer Karriere machen Point North auf sich aufmerksam.<br />
                                <br />
                                Point North gründeten sich 2017 in Los Angeles.<br />
                                Sie touren 2027.
                            </div>
                        </div>
                    </div>
                </article>
                """.trimIndent()

            scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().description shouldBe
                "Seit Beginn ihrer Karriere machen Point North auf sich aufmerksam.\n\nPoint North gründeten sich 2017 in Los Angeles.\nSie touren 2027."
        }

        // Lines taken from the live page.
        private val emphasisHtml =
            """
            <article id="post-1" class="events event_typ-konzert">
                <h2 class="event-title">THE CORONAS</h2>
                <h4 class="event-utitle">**Germany Tour 2027**</h4>
                <div class="event-day">10</div>
                <div class="event-month">Dezember</div>
                <div class="entry-content">
                    <div class="entry-content-wrap">
                        <div class="content">
                            **THE CORONAS** kündigen Deutschlandtour an<br />
                            **_Unfortunately, I have some difficult news to share._**<br />
                            _Nach fünf Jahren schlagen_&nbsp;**_Maël &amp; Jonas_**&nbsp;_ein Kapitel auf: ihre_&nbsp;**_sechste Tour_**_._<br />
                            Ihr Album _Pull Like A Dog,_ erscheint 2026.<br />
                            Die Energie, die beim Singen entsteht**.**<br />
                            Für Schüler*innen und Hörer*innen, per utm_medium.<br />
                            __________________________________________________________________<br />
                            * **LINKS**
                        </div>
                    </div>
                </div>
            </article>
            """.trimIndent()

        // The CMS emphasis reached the subtitle and the description as literal markers, and the
        // bullet strip ate one `*` of a leading `**_…_**` (#2328).
        @Test
        fun `strips Markdown emphasis from the subtitle and the description, and keeps the gender star`() {
            val event = FrannzOverviewPageScraper(clock, keepMarkup = false).scrape(Jsoup.parse(emphasisHtml, baseUrl), baseUrl).single()

            event.subtitle shouldBe "Germany Tour 2027"
            event.description shouldBe
                listOf(
                    "THE CORONAS kündigen Deutschlandtour an",
                    "Unfortunately, I have some difficult news to share.",
                    // Jsoup hands the &nbsp; on as a plain space.
                    "Nach fünf Jahren schlagen Maël & Jonas ein Kapitel auf: ihre sechste Tour.",
                    "Ihr Album Pull Like A Dog, erscheint 2026.",
                    "Die Energie, die beim Singen entsteht.",
                    "Für Schüler*innen und Hörer*innen, per utm_medium.",
                    // The rule of underscores before it opens a paragraph.
                    "",
                    "LINKS"
                ).joinToString("\n")
        }

        // The venue's own emphasis stays where it reads back cleanly; a stray run goes (#6074).
        @Test
        fun `keeps the emphasis pairs that read back cleanly and drops the stray runs`() {
            val event = scraper.scrape(Jsoup.parse(emphasisHtml, baseUrl), baseUrl).single()

            event.subtitle shouldBe "Germany Tour 2027"
            event.description shouldBe
                listOf(
                    "**THE CORONAS** kündigen Deutschlandtour an",
                    "**_Unfortunately, I have some difficult news to share._**",
                    "_Nach fünf Jahren schlagen_ **_Maël & Jonas_** _ein Kapitel auf: ihre_ **_sechste Tour_**.",
                    "Ihr Album _Pull Like A Dog,_ erscheint 2026.",
                    "Die Energie, die beim Singen entsteht.",
                    "Für Schüler*innen und Hörer*innen, per utm_medium.",
                    // The rule of underscores before it opens a paragraph.
                    "",
                    "**LINKS**"
                ).joinToString("\n")
        }

        @Test
        fun `keeps the underscores of a handle and a link as text`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">Handle</h2>
                    <div class="event-day">10</div>
                    <div class="event-month">Dezember</div>
                    <div class="entry-content">
                        <div class="entry-content-wrap">
                            <div class="content">
                                Folgt @_h__c_ und **DJ Pasi**.<br />
                                Mehr auf [<a href="https://example.de/_x_">example.de/_x_</a>](<a href="https://example.de/_x_">example.de/_x_</a>) und _a **b_ c**
                            </div>
                        </div>
                    </div>
                </article>
                """.trimIndent()

            val description = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().description

            description shouldBe "Folgt @h__c und **DJ Pasi**.\nMehr auf example.de/x und a **b c**"
        }

        // The CMS writes a link list as headings, and the `#` reached the description (#2367).
        // Lines taken from the live page.
        @Test
        fun `strips a leading heading marker and keeps a hash that is text`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">D/TROIT</h2>
                    <div class="event-day">10</div>
                    <div class="event-month">Dezember</div>
                    <div class="entry-content">
                        <div class="entry-content-wrap">
                            <div class="content">
                                Platz #1 der iTunes-Charts.<br />
                                # Home : [<a href="https://dtroit.dk/">dtroit.dk</a>](<a href="https://dtroit.dk/">dtroit.dk</a>) <br />
                                # Facebook : [<a href="https://www.facebook.com/dtroitcph/">www.facebook.com</a>](<a href="https://www.facebook.com/dtroitcph/">www.facebook.com</a>) <br />
                                VIDEOS: <br />
                                ### D/troit - Roll With The Punches (Official Music Video) <br />
                                #1 on the iTunes Top Alternative Albums Chart
                            </div>
                        </div>
                    </div>
                </article>
                """.trimIndent()

            scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().description shouldBe
                listOf(
                    "Platz #1 der iTunes-Charts.",
                    "Home : dtroit.dk",
                    "Facebook : www.facebook.com",
                    "VIDEOS:",
                    "D/troit - Roll With The Punches (Official Music Video)",
                    "#1 on the iTunes Top Alternative Albums Chart"
                ).joinToString("\n")
        }

        @Test
        fun `strips single-underscore emphasis from the subtitle`() {
            val html =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">Soffie</h2>
                    <h4 class="event-utitle">_Präsentiert von eskapaden booking &amp; Rausgegangen_</h4>
                    <div class="event-day">10</div>
                    <div class="event-month">Dezember</div>
                </article>
                """.trimIndent()

            scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single().subtitle shouldBe
                "Präsentiert von eskapaden booking & Rausgegangen"
        }
    }

    @Nested
    inner class EventimTicketLine {
        private val eventimPage = "https://www.eventim.de/noapp/event/lime-garden-frannz-club-21348630/"

        private fun article(promoLine: String) =
            """
            <article id="post-1" class="events event_typ-konzert">
                <h2 class="event-title">Lime Garden</h2>
                <div class="event-day">10</div>
                <div class="event-month">Dezember</div>
                <div class="entry-content">
                    <div class="entry-content-wrap">
                        <div class="content">
                            <div class="sidebar"><span class="sidebar-val">Ort: Club</span></div>
                            $promoLine<br />
                            Die große neue Hoffnung des britischen Indie.
                        </div>
                    </div>
                </div>
            </article>
            """.trimIndent()

        // A show sold through Eventim has no copilot anchor; the promo line is where the link is (#1496).
        @Test
        fun `reads the event's Eventim page from the promo line's anchor`() {
            val event =
                scraper
                    .scrape(
                        Jsoup.parse(
                            article("""-Tickets im VVK gibt es bei [<a href="$eventimPage">www.eventim.de</a>](<a href="$eventimPage">www.eventim.de</a>) -"""),
                            baseUrl
                        ),
                        baseUrl
                    ).single()

            event.ticketUrl shouldBe eventimPage
            // Read, then still dropped from the description.
            event.description shouldBe "Die große neue Hoffnung des britischen Indie."
        }

        @Test
        fun `falls back to the seller's front page when the line only spells the host`() {
            val event =
                scraper
                    .scrape(Jsoup.parse(article("-Tickets im VVK gibt es bei [www.eventim.de](www.eventim.de) -"), baseUrl), baseUrl)
                    .single()

            event.ticketUrl shouldBe "https://www.eventim.de/"
            event.description shouldBe "Die große neue Hoffnung des britischen Indie."
        }

        @Test
        fun `leaves the link empty when the promo line names no seller`() {
            val event =
                scraper
                    .scrape(Jsoup.parse(article("Tickets im VVK gibt es bei"), baseUrl), baseUrl)
                    .single()

            event.ticketUrl.shouldBeNull()
        }

        // Captured from frannz.eu on 2026-10-14: The Delines, sold through Greyzone, with no
        // copilot or Eventim anchor anywhere in the article (#3281).
        @Test
        fun `reads any seller's anchor from the promo line, not only Eventim`() {
            val event = scraper.scrape(fixtureDocument("frannz/frannz-greyzone-promo-line.html", baseUrl), baseUrl).single()

            event.title shouldBe "THE DELINES"
            event.ticketUrl shouldBe "https://www.greyzone-tickets.de/produkte/1240"
            event.description!! shouldNotContain "Tickets im VVK"
        }

        // The SingAlong nights on frannz.eu on 2026-12-10, in both of their wordings (#6369).
        @ParameterizedTest
        @ValueSource(strings = ["Tickets und Informationen zu dem Event gibt es bei", "Tickets und Infos gibt es bei"])
        fun `reads the seller's anchor from a Tickets und Info line and drops the line`(opening: String) {
            val singAlong = "https://bezahlung.singalong.de/bezahlung/755"
            val event =
                scraper
                    .scrape(
                        Jsoup.parse(
                            article("""$opening [<a href="$singAlong">bezahlung.singalong.de</a>](<a href="$singAlong">bezahlung.singalong.de</a>)"""),
                            baseUrl
                        ),
                        baseUrl
                    ).single()

            event.ticketUrl shouldBe singAlong
            event.description shouldBe "Die große neue Hoffnung des britischen Indie."
        }

        // David J on frannz.eu on 2026-12-16, the Facebook redirect's tracking query cut (#6684).
        @Test
        fun `reads the first anchor from an English Tickets on sale via line and drops the line`() {
            val dice = "https://link.dice.fm/b68c18025d5a"
            val facebook = "https://l.facebook.com/l.php?u=https%3A%2F%2Flink.dice.fm%2Fb68c18025d5a"
            val line = """Tickets on sale from 16.07 via DICE: [<a href="$dice">link.dice.fm</a>](<a href="$facebook">l.facebook.com</a>[0]=AUDB5Ek)"""
            val event = scraper.scrape(Jsoup.parse(article(line), baseUrl), baseUrl).single()

            event.ticketUrl shouldBe dice
            event.description shouldBe "Die große neue Hoffnung des britischen Indie."
        }

        @ParameterizedTest
        @ValueSource(strings = ["Tickets available via DICE: link.dice.fm", "Tickets on sale now via Eventim: eventim.de"])
        fun `drops an English Tickets via line in its other wordings`(line: String) {
            val event = scraper.scrape(Jsoup.parse(article(line), baseUrl), baseUrl).single()

            event.description shouldBe "Die große neue Hoffnung des britischen Indie."
        }

        @Test
        fun `keeps an English Tickets sentence that names no seller`() {
            val line = "Tickets available at the door: 20 €, via the side entrance"
            val event = scraper.scrape(Jsoup.parse(article(line), baseUrl), baseUrl).single()

            event.description!! shouldContain line
        }

        @Test
        fun `keeps a Tickets line that says the old date's tickets stay valid`() {
            val event =
                scraper
                    .scrape(Jsoup.parse(article("Tickets für den 01.01. behalten ihre Gültigkeit und Infos gibt es bei uns."), baseUrl), baseUrl)
                    .single()

            event.ticketUrl.shouldBeNull()
            event.description!! shouldContain "Tickets für den 01.01. behalten ihre Gültigkeit"
        }

        @Test
        fun `leaves the link empty when the line only spells a host other than Eventim`() {
            val event =
                scraper
                    .scrape(
                        Jsoup.parse(article("-Tickets im VVK gibt es bei [www.greyzone-tickets.de](www.greyzone-tickets.de) -"), baseUrl),
                        baseUrl
                    ).single()

            event.ticketUrl.shouldBeNull()
        }

        // A bare `www.…` href resolves against frannz.eu, a page on the venue's own site.
        @Test
        fun `ignores a promo-line anchor without a scheme`() {
            val event =
                scraper
                    .scrape(
                        Jsoup.parse(article("""Tickets im VVK gibt es bei <a href="www.deinetickets.de">www.deinetickets.de</a>"""), baseUrl),
                        baseUrl
                    ).single()

            event.ticketUrl.shouldBeNull()
        }

        // Captured from frannz.eu on 2026-10-14: a Schöne Party night that labels its own shop.
        @Test
        fun `reads the seller's anchor from a Tickets online line and keeps the line`() {
            val event = scraper.scrape(fixtureDocument("frannz/frannz-tickets-online-line.html", baseUrl), baseUrl).single()

            event.title shouldBe "Die Schöne Party"
            event.ticketUrl shouldBe "https://tickets.schoeneparty.de/20261031/"
            event.description!! shouldContain "Tickets online: tickets.schoeneparty.de"
            event.description shouldContain "Tickets vor Ort: Abendkasse 16 €"
        }

        @Test
        fun `reads the seller's anchor from a Tickets line and keeps the presale date`() {
            val event = scrape().first { it.title == "WIDOWSPEAK" }

            event.ticketUrl shouldBe "https://www.greyzone-tickets.de/produkte/1278"
            event.description!! shouldContain "Tickets: www.greyzone-tickets.de (presale Starts on 15.04.)"
        }

        @Test
        fun `reads no anchor from a Tickets line with another label`() {
            val event =
                scraper
                    .scrape(
                        Jsoup.parse(article("""Tickets vor Ort: <a href="https://example.com/abendkasse">Abendkasse</a>"""), baseUrl),
                        baseUrl
                    ).single()

            event.ticketUrl.shouldBeNull()
        }

        @Test
        fun `reads no anchor from a line other than the promo line`() {
            val html =
                article("Tickets im VVK gibt es in Kürze").replace(
                    "Die große neue Hoffnung des britischen Indie.",
                    """Mehr auf <a href="https://limegarden.band/">limegarden.band</a>"""
                )

            scraper
                .scrape(Jsoup.parse(html, baseUrl), baseUrl)
                .single()
                .ticketUrl
                .shouldBeNull()
        }
    }

    @Nested
    inner class DateYearRollover {
        @Test
        fun `assigns next year when the month-day has already passed`() {
            // Clock in July 2026; a "Januar" date rolls forward to January 2027.
            val minimalHtml =
                """
                <article id="post-1" class="events event_typ-konzert">
                    <h2 class="event-title">Rollover Test</h2>
                    <div class="event-day">10</div>
                    <div class="event-month">Januar</div>
                </article>
                """.trimIndent()

            val events = scraper.scrape(Jsoup.parse(minimalHtml, baseUrl), baseUrl)

            events shouldHaveSize 1
            events.first().eventDate shouldBe LocalDate.of(2027, 1, 10)
        }

        @Test
        fun `keeps the current year when the month-day is still ahead`() {
            val minimalHtml =
                """
                <article id="post-2" class="events event_typ-konzert">
                    <h2 class="event-title">Future Test</h2>
                    <div class="event-day">05</div>
                    <div class="event-month">Dezember</div>
                </article>
                """.trimIndent()

            val events = scraper.scrape(Jsoup.parse(minimalHtml, baseUrl), baseUrl)

            events shouldHaveSize 1
            events.first().eventDate shouldBe LocalDate.of(2026, 12, 5)
        }

        private fun nightOn(weekday: String) =
            scraper.scrape(
                Jsoup.parse(
                    """
                    <article id="post-9988" class="events event_typ-konzert">
                        <h2 class="event-title">D/TROIT</h2>
                        <div class="event-dayname">$weekday</div>
                        <div class="event-day">08</div>
                        <div class="event-month">Oktober</div>
                    </article>
                    """.trimIndent(),
                    baseUrl
                ),
                baseUrl
            )

        @Test
        fun `takes the year whose weekday matches, for a night more than a year ahead`() {
            // 8 October is a Thursday in 2026 and a Friday in 2027.
            nightOn("Freitag").single().eventDate shouldBe LocalDate.of(2027, 10, 8)
        }

        @Test
        fun `keeps the current year when its weekday matches`() {
            nightOn("Donnerstag").single().eventDate shouldBe LocalDate.of(2026, 10, 8)
        }

        @Test
        fun `falls back to the next occurrence when no year matches the weekday`() {
            nightOn("Montag").single().eventDate shouldBe LocalDate.of(2026, 10, 8)
        }
    }

    @Test
    fun `skips an article without a parseable date`() {
        val minimalHtml =
            """
            <article id="post-3" class="events event_typ-konzert">
                <h2 class="event-title">No Date</h2>
            </article>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(minimalHtml, baseUrl), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `returns empty list for a page without events`() {
        val emptyHtml = "<html><body><main id='main'></main></body></html>"

        scraper.scrape(Jsoup.parse(emptyHtml, baseUrl), baseUrl).shouldBeEmpty()
    }

    /**
     * The party nights of the homepage on 2026-11-19, the night each subtitle shape was first
     * seen (#5299). The swing classes and all but one swing night are cut from the snapshot.
     */
    @Nested
    inner class PartyDjs {
        private val partyClock =
            Clock.fixed(
                ZonedDateTime.of(2026, 11, 19, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()
            )
        private val parties by lazy {
            FrannzOverviewPageScraper(clock = partyClock).scrape(fixtureDocument("frannz/frannz-party-djs.html", baseUrl), baseUrl)
        }

        private fun djsOn(date: LocalDate) = parties.single { it.eventDate == date && it.eventType == "PARTY" }.artists

        private fun dj(
            name: String,
            stage: String? = null
        ) = ScrapedArtist(name = name, role = ArtistRole.DJ, stage = stage)

        @Test
        fun `reads the DJs after An den Decks, without the style note or the crew between dashes`() {
            djsOn(LocalDate.of(2026, 11, 20)) shouldContainExactly listOf(dj("Sony Straight"), dj("Marc Hype"))
        }

        // Event 21892.
        @Test
        fun `an unnamed DJ TBA after An den Decks bills nobody`() {
            frannzPartyDjs(
                listOf("🎧 An den Decks: DJs Björn & Wilco (Post-Punk Special // Lounge) & DJ TBA (Indie, Pop & Rock // Main)")
            ) shouldContainExactly listOf(dj("Björn"), dj("Wilco"))
        }

        @Test
        fun `drops the plural DJs label over the names`() {
            djsOn(LocalDate.of(2026, 12, 11)) shouldContainExactly listOf(dj("BImmel"), dj("Bammel"))
        }

        @Test
        fun `reads the DJs after a floor's mit, each on its floor`() {
            djsOn(LocalDate.of(2026, 11, 27)) shouldContainExactly
                listOf(
                    dj("DJ Mig", "Mainfloor"),
                    dj("DJ Stan", "Mainfloor"),
                    dj("Danny D.", "Loungefloor"),
                    dj("Final Serg", "Salon")
                )
        }

        // `DJ Hey, my Commander` keeps its comma: a lower-case word follows it. `tba` is no act.
        @Test
        fun `reads the DJs before a floor's style note, and keeps a name with a comma whole`() {
            djsOn(LocalDate.of(2026, 12, 4)) shouldContainExactly
                listOf(
                    dj("DJ Hey, my Commander", "Mainfloor"),
                    dj("RadioRadau", "Radaufloor"),
                    dj("DJ Spy", "Radaufloor")
                )
            djsOn(LocalDate.of(2027, 1, 8)) shouldContainExactly
                listOf(
                    dj("DJ Hey, my Commander", "Mainfloor"),
                    dj("RadioRadau", "Radaufloor"),
                    dj("Estelle van der Rhone", "Salon")
                )
        }

        // `Salon: Pop Non-Stop` names a theme: no `mit`, and no style note to stand before.
        @Test
        fun `a floor that names only its theme bills nobody`() {
            djsOn(LocalDate.of(2027, 1, 29)) shouldContainExactly
                listOf(
                    dj("Wilco", "Loungefloor"),
                    dj("Björn", "Loungefloor"),
                    dj("Stan", "Mainfloor"),
                    dj("Mig", "Mainfloor")
                )
        }

        @Test
        fun `reads bare DJ tokens, one word and a jr`() {
            djsOn(LocalDate.of(2026, 12, 31)) shouldContainExactly listOf(dj("DJ Tyx"), dj("DJ D.Light"), dj("DJ Eric jr."))
        }

        // The band of the concert that night stands before `feat`, and is no DJ of the after-show.
        @Test
        fun `reads the DJs after feat, without their origin notes`() {
            djsOn(LocalDate.of(2027, 1, 22)) shouldContainExactly listOf(dj("JULIAN TSF"), dj("PSYCHO JONES"))
        }

        @Test
        fun `a party whose subtitle and description name no DJ bills nobody`() {
            listOf("Red RHYTHM – Swing Dance Night", "„Flashbacks mit Liebe“").forEach { title ->
                parties.single { it.title == title }.artists.shouldBeEmpty()
            }
        }

        // Event 14661: the subtitle bills nobody, and the description lists one DJ per floor.
        @Test
        fun `reads a description's floor list when the subtitle bills nobody`() {
            parties.single { it.title == "Millennial Mixtape" }.artists shouldContainExactly
                listOf(dj("Danny D", "Mainfloor"), dj("DJ Danetic", "Loungefloor"), dj("Sony Straight", "Salon"))
        }

        @Test
        fun `reads a DJ a description names in prose when the subtitle bills nobody`() {
            parties.single { it.title == "Die Schöne Party" }.artists shouldContainExactly listOf(dj("Tyx"))
        }

        // Event 15449, as the page wrote it on 2026-11-26.
        @Test
        fun `reads the DJs a description names in prose, without the DJ label`() {
            val lines =
                listOf(
                    "Eine Party auf der Leinwand, eine auf drei Floors – am 5. Dezember gibt es bei der Schönen Party erst einmal Kino.",
                    "Währenddessen wird auf den anderen Floors bereits getanzt: DJ Sony Straight übernimmt den Mainfloor mit dem Schöne-Party-Mix, " +
                        "DJ Lamboo reist in der Lounge durch die 90er. Nach dem Film macht DJ Jupp den Salon zur dritten Tanzfläche.",
                    "Salon: Hier knallt's heute richtig mit 2000s TECHNO CLASSICS und mehr"
                )

            frannzDescriptionDjs(lines) shouldContainExactly listOf(dj("Sony Straight"), dj("Lamboo"), dj("Jupp"))
        }

        // Event 18765, as the page wrote it on 2026-12-31.
        @Test
        fun `keeps an of between two capitalised words in a prose DJ's name`() {
            frannzDescriptionDjs(listOf("Und im Salon lässt DJ Cup of Jazz mit Electro Swing")) shouldContainExactly listOf(dj("Cup of Jazz"))
        }

        @Test
        fun `an of with no capitalised word after it is not part of a prose DJ's name`() {
            frannzDescriptionDjs(listOf("DJ Lamboo of course reist durch die 90er")) shouldContainExactly listOf(dj("Lamboo"))
        }

        @Test
        fun `a description with only DJ plurals and lower-case cues bills nobody`() {
            frannzDescriptionDjs(listOf("Mit wöchentlich wechselnden Live Swing Bands und/oder DJ´s.", "(Dj Reaf)", "° Top Dj`s✨")).shouldBeEmpty()
        }
    }

    private companion object {
        val FIXTURES =
            listOf(
                "frannz-overview.html",
                "frannz-closure-notice.html",
                "frannz-greyzone-promo-line.html",
                "frannz-party-djs.html",
                "frannz-tickets-online-line.html"
            )
    }
}
