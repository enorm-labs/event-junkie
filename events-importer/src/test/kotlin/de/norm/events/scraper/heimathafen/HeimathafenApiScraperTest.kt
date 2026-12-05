package de.norm.events.scraper.heimathafen

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.descriptionTextOf
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.splitBilingualDescription
import de.norm.events.scraper.wpRendered
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Unit tests for [HeimathafenApiScraper].
 *
 * Uses a real page of the venue's WP REST response, pinned to a fixed clock (the capture date) so
 * the past-performance cut-off is deterministic. The fixture is what proves the central behaviour:
 * the archive is dominated by past posts, one post expands into many dated performances, and the
 * venue's own taxonomy slug types the event. Statuses absent from the upcoming slice
 * (`ausverkauft`, `entfallt`, `verlegt`) are covered by small hand-built payloads.
 */
class HeimathafenApiScraperTest {
    /** Pinned to the fixture's capture date so "upcoming" is stable. */
    private val clock: Clock = Clock.fixed(Instant.parse("2026-08-01T09:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val scraper = HeimathafenApiScraper(clock)
    private lateinit var page: HeimathafenApiScraper.HeimathafenPage

    @BeforeEach
    fun setUp() {
        page = scraper.scrape(fixtureText("heimathafen/heimathafen-events-page1.json"))
    }

    private fun event(sourceIdSuffix: String): ScrapedEvent = page.events.first { it.sourceId == "heimathafen:$sourceIdSuffix" }

    /** Wraps [performance] into a minimal one-post payload, so a status can be tested in isolation. */
    private fun payloadWith(performance: String): String =
        """
        [{"id":99,"link":"https://heimathafen-neukoelln.de/events/x/","title":{"rendered":"TEST"},
          "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-musik"],
          "featured_images":{},"acf":{"event_performances":[$performance]}}]
        """.trimIndent()

    /** Wraps a title and an `event_cast` into a minimal one-post payload with one performance. */
    private fun payloadWithCast(
        title: String,
        cast: String
    ): String =
        """
        [{"id":98,"link":"https://heimathafen-neukoelln.de/events/y/","title":{"rendered":"$title"},
          "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-musik"],
          "featured_images":{},"acf":{"event_cast":"$cast",
          "event_performances":[{"performance_date_time":"11/02/2026 8:00 p.m."}]}}]
        """.trimIndent()

    // The venue names each act as the lead <strong> of its own paragraph, which is what decides a
    // comma no rule over the title can safely cut (#1789).
    @Test
    fun `bills the acts the cast names when the title names them too`() {
        val cast =
            "<p><strong>Jamie Baum Quartet</strong><br />Jamie Baum: flutes</p>" +
                "<p><strong>Anke Helfrich Trio</strong><br />Anke Helfrich: piano</p>" +
                "<p><strong>Judith Owen Septett</strong><br />Judith Owen: vocals</p>"
        val events = scraper.scrape(payloadWithCast("JAMIE BAUM QUARTET, ANKE HELFRICH TRIO &amp; JUDITH OWEN SEPTETT", cast)).events

        events.single().artists.map { it.name } shouldContainExactly
            listOf("Jamie Baum Quartet", "Anke Helfrich Trio", "Judith Owen Septett")
    }

    // The same field carries a theatre bill's section labels, which name nobody the title bills.
    @Test
    fun `ignores a cast whose leads the title does not name`() {
        val cast =
            "<p><strong>Die Rixdorfer Perlen sind</strong><br />Mieze, Marianne, Jule</p>" +
                "<p><strong>In weiteren Rollen</strong><br />Inka Löwendorf</p>"
        val events = scraper.scrape(payloadWithCast("DIE RIXDORFER PERLEN", cast)).events

        events.single().artists.map { it.name } shouldContainExactly listOf("DIE RIXDORFER PERLEN")
    }

    // One lead corroborates nothing the title does not already say.
    @Test
    fun `ignores a cast naming a single act`() {
        val events = scraper.scrape(payloadWithCast("KAE TEMPEST", "<p><strong>Kae Tempest</strong><br />vocals</p>")).events

        events.single().artists.map { it.name } shouldContainExactly listOf("KAE TEMPEST")
    }

    // A klassix concert format, billed under its own name; only the prose names the performer (#2416).
    @Test
    fun `bills no act for a concert format billed under its own name`() {
        val events = scraper.scrape(payloadWithCast("AUF TAKT! DAS PODCAST-KONZERT", "")).events

        events.single().eventType shouldBe "CONCERT"
        events.single().artists.shouldBeEmpty()
    }

    // A recurring youth performance evening filed under `musik`; the cast is empty and no performer is named (#4333).
    @Test
    fun `bills no act for a performance evening billed under its own name`() {
        val events = scraper.scrape(payloadWithCast("SPOT ON! THE SHOW", "")).events

        events.single().eventType shouldBe "CONCERT"
        events.single().artists.shouldBeEmpty()
    }

    // The `tacheles` strand mixes talks with community meetings; only a talk tag makes a reading (#2992).
    @Test
    fun `types a talk in the tacheles strand as a reading by its tag`() {
        fun typeOf(
            title: String,
            classes: String
        ): String? =
            scraper
                .scrape(
                    """
                    [{"id":97,"link":"https://heimathafen-neukoelln.de/events/z/","title":{"rendered":"$title"},
                      "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":[$classes],
                      "featured_images":{},"acf":{"event_performances":[{"performance_date_time":"11/03/2026 8:00 p.m."}]}}]
                    """.trimIndent()
                ).events
                .single()
                .eventType

        typeOf("POLITIK MIT ANNE WILL", "\"events_cat-tacheles\",\"events_tag-live-podcast\"") shouldBe "READING"
        typeOf("CAN DÜNDAR", "\"events_cat-tacheles\",\"events_tag-lesung\"") shouldBe "READING"
        typeOf("NEUKÖLLNER KIEZVERSAMMLUNG", "\"events_cat-tacheles\",\"events_tag-kiezversammlung\"") shouldBe "OTHER"
    }

    /** The one post of a minimal payload, carrying the [classes] in the order given. */
    private fun postWithClasses(
        title: String,
        classes: List<String>
    ): ScrapedEvent =
        scraper
            .scrape(
                """
                [{"id":96,"link":"https://heimathafen-neukoelln.de/events/y/","title":{"rendered":"$title"},
                  "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":[${classes.joinToString(",") { "\"$it\"" }}],
                  "featured_images":{},"acf":{"event_performances":[{"performance_date_time":"11/03/2026 8:00 p.m."}]}}]
                """.trimIndent()
            ).events
            .single()

    // The API lists a post's classes in a different order between requests (#4085).
    @Test
    fun `types a post with several categories the same whatever their order`() {
        fun typesInBothOrders(
            title: String,
            vararg categories: String
        ): Set<String?> {
            val classes = categories.map { "events_cat-$it" }
            return setOf(postWithClasses(title, classes).eventType, postWithClasses(title, classes.reversed()).eventType)
        }

        typesInBothOrders("TOXISCHE POMMES", "amusemang", "tacheles") shouldBe setOf("SHOW")
        typesInBothOrders("DIE MÜSSIGGANGSTER", "kiezklub", "theater", "eigenproduktionen") shouldBe setOf("SHOW")
        typesInBothOrders("HIP HOP LEBT", "musik", "amusemang") shouldBe setOf("SHOW")
        typesInBothOrders("LESEBÜHNE", "literatur", "tacheles") shouldBe setOf("READING")
        typesInBothOrders("FOO FIGHTERS", "musik", "tacheles") shouldBe setOf("CONCERT")
        typesInBothOrders("FOO FIGHTERS", "musik", "unbekannt") shouldBe setOf("CONCERT")
    }

    @Test
    fun `joins the same genre tags into the same string whatever their order`() {
        val tags = listOf("events_cat-musik", "events_tag-indie-folk", "events_tag-art-pop", "events_tag-konzert")

        postWithClasses("SOMEONE", tags).genre shouldBe "art pop, indie folk"
        postWithClasses("SOMEONE", tags.reversed()).genre shouldBe "art pop, indie folk"
    }

    // A crowd sing-along whose first category is `musik`; the karaoke tag makes it a party, which bills no act (#2788).
    @Test
    fun `types a karaoke post as a party and bills no act whatever its category`() {
        val singAlong = scraper.scrape(fixtureText("heimathafen/heimathafen-events-page5.json")).events.filter { it.title == "SING DELA SING" }

        singAlong.shouldNotBeEmpty()
        singAlong.forEach {
            it.eventType shouldBe "PARTY"
            it.artists.shouldBeEmpty()
            it.genre shouldBe "karaoke"
        }
    }

    @Test
    fun `reports the page's post count so the caller can page`() {
        page.postCount shouldBe 100
    }

    @Test
    fun `keeps only upcoming performances out of the archive page`() {
        // The page holds 100 posts spanning years of archive; only these performances are still to come.
        page.events shouldHaveSize 67
        page.events.none { it.eventDate.isBefore(LocalDate.of(2026, 8, 1)) } shouldBe true
    }

    // The venue bolds names, publishers and labels (#5983).
    @Test
    fun `keeps the bold of a post's content`() {
        val emcke = event("30893-2026-12-03-2000")
        emcke.description.shouldNotBeNull() shouldContain "**Carolin Emcke**"
        emcke.description shouldContain "**S. Fischer Verlag**"
    }

    // The artist rules read the plain copy, so every post of both pages reads the words it read before #5983.
    @Test
    fun `strips the bold to the plain text the readers read before`() {
        val contents =
            listOf("heimathafen-events-page1.json", "heimathafen-events-page5.json")
                .flatMap { file ->
                    SCRAPER_JSON.readTree(fixtureText("heimathafen/$file")).mapNotNull { it.wpRendered("content") }
                }.map {
                    Jsoup
                        .parseBodyFragment(it)
                        .apply { select("button.read-link").remove() }
                        .body()
                        .html()
                }
        contents.mapNotNull { descriptionTextOf(it, keepMarkup = true) }.count { "**" in it } shouldBeGreaterThan 50
        contents.forEach { html -> stripMarkupOrNull(descriptionTextOf(html, keepMarkup = true)) shouldBe descriptionTextOf(html) }
    }

    // A language heading the venue sets in italic still cuts the description in two (event 30242).
    @Test
    fun `cuts the description at a language heading set in italic`() {
        val content =
            "<p><strong>Hinweis:</strong> Die Veranstaltung findet auf Englisch statt. Wir freuen uns auf einen Abend mit ihr.</p>" +
                "<p><em>ENG</em></p>" +
                "<p><strong>Note:</strong> The event will be held in English. We look forward to an evening with her.</p>"
        val event =
            scraper
                .scrape(
                    """
                    [{"id":96,"link":"https://heimathafen-neukoelln.de/events/w/","title":{"rendered":"GESPRÄCH"},
                      "excerpt":{"rendered":""},"content":{"rendered":"$content"},"class_list":["events_cat-literatur"],
                      "featured_images":{},"acf":{"event_performances":[{"performance_date_time":"11/04/2026 8:00 p.m."}]}}]
                    """.trimIndent()
                ).events
                .single()

        val split = splitBilingualDescription(event.description).shouldNotBeNull()
        split.original shouldStartWith "**Hinweis:**"
        split.alt shouldStartWith "**Note:**"
    }

    // The read-more plugin hides the English half behind a button whose label opened the English text (event 10849).
    @Test
    fun `drops the read-more button before the hidden English half`() {
        val content =
            "<p>Der Chor singt Werke von Künstler*innen in eigenen drei- und vierstimmigen Arrangements, ganz ohne Noten. " +
                "Freut euch auf einen Support Act, den wir euch noch nicht verraten!</p>" +
                "<p><strong>ENGLISH Version:</strong></p>" +
                "<div class='rmwr-wrapper'><button type='button' class='read-link'><span class='rmwr-text'>Mehr anzeigen</span></button>" +
                "<div class='read_div' style='display: none;'>We sing songs in our own three- and four-part arrangements, all without sheet music. " +
                "And look forward to a surprise act joining us as our special guest for the evening!</div></div>"
        val event =
            scraper
                .scrape(
                    """
                    [{"id":95,"link":"https://heimathafen-neukoelln.de/events/z/","title":{"rendered":"CHOR"},
                      "excerpt":{"rendered":""},"content":{"rendered":"$content"},"class_list":["events_cat-musik"],
                      "featured_images":{},"acf":{"event_performances":[{"performance_date_time":"11/04/2026 8:00 p.m."}]}}]
                    """.trimIndent()
                ).events
                .single()

        val description = event.description.shouldNotBeNull()
        description shouldNotContain "Mehr anzeigen"
        splitBilingualDescription(description).shouldNotBeNull().alt shouldStartWith "We sing songs"
    }

    @Test
    fun `parses every field of a performance`() {
        val seyda = event("30756-2026-09-02-1930")
        seyda.title shouldBe "ŞEYDA KURT & MARIA POPOV"
        seyda.subtitle shouldBe "»Zeit der Monster« Buchpremiere"
        // events_cat-literatur → a reading, not a concert.
        seyda.eventType shouldBe "READING"
        seyda.eventDate shouldBe LocalDate.of(2026, 9, 2)
        seyda.startTime shouldBe LocalTime.of(19, 30)
        // "Einlass ca. 18:30 Uhr" — the venue writes the qualifier three different ways.
        seyda.doorsTime shouldBe LocalTime.of(18, 30)
        seyda.status shouldBe "SCHEDULED"
        seyda.soldOut shouldBe false
        seyda.sourceUrl shouldBe "https://heimathafen-neukoelln.de/events/seyda-kurt-und-maria-popov/"
        seyda.ticketUrl.shouldNotBeNull() shouldStartWith "https://heimathafen-neukoelln.reservix.de/"
        seyda.imageUrl.shouldNotBeNull() shouldStartWith "https://heimathafen-neukoelln.de/wp-content/uploads/"
        // Each paragraph of the post's content is a line of its own (#4778).
        seyda.description
            .shouldNotBeNull()
            .lines()
            .first() shouldStartWith "Endlich erscheint der erste Roman"
        seyda.description.lines().size shouldBeGreaterThan 1
        seyda.pricePresale shouldBe BigDecimal("18.00")
    }

    @Test
    fun `keeps every price tier in the note, not just the two mapped columns`() {
        val seyda = event("30756-2026-09-02-1930")
        seyda.priceNote.shouldNotBeNull() shouldContain "ZUGABE TICKET"
        seyda.priceNote.shouldNotBeNull() shouldContain "Tickets: 18,00 €"
    }

    @Test
    fun `never reads a social concession as the box-office price`() {
        // DIE KLIMA-MONOLOGE prices five tiers: Regulär 20,00 €, Ermäßigt 14,50 €, "Mit Berlin-Pass
        // (Abendkasse)" 3,00 €, "Für Geflüchtete (Abendkasse)" 0,00 €, ZUGABE TICKET 25,00 €.
        // Matching "Abendkasse" anywhere in the label would store €3 as the door price — and the €0
        // tier would mark the whole event free.
        val json =
            """
            [{"id":9,"link":"https://heimathafen-neukoelln.de/events/k/","title":{"rendered":"DIE KLIMA-MONOLOGE"},
              "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-theater"],"featured_images":{},
              "acf":{"event_prices":[
                 {"event_prices_label":"Regulär","event_prices_price":"20,00 €"},
                 {"event_prices_label":"Ermäßigt","event_prices_price":"14,50 €"},
                 {"event_prices_label":"Mit Berlin-Pass (Abendkasse)","event_prices_price":"3,00 €"},
                 {"event_prices_label":"Für Geflüchtete (Abendkasse)","event_prices_price":"0,00 €"},
                 {"event_prices_label":"ZUGABE TICKET (unser Support Ticket)","event_prices_price":"25,00 €"}],
                 "event_performances":[{"performance_date_time":"11/27/2026 8:00 p.m.","performance_status":"default"}]}}]
            """.trimIndent()
        val event = scraper.scrape(json).events.single()
        event.pricePresale shouldBe BigDecimal("20.00")
        event.priceBoxOffice.shouldBeNull()
        event.free shouldBe false
        // Every tier is still recoverable from the note.
        event.priceNote.shouldNotBeNull() shouldContain "Mit Berlin-Pass (Abendkasse): 3,00 €"
    }

    @Test
    fun `reads a general Abendkasse label as the box-office price`() {
        val json =
            """
            [{"id":10,"link":"https://heimathafen-neukoelln.de/events/a/","title":{"rendered":"BAND"},
              "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-musik"],"featured_images":{},
              "acf":{"event_prices":[
                 {"event_prices_label":"Vorverkauf","event_prices_price":"18,00 €"},
                 {"event_prices_label":"Abendkasse","event_prices_price":"22,00 €"}],
                 "event_performances":[{"performance_date_time":"11/27/2026 8:00 p.m.","performance_status":"default"}]}}]
            """.trimIndent()
        val event = scraper.scrape(json).events.single()
        event.pricePresale shouldBe BigDecimal("18.00")
        event.priceBoxOffice shouldBe BigDecimal("22.00")
    }

    @Test
    fun `expands one post's run into a dated event per performance`() {
        val run = page.events.filter { it.sourceId.startsWith("heimathafen:30674-") }
        run shouldHaveSize 9
        run.map { it.sourceId }.distinct() shouldHaveSize 9
        run.map { it.title }.distinct() shouldHaveSize 1
    }

    @Test
    fun `keeps two performances on the same day apart by their start time`() {
        // A run that plays twice on one date would collapse onto one row under a date-only key.
        val sameDay = page.events.groupBy { it.sourceId.substringBeforeLast('-') }.filterValues { it.size > 1 }
        sameDay.values
            .flatten()
            .map { it.sourceId }
            .distinct() shouldHaveSize sameDay.values.sumOf { it.size }
    }

    @Test
    fun `types a music post as a concert and derives its headliner`() {
        val concerts = page.events.filter { it.eventType == "CONCERT" }
        concerts.isNotEmpty() shouldBe true
        concerts.all { it.artists.isNotEmpty() } shouldBe true
    }

    @Test
    fun `types a theatre post as a show and derives no artists from its title`() {
        val show = event("30152-2026-09-03-1900")
        show.eventType shouldBe "SHOW"
        show.doorsTime shouldBe LocalTime.of(18, 45)
        show.artists.shouldBeEmpty()
    }

    @Test
    fun `reads a single-digit doors hour and a doubled qualifier`() {
        fun doorsOf(note: String) =
            scraper
                .scrape(payloadWith("""{"performance_date_time":"11/27/2026 8:00 p.m.","performance_description":"$note"}"""))
                .events
                .single()
                .doorsTime

        // The old HH:mm parse dropped a one-digit hour.
        doorsOf("Einlass ab 9:00 Uhr") shouldBe LocalTime.of(9, 0)
        doorsOf("Einlass ab ca. 18:45 (Studio)") shouldBe LocalTime.of(18, 45)
    }

    @Test
    fun `reads the room out of the doors note and nothing else in brackets`() {
        fun roomOf(note: String) =
            scraper
                .scrape(payloadWith("""{"performance_date_time":"11/27/2026 8:00 p.m.","performance_description":"$note"}"""))
                .events
                .single()
                .room

        roomOf("Einlass ab 19:00 Uhr (Saal)") shouldBe "Saal"
        roomOf("Kein Nacheinlass (Studio) / nicht barrierefrei") shouldBe "Studio"
        roomOf("Einlass ab 18:00 (Hinterhof)") shouldBe "Hinterhof"
        roomOf("Einlass ab 19:00 Uhr (ohne Pause)").shouldBeNull()
        roomOf("Einlass ab 19:00 Uhr").shouldBeNull()
    }

    @Test
    fun `gives the archive page's performances their rooms`() {
        page.events.mapNotNull { it.room }.toSet() shouldBe setOf("Saal", "Studio")
    }

    @Test
    fun `flags a free-entry performance from its status`() {
        val gossip = event("30866-2026-09-15-1830")
        gossip.free shouldBe true
        gossip.status shouldBe "SCHEDULED"
    }

    @Test
    fun `reads a promoter only from the unambiguous organiser phrasing`() {
        // "Eine Veranstaltung des Heimathafen Neukölln in Kooperation mit BUCHBOX!" credits the
        // venue itself, so no promoter is minted from it.
        event("30756-2026-09-02-1930").promoters.shouldBeEmpty()
        page.events.flatMap { it.promoters }.none { it.contains("Kooperation") } shouldBe true
    }

    @Test
    fun `maps sold-out, cancelled and relocated statuses`() {
        val soldOut = scraper.scrape(payloadWith("""{"performance_date_time":"11/27/2026 8:00 p.m.","performance_status":"ausverkauft"}""")).events.single()
        soldOut.soldOut shouldBe true
        soldOut.status shouldBe "SCHEDULED"

        val cancelled = scraper.scrape(payloadWith("""{"performance_date_time":"11/27/2026 8:00 p.m.","performance_status":"entfallt"}""")).events.single()
        cancelled.status shouldBe "CANCELLED"

        val relocated = scraper.scrape(payloadWith("""{"performance_date_time":"11/27/2026 8:00 p.m.","performance_status":"verlegt"}""")).events.single()
        relocated.status shouldBe "RELOCATED"
    }

    @Test
    fun `reads the promoter from an Eine Veranstaltung von credit`() {
        val json =
            """
            [{"id":7,"link":"https://heimathafen-neukoelln.de/events/y/","title":{"rendered":"BAND"},
              "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-musik"],
              "featured_images":{},
              "acf":{"event_organiser":"<p>Eine Veranstaltung von <a href=\"https://berlinkonzerte.de\"><strong>New Berlin Konzerte</strong></a></p>",
                     "event_performances":[{"performance_date_time":"11/27/2026 8:00 p.m.","performance_status":"default"}]}}]
            """.trimIndent()
        scraper
            .scrape(json)
            .events
            .single()
            .promoters shouldContainExactly listOf("New Berlin Konzerte")
    }

    /** The promoters of a one-performance post whose `event_organiser` is [organiserHtml]; `"` escaped for JSON. */
    private fun promotersOf(organiserHtml: String): List<String> =
        scraper
            .scrape(
                """
                [{"id":6,"link":"https://heimathafen-neukoelln.de/events/w/","title":{"rendered":"LESUNG"},
                  "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-literatur"],
                  "featured_images":{},
                  "acf":{"event_organiser":"${organiserHtml.replace("\"", "\\\"")}",
                         "event_performances":[{"performance_date_time":"01/12/2027 7:30 p.m.","performance_status":"default"}]}}]
                """.trimIndent()
            ).events
            .single()
            .promoters

    // Event 15671 (#5672).
    @Test
    fun `credits the partner of an in Kooperation mit credit as a promoter too`() {
        promotersOf("<p>Eine Veranstaltung von Altneuland Press in Kooperation mit der Heinrich-Böll-Stiftung</p>") shouldContainExactly
            listOf("Altneuland Press", "Heinrich-Böll-Stiftung")
    }

    // Event 29130's credit, which names the venue among three partners. It is past at the fixture's clock.
    @Test
    fun `credits every partner but the venue itself`() {
        val organiser =
            "<p>Eine Veranstaltung von <strong>Literatur LIVE</strong> in Kooperation mit der Verlagsgruppe " +
                "<strong>Harper Collins</strong> Deutschland, dem <strong>Heimathafen Neukölln</strong> " +
                "und der <strong>Thalia Buchhandlung</strong>.</p>"
        promotersOf(organiser) shouldContainExactly
            listOf("Literatur LIVE", "Verlagsgruppe Harper Collins Deutschland", "Thalia Buchhandlung")
    }

    @Test
    fun `credits the partner of an in Zusammenarbeit mit credit as a promoter too`() {
        promotersOf(
            "<p>Eine Veranstaltung von <strong>Altneuland Press</strong> in Zusammenarbeit mit dem <strong>Haus für Poesie</strong></p>"
        ) shouldContainExactly
            listOf("Altneuland Press", "Haus für Poesie")
    }

    @Test
    fun `keeps a credit without a partner whole`() {
        promotersOf("<p>Eine Veranstaltung von <strong>Kiepenheuer &amp; Witsch</strong>.</p>") shouldContainExactly
            listOf("Kiepenheuer & Witsch")
    }

    @Test
    fun `derives the headliner from a concert title`() {
        val json =
            """
            [{"id":8,"link":"https://heimathafen-neukoelln.de/events/z/","title":{"rendered":"DRANGSAL"},
              "excerpt":{"rendered":""},"content":{"rendered":""},"class_list":["events_cat-musik"],
              "featured_images":{},"acf":{"event_performances":[{"performance_date_time":"11/27/2026 8:00 p.m.","performance_status":"default"}]}}]
            """.trimIndent()
        scraper
            .scrape(json)
            .events
            .single()
            .artists shouldContainExactly listOf(ScrapedArtist("DRANGSAL", ArtistRole.HEADLINER, titleDerived = true))
    }

    @Test
    fun `skips a performance whose timestamp is unparseable`() {
        scraper.scrape(payloadWith("""{"performance_date_time":"soon","performance_status":"default"}""")).events.shouldBeEmpty()
    }

    @Test
    fun `returns an empty page for a payload that is not an array`() {
        val empty = scraper.scrape("""{"code":"rest_post_invalid_page_number"}""")
        empty.postCount shouldBe 0
        empty.events.shouldBeEmpty()
    }

    @Test
    fun `returns an empty page for unparseable JSON`() {
        scraper.scrape("not json").events.shouldBeEmpty()
    }

    @Test
    fun `reads the genres among the tag slugs and leaves the formats and rooms out`() {
        // `events_tag-rb, -konzert, -soul, -blues`: the lossy `rb` is R&B by hand, `konzert` is a format (#313).
        page.events.first { it.title.startsWith("EB DAVIS") }.genre shouldBe "blues, R&B, soul"
        // `-konzert, -pop, -deutschrap, -rap-pop`
        page.events.first { it.title == "BAC" }.genre shouldBe "deutschrap, pop, rap pop"
        // `-comedy` alone is a format, not a genre.
        page.events.first { it.title == "PATRICK SPICER" }.genre shouldBe null
        // `-mantra, -new-age, -konzert, -kirtan`: kirtan and mantra are devotional practices (#3103).
        page.events.first { it.title == "RADHIKA DAS" }.genre shouldBe "new age"
    }

    @Test
    fun `parses the short last page of the archive`() {
        val last = scraper.scrape(fixtureText("heimathafen/heimathafen-events-page5.json"))
        last.postCount shouldBe 8
        // A short page is the caller's signal to stop paging; it still carries upcoming events.
        last.events.isNotEmpty() shouldBe true
    }
}
