package de.norm.events.scraper.silentgreen

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.alternateLanguageUrl
import de.norm.events.scraper.fixtureDocument
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [SilentGreenDetailPageScraper], parsing saved snapshots of a concert, an
 * exhibition and a festival detail page.
 */
class SilentGreenDetailPageScraperTest {
    private val scraper = SilentGreenDetailPageScraper()

    private fun parse(fixture: String): SilentGreenEventDetails? {
        val url = "https://www.silent-green.net/programm/detail/htrk"
        return scraper.scrape(fixtureDocument("silentgreen/$fixture", url))
    }

    @Test
    fun `reads the English version's blurb without its credit line`() {
        val path = "programm/detail/scribblemp3-pres-felisha-ledesma-angelo-harmsworth-francesco-corvi-nocturnerror"
        val german = parse("silentgreen-detail-ledesma-de.html").shouldNotBeNull()
        german.description.shouldNotBeNull() shouldStartWith "**Felisha Ledesma & Angelo Harmsworth**"

        val englishUrl = "https://www.silent-green.net/en/programme/detail/${path.substringAfter("programm/detail/")}"
        fixtureDocument("silentgreen/silentgreen-detail-ledesma-de.html", "https://www.silent-green.net/$path").alternateLanguageUrl("en") shouldBe englishUrl
        val english = scraper.description(fixtureDocument("silentgreen/silentgreen-detail-ledesma-en.html", englishUrl)).shouldNotBeNull()
        english shouldStartWith "**Felisha Ledesma & Angelo Harmsworth**"
        english shouldContain "come together in a collaboration"
        english shouldNotContain "silent green presents"
    }

    @Test
    fun `scrape reads the doors and start times a concert page labels in German`() {
        val details = parse("silentgreen-detail-konzert.html").shouldNotBeNull()

        details.doorsTime shouldBe LocalTime.of(19, 0)
        details.startTime shouldBe LocalTime.of(19, 45)
    }

    @Test
    fun `scrape takes the poster from og-image rather than the responsive carousel`() {
        val details = parse("silentgreen-detail-konzert.html").shouldNotBeNull()

        details.imageUrl shouldBe "https://www.silent-green.net/fileadmin/user_upload/veranstaltungen/2026/08_HTRK/13245.jpeg"
    }

    @Test
    fun `scrape joins the blurb and drops the credit line it opens with`() {
        val details = parse("silentgreen-detail-konzert.html").shouldNotBeNull()
        val description = details.description.shouldNotBeNull()

        // The venue bolds each act over its bio (#6023).
        description shouldStartWith "**HTRK** HTRK"
        description shouldContain "Loraine James"
        // "Berlin Atonal & silent green präsentieren" is already stored as the event's promoters.
        description shouldNotContain "präsentieren"
    }

    @Test
    fun `scrape parts the blurb's paragraphs with a blank line`() {
        val description = parse("silentgreen-detail-winterfest.html").shouldNotBeNull().description.shouldNotBeNull()
        val paragraphs = description.split("\n\n")

        // Event 2326, the Winterfest 2026, showed its paragraphs with no gap (#6052).
        paragraphs.first() shouldStartWith "Zum zweiten Adventswochenende"
        paragraphs[1] shouldBe "**Freut euch auf:**"
        paragraphs.forEach { withClue(it) { (it.isNotBlank() && '\n' !in it) shouldBe true } }
    }

    @Test
    fun `scrape reads an exhibition page that carries no times`() {
        val details = parse("silentgreen-detail-ausstellung.html").shouldNotBeNull()

        details.doorsTime.shouldBeNull()
        details.startTime.shouldBeNull()
        // The date block "Fr. 17.07.2026 – So. 23.08.2026" is the run (ADR-029).
        details.runStart shouldBe LocalDate.of(2026, 7, 17)
        details.runEnd shouldBe LocalDate.of(2026, 8, 23)
        details.imageUrl shouldBe "https://www.silent-green.net/fileadmin/_processed_/0/d/csm_NEU_melhus_36e09c3bc3.png"
        details.description.shouldNotBeNull() shouldContain "Krisenmodus"
        // The venue sets the work in italic where the prose names it (#6023).
        details.description shouldContain "Einzelausstellung. _LOST IN FINITY_ entfaltet sich"
    }

    @Test
    fun `scrape reads a festival page spanning several days`() {
        val details = parse("silentgreen-detail-festival.html").shouldNotBeNull()

        details.description.shouldNotBeNull() shouldContain "Pop-Kultur Festival"
        details.imageUrl.shouldNotBeNull() shouldContain "pk26_talks_silentgreen"
        details.runStart shouldBe LocalDate.of(2026, 8, 24)
        details.runEnd shouldBe LocalDate.of(2026, 8, 26)
    }

    @Test
    fun `scrape reads a festival's daily hours from the blurb`() {
        val details = parse("silentgreen-detail-festival-hours.html").shouldNotBeNull()

        details.startTime.shouldBeNull()
        // The highlights' "10. Oktober / 11 bis 18 Uhr" is one screening, not the opening hours.
        details.dailyHours shouldBe
            mapOf(
                LocalDate.of(2026, 10, 8) to SilentGreenOpeningHours(LocalTime.of(19, 0), LocalTime.of(22, 0)),
                LocalDate.of(2026, 10, 9) to SilentGreenOpeningHours(LocalTime.of(11, 0), LocalTime.of(22, 0)),
                LocalDate.of(2026, 10, 10) to SilentGreenOpeningHours(LocalTime.of(11, 0), LocalTime.MIDNIGHT),
                LocalDate.of(2026, 10, 11) to SilentGreenOpeningHours(LocalTime.of(11, 0), LocalTime.MIDNIGHT)
            )
    }

    @Test
    fun `scrape reads minutes, a hyphen, a day range and a month after the date block's`() {
        val document =
            Jsoup.parse(
                """<div class="news-detail">
                  <span class="event-detail-date-begin">Mi. 30.12.2026 -</span>
                  <div class="ce-bodytext"><p><strong>30.–31. Dezember: 18:30-23 Uhr</strong><br>
                  <strong>2. Januar: 12-24:00 Uhr</strong></p></div></div>""",
                "https://www.silent-green.net/programm/detail/x"
            )

        scraper.scrape(document).shouldNotBeNull().dailyHours shouldBe
            mapOf(
                LocalDate.of(2026, 12, 30) to SilentGreenOpeningHours(LocalTime.of(18, 30), LocalTime.of(23, 0)),
                LocalDate.of(2026, 12, 31) to SilentGreenOpeningHours(LocalTime.of(18, 30), LocalTime.of(23, 0)),
                LocalDate.of(2027, 1, 2) to SilentGreenOpeningHours(LocalTime.NOON, LocalTime.MIDNIGHT)
            )
    }

    @Test
    fun `bills a festival's Line-up paragraph one act per line, and leaves a party's alone (events 12647 to 12649)`() {
        val document =
            Jsoup.parse(
                """<div class="news-detail"><div class="ce-bodytext">
                  <p>Das dreitägige Festival präsentiert kuratierte Kollaborationen.</p>
                  <p><strong>Line-up:</strong><br />Audrey Chen<br />C. Spencer Yeh<br /><span style="color:grey">Lê Quan Ninh</span><br />Tintin Patrone</p>
                  </div></div>""",
                "https://www.silent-green.net/programm/detail/dedicated-play-festival"
            )
        val details = scraper.scrape(document).shouldNotBeNull()
        val row =
            ScrapedEvent(
                title = "Dedicated Play Festival",
                eventType = "FESTIVAL",
                eventDate = LocalDate.of(2026, 12, 2),
                sourceUrl = "https://www.silent-green.net/programm/detail/dedicated-play-festival",
                sourceId = "silent_green:2026-12-02-dedicated-play-festival"
            )

        details.applyTo(row).artists.map { it.name } shouldContainExactly listOf("Audrey Chen", "C. Spencer Yeh", "Lê Quan Ninh", "Tintin Patrone")
        details.applyTo(row.copy(eventType = "PARTY")).artists shouldBe emptyList()
    }

    @Test
    fun `bills a concert's performers from the bios after the blurb's rule, not the format's title (event 15677)`() {
        val details = parse("silentgreen-detail-lake.html").shouldNotBeNull()
        val row =
            ScrapedEvent(
                title = "LAKE [memory]",
                eventType = "CONCERT",
                eventDate = LocalDate.of(2027, 1, 15),
                sourceUrl = "https://www.silent-green.net/programm/detail/lake-memory",
                sourceId = "silent_green:2027-01-15-lake-memory",
                artists = listOf(ScrapedArtist(name = "Lake [memory]"))
            )

        // The hall, the Einlass line and the Tickets link are bold too, but no bio follows them.
        details.applyTo(row).artists.map { it.name } shouldContainExactly
            listOf("Luz González", "Marie Delprat", "Roberto Maqueda", "Efren Parra", "Andriy K.")
        // A row that bills acts of its own keeps them: Domizil's night bills seven, its bios five (event 10145).
        val billed = listOf(ScrapedArtist(name = "farmersmanual"), ScrapedArtist(name = "Rashad Becker"))
        details.applyTo(row.copy(title = "30 years domizil records", artists = billed)).artists shouldBe billed
    }

    @Test
    fun `reads no bio name before the rule or over prose that opens with another word, and keeps the title's act`() {
        val document =
            Jsoup.parse(
                """<div class="news-detail"><div class="ce-bodytext">
                  <p><strong>Moor Mother</strong><br />Moor Mother kommt zurück.</p>
                  <hr />
                  <p><strong>Kuppelhalle</strong><br /><strong>Einlass: 19 Uhr</strong></p>
                  <p><strong>Hinweis</strong><br />Die Garderobe ist geschlossen.</p>
                  </div></div>""",
                "https://www.silent-green.net/programm/detail/moor-mother"
            )
        val details = scraper.scrape(document).shouldNotBeNull()
        val row =
            ScrapedEvent(
                title = "Moor Mother",
                eventType = "CONCERT",
                eventDate = LocalDate.of(2026, 12, 2),
                sourceUrl = "https://www.silent-green.net/programm/detail/moor-mother",
                sourceId = "silent_green:2026-12-02-moor-mother",
                artists = listOf(ScrapedArtist(name = "Moor Mother"))
            )

        details.bioNames shouldBe emptyList()
        details.applyTo(row).artists.map { it.name } shouldContainExactly listOf("Moor Mother")
    }

    @Test
    fun `bills a house festival's timetable acts on their own day, and keeps the type (event 2326)`() {
        val details = parse("silentgreen-detail-winterfest-programm.html").shouldNotBeNull()
        val saturday =
            ScrapedEvent(
                title = "silent green Winterfest 2026",
                eventType = "OTHER",
                eventDate = LocalDate.of(2026, 12, 5),
                sourceUrl = "https://www.silent-green.net/programm/detail/open-house-with-winterfest-2026",
                sourceId = "silent_green:2026-12-05-silent-green-winterfest-2026"
            )
        val sunday = saturday.copy(eventDate = LocalDate.of(2026, 12, 6), sourceId = "silent_green:2026-12-06-silent-green-winterfest-2026")

        // The presenting host, the readings, the tours, the market and the Kino Arsenal films bill nobody (#6059).
        details.applyTo(saturday).artists shouldContainExactly
            listOf(
                ScrapedArtist("Floris Ligtelijn", ArtistRole.DJ),
                ScrapedArtist("Julian Brown"),
                ScrapedArtist("Shimmer", ArtistRole.DJ),
                ScrapedArtist("Oihane Roach")
            )
        val merged = details.applyTo(sunday)
        merged.artists shouldContainExactly
            listOf(
                ScrapedArtist("Nugget", ArtistRole.DJ),
                ScrapedArtist("Sonny Casey"),
                ScrapedArtist("Karl Kobs", ArtistRole.DJ),
                ScrapedArtist("Georgia York"),
                ScrapedArtist("Singen3000")
            )
        merged.eventType shouldBe "OTHER"
        // A row another reader billed keeps its acts.
        val billed = listOf(ScrapedArtist(name = "Moor Mother"))
        details.applyTo(sunday.copy(eventType = "CONCERT", artists = billed)).artists shouldBe billed
    }

    @Test
    fun `reads a timetable line's concert, choir concert or DJ set, and nothing else`() {
        val lines =
            mapOf(
                "12–16 Uhr | !K7 Music präsentiert: DJ-Set von Floris Ligtelijn | Betonhalle Appendix" to ScrapedArtist("Floris Ligtelijn", ArtistRole.DJ),
                "12–15 Uhr | !K7 Music präsentiert DJ-Set von Nugget | Betonhalle Appendix" to ScrapedArtist("Nugget", ArtistRole.DJ),
                "15:30 –16 Uhr | Musicboard Berlin präsentiert: Konzert Julian Brown | Kuppelhalle" to ScrapedArtist("Julian Brown"),
                "17:30–18 Uhr | Chorkonzert Singen3000 | Kuppelhalle " to ScrapedArtist("Singen3000"),
                "20 Uhr | Konzert The Kilimanjaro Darkjazz Ensemble & Friends of the Long Night | Kuppelhalle" to
                    ScrapedArtist("The Kilimanjaro Darkjazz Ensemble & Friends of the Long Night"),
                "12–20 Uhr | Markt, Basteln, Kulinarisches | Betonhalle, Ateliers, Wiese" to null,
                "12:30 Uhr | Kinderlesung (ab 5 Jahren): Jessica Sy liest Als wir Jaguare wurden | Galerie" to null,
                "12 Uhr | Historische Führung | Treffpunkt Wiese" to null,
                "13 Uhr | Kino Arsenal | Distribution, präsentiert von Angelika Ramlow: Waterfall (Australien 1984)" to null,
                "Konzerte von Julian Brown, Oihane Roach und Singen3000" to null
            )

        lines.forEach { (line, act) -> withClue(line) { silentGreenTimetableAct(line) shouldBe act } }
    }

    @Test
    fun `scrape reads daily hours written with a weekday and a numeric date`() {
        // "Sa, 5.12.: 12:00–20:00" and "So, 6.12.: 12:00–18:00", no "Uhr" (#4819).
        val expected =
            mapOf(
                LocalDate.of(2026, 12, 5) to SilentGreenOpeningHours(LocalTime.NOON, LocalTime.of(20, 0)),
                LocalDate.of(2026, 12, 6) to SilentGreenOpeningHours(LocalTime.NOON, LocalTime.of(18, 0))
            )

        parse("silentgreen-detail-winterfest.html").shouldNotBeNull().dailyHours shouldBe expected
        parse("silentgreen-detail-sonic-matters.html").shouldNotBeNull().dailyHours shouldBe expected
    }

    @Test
    fun `scrape reads a day's Beginn as its start and Einlass as its doors time`() {
        val details = parse("silentgreen-detail-frohes-festival.html").shouldNotBeNull()

        details.startTime.shouldBeNull()
        details.dailyHours shouldBe
            mapOf(
                LocalDate.of(2026, 11, 27) to SilentGreenOpeningHours(LocalTime.of(15, 0), end = null, doors = LocalTime.of(14, 30)),
                LocalDate.of(2026, 11, 28) to SilentGreenOpeningHours(LocalTime.of(14, 0), end = null, doors = LocalTime.of(13, 30))
            )
    }

    @Test
    fun `scrape reads numeric daily hours over midnight and over the year end`() {
        val document =
            Jsoup.parse(
                """<div class="news-detail">
                  <span class="event-detail-date-begin">Do. 31.12.2026 -</span>
                  <div class="ce-bodytext"><p><strong>Do, 31.12.: 22:00–06:00</strong><br>
                  <strong>Freitag, 1.1.: 14-24 Uhr</strong><br>
                  <strong>2. Januar Einlass: 19 Uhr / Beginn: 20:15 Uhr</strong></p></div></div>""",
                "https://www.silent-green.net/programm/detail/x"
            )

        scraper.scrape(document).shouldNotBeNull().dailyHours shouldBe
            mapOf(
                LocalDate.of(2026, 12, 31) to SilentGreenOpeningHours(LocalTime.of(22, 0), LocalTime.of(6, 0)),
                LocalDate.of(2027, 1, 1) to SilentGreenOpeningHours(LocalTime.of(14, 0), LocalTime.MIDNIGHT),
                LocalDate.of(2027, 1, 2) to SilentGreenOpeningHours(LocalTime.of(20, 15), end = null, doors = LocalTime.of(19, 0))
            )
    }

    @Test
    fun `scrape reads no daily hours from a date without a colon or an Einlass line`() {
        val document =
            Jsoup.parse(
                """<div class="news-detail">
                  <span class="event-detail-date-begin">Sa. 05.12.2026 -</span>
                  <div class="ce-bodytext"><p>Am Sa, 5.12. 12–20 Uhr öffnet der Markt.</p>
                  <p><strong>5. Dezember</strong><br><strong>Beginn: 15 Uhr</strong></p></div></div>""",
                "https://www.silent-green.net/programm/detail/x"
            )

        scraper.scrape(document).shouldNotBeNull().dailyHours shouldBe emptyMap()
    }

    @Test
    fun `applyTo fills a day's start and doors from an Einlass line and stores no end`() {
        val details =
            SilentGreenEventDetails(
                dailyHours =
                    mapOf(LocalDate.of(2026, 11, 27) to SilentGreenOpeningHours(LocalTime.of(15, 0), end = null, doors = LocalTime.of(14, 30)))
            )
        val title = "Frohes Festival – das Festival für Literatur & Politik, mit Lesungen, Paneltalks und Podcasts live in der Betonhalle"
        val day =
            ScrapedEvent(
                title = title,
                eventType = "FESTIVAL",
                eventDate = LocalDate.of(2026, 11, 27),
                sourceUrl = "https://www.silent-green.net/programm/detail/frohes-festival-das-festival-fuer-literatur-politik-1",
                sourceId = "silent_green:2026-11-27-frohes-festival-das-festival-fuer-literatur-politik-1"
            )

        listOf("SCHEDULED", "CANCELLED", "POSTPONED", "RELOCATED").forEach { status ->
            val merged = details.applyTo(day.copy(status = status))
            withClue(status) {
                merged.title shouldBe title
                merged.status shouldBe status
                merged.startTime shouldBe LocalTime.of(15, 0)
                merged.doorsTime shouldBe LocalTime.of(14, 30)
                merged.endDate.shouldBeNull()
                merged.endTime.shouldBeNull()
            }
        }

        // The page's own doors time wins over the day's.
        details.copy(doorsTime = LocalTime.of(14, 0)).applyTo(day).doorsTime shouldBe LocalTime.of(14, 0)
    }

    @Test
    fun `applyTo fills a festival day from its daily hours, ending past midnight on the next day`() {
        val details =
            SilentGreenEventDetails(
                dailyHours =
                    mapOf(
                        LocalDate.of(2026, 10, 8) to SilentGreenOpeningHours(LocalTime.of(19, 0), LocalTime.of(22, 0)),
                        LocalDate.of(2026, 10, 10) to SilentGreenOpeningHours(LocalTime.of(11, 0), LocalTime.MIDNIGHT)
                    )
            )

        fun day(
            date: LocalDate,
            start: LocalTime? = null
        ) = ScrapedEvent(
            title = "9. Festival of Animation Berlin 2026",
            eventType = "FESTIVAL",
            eventDate = date,
            startTime = start,
            sourceUrl = "https://www.silent-green.net/programm/detail/9-festival-of-animation-berlin-2026",
            sourceId = "silent_green:$date-9-festival-of-animation-berlin-2026"
        )

        val thursday = details.applyTo(day(LocalDate.of(2026, 10, 8)))
        thursday.startTime shouldBe LocalTime.of(19, 0)
        thursday.endDate shouldBe LocalDate.of(2026, 10, 8)
        thursday.endTime shouldBe LocalTime.of(22, 0)

        val saturday = details.applyTo(day(LocalDate.of(2026, 10, 10)))
        saturday.startTime shouldBe LocalTime.of(11, 0)
        saturday.endDate shouldBe LocalDate.of(2026, 10, 11)
        saturday.endTime shouldBe LocalTime.MIDNIGHT

        // A time the calendar row prints wins, and the blurb's end does not pair with it.
        val printed = details.applyTo(day(LocalDate.of(2026, 10, 8), start = LocalTime.of(20, 0)))
        printed.startTime shouldBe LocalTime.of(20, 0)
        printed.endDate.shouldBeNull()
        printed.endTime.shouldBeNull()

        // So does the page's own start time.
        val paged = details.copy(startTime = LocalTime.of(18, 0)).applyTo(day(LocalDate.of(2026, 10, 8)))
        paged.startTime shouldBe LocalTime.of(18, 0)
        paged.endTime.shouldBeNull()
    }

    @Test
    fun `scrape reads a single day as a start with no end`() {
        val details = parse("silentgreen-detail-konzert.html").shouldNotBeNull()

        details.runStart shouldBe LocalDate.of(2026, 8, 2)
        details.runEnd.shouldBeNull()
    }

    @Test
    fun `scrape reads the door price on a bold Tickets line`() {
        // 18 October 2026: "Tickets: 10€ vor Ort" closes the blurb (#3581).
        val details = parse("silentgreen-detail-kantine-musik.html").shouldNotBeNull()

        details.priceBoxOffice shouldBe BigDecimal("10")
        details.pricePresale.shouldBeNull()
        details.priceNote.shouldBeNull()
    }

    @Test
    fun `scrape stores no price for a page without a Tickets line`() {
        listOf(
            "silentgreen-detail-konzert.html",
            "silentgreen-detail-ausstellung.html",
            "silentgreen-detail-festival.html",
            "silentgreen-detail-festival-hours.html",
            "silentgreen-detail-fab-dimensional.html",
            "silentgreen-detail-ledesma-de.html"
        ).forEach { fixture ->
            val details = parse(fixture).shouldNotBeNull()
            withClue(fixture) {
                details.pricePresale.shouldBeNull()
                details.priceBoxOffice.shouldBeNull()
                details.priceNote.shouldBeNull()
            }
        }
    }

    @Test
    fun `scrape reads one amount as presale or door price and keeps several verbatim`() {
        fun tickets(body: String) =
            scraper.scrape(
                Jsoup.parse(
                    """<div class="news-detail"><div class="ce-bodytext"><p>Blurb</p><p>$body</p></div></div>""",
                    "https://www.silent-green.net/programm/detail/x"
                )
            )

        tickets("<strong>Tickets: 12 €</strong>").shouldNotBeNull().pricePresale shouldBe BigDecimal("12")
        tickets("<strong>Ticket: 15,50€ Abendkasse</strong>").shouldNotBeNull().priceBoxOffice shouldBe BigDecimal("15.50")
        tickets("<strong>Tickets: 18€ AK</strong>").shouldNotBeNull().priceBoxOffice shouldBe BigDecimal("18")
        tickets("<strong>Tickets: 10/8,50€</strong>").shouldNotBeNull().priceNote shouldBe "10/8,50€"
        tickets("<strong>Tickets: 15€ / 10€ ermäßigt</strong>").shouldNotBeNull().let {
            it.priceNote shouldBe "15€ / 10€ ermäßigt"
            it.pricePresale.shouldBeNull()
        }
        // No amount, or a price in plain prose, is no Tickets line to read.
        tickets("<strong>Tickets: an der Abendkasse</strong>").shouldNotBeNull().priceBoxOffice.shouldBeNull()
        tickets("Tickets: 10€ vor Ort").shouldNotBeNull().priceBoxOffice.shouldBeNull()
    }

    @Test
    fun `applyTo fills the price the calendar row lacks`() {
        val row =
            ScrapedEvent(
                title = "Kantine Musik",
                eventType = "CONCERT",
                eventDate = LocalDate.of(2026, 10, 18),
                sourceUrl = "https://www.silent-green.net/programm/detail/kantine-musik-6",
                sourceId = "silent_green:2026-10-18-kantine-musik-6"
            )
        val details = SilentGreenEventDetails(priceBoxOffice = BigDecimal("10"))

        val merged = details.applyTo(row)
        merged.priceBoxOffice shouldBe BigDecimal("10")
        merged.free shouldBe false
        SilentGreenEventDetails(priceNote = "10/8,50€").applyTo(row).priceNote shouldBe "10/8,50€"
    }

    @Test
    fun `scrape reads the end of a begin and end time cell`() {
        // 18 October 2026: "15:00 -" then "19:00" (#3580).
        val details = parse("silentgreen-detail-kantine-musik.html").shouldNotBeNull()

        details.startTime shouldBe LocalTime.of(15, 0)
        details.endTime shouldBe LocalTime.of(19, 0)
        parse("silentgreen-detail-konzert.html").shouldNotBeNull().endTime.shouldBeNull()
    }

    @Test
    fun `applyTo takes the page's end for a row that prints none, past midnight too, when the starts agree`() {
        fun row(
            start: LocalTime?,
            end: LocalTime? = null
        ) = ScrapedEvent(
            title = "Kantine Musik",
            eventDate = LocalDate.of(2026, 10, 18),
            startTime = start,
            endDate = end?.let { LocalDate.of(2026, 10, 18) },
            endTime = end,
            sourceUrl = "https://www.silent-green.net/programm/detail/kantine-musik-6",
            sourceId = "silent_green:2026-10-18-kantine-musik-6"
        )
        val afternoon = SilentGreenEventDetails(startTime = LocalTime.of(15, 0), endTime = LocalTime.of(19, 0))
        val night = SilentGreenEventDetails(startTime = LocalTime.of(22, 0), endTime = LocalTime.of(4, 0))

        val filled = afternoon.applyTo(row(LocalTime.of(15, 0)))
        filled.endDate shouldBe LocalDate.of(2026, 10, 18)
        filled.endTime shouldBe LocalTime.of(19, 0)

        val emptyRow = afternoon.applyTo(row(start = null))
        emptyRow.startTime shouldBe LocalTime.of(15, 0)
        emptyRow.endTime shouldBe LocalTime.of(19, 0)

        val late = night.applyTo(row(LocalTime.of(22, 0)))
        late.endDate shouldBe LocalDate.of(2026, 10, 19)
        late.endTime shouldBe LocalTime.of(4, 0)

        // The row's own end wins, and a page whose begin is another start's says nothing about this row's end.
        afternoon.applyTo(row(LocalTime.of(15, 0), end = LocalTime.of(18, 0))).endTime shouldBe LocalTime.of(18, 0)
        val otherStart = afternoon.applyTo(row(LocalTime.of(20, 0)))
        otherStart.endDate.shouldBeNull()
        otherStart.endTime.shouldBeNull()
    }

    @Test
    fun `scrape returns null when the page carries none of the run-level fields`() {
        val document = Jsoup.parse("<html><body><p>Seite nicht gefunden</p></body></html>", "https://www.silent-green.net/x")

        scraper.scrape(document).shouldBeNull()
    }

    @Test
    fun `applyTo fills only what the calendar row left empty`() {
        val row =
            ScrapedEvent(
                title = "HTRK + Loraine James",
                eventDate = LocalDate.of(2026, 8, 2),
                startTime = LocalTime.of(19, 45),
                sourceUrl = "https://www.silent-green.net/programm/detail/htrk",
                sourceId = "silent_green:2026-08-02-htrk"
            )
        val details =
            SilentGreenEventDetails(
                doorsTime = LocalTime.of(19, 0),
                startTime = LocalTime.of(18, 0),
                description = "Blurb",
                imageUrl = "https://www.silent-green.net/poster.jpg"
            )

        val merged = details.applyTo(row)

        // The calendar row is the per-day truth: its own start time survives the run's page.
        merged.startTime shouldBe LocalTime.of(19, 45)
        merged.doorsTime shouldBe LocalTime.of(19, 0)
        merged.description shouldBe "Blurb"
        merged.imageUrl shouldBe "https://www.silent-green.net/poster.jpg"
    }

    @Test
    fun `applyTo gives an exhibition the page's span, and a concert its own day`() {
        val details = SilentGreenEventDetails(runStart = LocalDate.of(2026, 7, 17), runEnd = LocalDate.of(2026, 8, 23))

        fun row(type: String) =
            ScrapedEvent(
                title = "Bjørn Melhus: LOST IN FINITY",
                eventType = type,
                eventDate = LocalDate.of(2026, 8, 14),
                sourceUrl = "https://www.silent-green.net/programm/detail/bjoern-melhus-lost-in-finity",
                sourceId = "silent_green:2026-08-14-bjoern-melhus-lost-in-finity"
            )

        val exhibition = details.applyTo(row("EXHIBITION"))
        exhibition.eventDate shouldBe LocalDate.of(2026, 7, 17)
        exhibition.endDate shouldBe LocalDate.of(2026, 8, 23)

        // A festival's page has a span too, and its days keep their own dates.
        val festivalDay = details.applyTo(row("FESTIVAL"))
        festivalDay.eventDate shouldBe LocalDate.of(2026, 8, 14)
        festivalDay.endDate.shouldBeNull()
    }

    @Test
    fun `applyTo flags a run free only when its blurb says so without a ticket link or a price`() {
        val row =
            ScrapedEvent(
                title = "FAB Dimensional 2026 – Animation Expanded",
                eventType = "FESTIVAL",
                eventDate = LocalDate.of(2026, 10, 10),
                sourceUrl = "https://www.silent-green.net/programm/detail/fab-dimensional-2026",
                sourceId = "silent_green:2026-10-10-fab-dimensional-2026"
            )
        val free = SilentGreenEventDetails(description = "Öffnungszeiten: Sa 10. Oktober: 11 – 22 Uhr\nEintritt frei")

        free.applyTo(row).free shouldBe true
        // A ticket shop sells something, so one free part does not make the run free.
        free.applyTo(row.copy(ticketUrl = "https://fa-berlin.com/festival/tickets/")).free shouldBe false
        // Nor does a free screening beside a priced one.
        SilentGreenEventDetails(description = "10. Oktober / Eintritt frei\n10. Oktober / Tickets 10/8,50€").applyTo(row).free shouldBe false
        SilentGreenEventDetails(description = "Eintritt freiwillig").applyTo(row).free shouldBe false
        // The row's own blurb is the one read, and a free row stays free.
        free.applyTo(row.copy(description = "Tickets an der Abendkasse")).free shouldBe false
        SilentGreenEventDetails().applyTo(row.copy(free = true)).free shouldBe true
    }

    @Test
    fun `applyTo bills a concert's, a reading's or a festival's Mit line in place of the title, and leaves every other row's acts`() {
        val titleAct = listOf(ScrapedArtist("Kantine Musik", titleDerived = true))
        val row =
            ScrapedEvent(
                title = "Kantine Musik",
                eventType = "CONCERT",
                eventDate = LocalDate.of(2026, 10, 18),
                sourceUrl = "https://www.silent-green.net/programm/detail/kantine-musik-6",
                sourceId = "silent_green:2026-10-18-kantine-musik-6",
                artists = titleAct
            )
        // 18 October 2026, the blurb as stored.
        val details =
            SilentGreenEventDetails(
                description =
                    "Kantine Musik bringt Menschen zusammen, die im Mit- und Füreinander …\n" +
                        "Mit: Simon Rose, Lukas Akintaya, Cassie Kinoshi, Eurico Mathias & Adam Pultz Melbye.\n" +
                        "Sonntag, 18. Oktober 15 bis 19 Uhr Kuppelhalle Tickets: 10€ vor Ort"
            )

        details.applyTo(row).artists shouldContainExactly
            listOf("Simon Rose", "Lukas Akintaya", "Cassie Kinoshi", "Eurico Mathias", "Adam Pultz Melbye").map { ScrapedArtist(it) }
        // A reading and a festival bill their Mit line too, and a party does not.
        details.applyTo(row.copy(eventType = "READING", artists = emptyList())).artists.map { it.name } shouldHaveSize 5
        details.applyTo(row.copy(eventType = "PARTY", artists = emptyList())).artists shouldBe emptyList()
        // A blurb without the line keeps the title's act.
        SilentGreenEventDetails(description = "Ein Abend mit dem Deutschen Filmorchester Babelsberg.").applyTo(row).artists shouldBe titleAct
        SilentGreenEventDetails().applyTo(row).artists shouldBe titleAct
    }

    // Every fixture strips to the words it stored before #6023, however the words are spaced.
    @Test
    fun `strips the markup to the plain blurb stored before`() {
        DETAIL_FIXTURES.forEach { fixture ->
            val document = fixtureDocument("silentgreen/$fixture", "https://www.silent-green.net/programm/detail/x")
            val before =
                document
                    .select(".news-detail .ce-bodytext p")
                    .map { it.text().trim() }
                    .filter { it.isNotBlank() && silentGreenPresenters(it).isEmpty() && !ENGLISH_CREDIT.matches(it) }
                    .joinToString("\n")
                    .takeIf { it.isNotBlank() }
            withClue(fixture) { stripMarkupOrNull(scraper.description(document))?.replace(SPACING, " ") shouldBe before?.replace(SPACING, " ") }
        }
    }

    private companion object {
        val SPACING = Regex("""\s+""")
        val ENGLISH_CREDIT = Regex("""^.{2,80}?\s+presents?$""", RegexOption.IGNORE_CASE)
        val DETAIL_FIXTURES =
            listOf(
                "silentgreen-detail-ausstellung.html",
                "silentgreen-detail-fab-dimensional.html",
                "silentgreen-detail-festival-hours.html",
                "silentgreen-detail-festival.html",
                "silentgreen-detail-frohes-festival.html",
                "silentgreen-detail-kantine-musik.html",
                "silentgreen-detail-konzert.html",
                "silentgreen-detail-lake.html",
                "silentgreen-detail-ledesma-de.html",
                "silentgreen-detail-ledesma-en.html",
                "silentgreen-detail-sonic-matters.html",
                "silentgreen-detail-winterfest.html"
            )
    }
}
