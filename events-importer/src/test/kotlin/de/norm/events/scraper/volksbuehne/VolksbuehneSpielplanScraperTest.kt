package de.norm.events.scraper.volksbuehne

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.forChildrenPhrase
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.LocalTime

class VolksbuehneSpielplanScraperTest {
    private val url = "https://www.volksbuehne-berlin.de/"
    private val document = fixtureDocument("volksbuehne/volksbuehne-spielplan.html", url)

    private val main = VolksbuehneSpielplanScraper(VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ).scrape(document, url)
    private val prater = VolksbuehneSpielplanScraper(VolksbuehneHouse.PRATER).scrape(document, url)

    @Test
    fun `splits the rows between the two houses and drops the guest performance, workshops and tours`() {
        main shouldHaveSize 82
        prater shouldHaveSize 16
        (main + prater).map { it.title } shouldNotContain "Ich weiß nicht, was ein Ort ist, ich kenne nur seinen Preis (Manzini-Studien)"
        (main + prater).map { it.title } shouldNotContain "Theaterführung"
        (main + prater).map { it.title } shouldNotContain "Raw Voice Lab"
        (main + prater).map { it.sourceId }.toSet() shouldHaveSize 98
    }

    @Test
    fun `reads a staged work on the main stage with its surtitles and sold-out tickets`() {
        val event = main.first { it.title == "A Year without Summer" }

        event.eventDate shouldBe LocalDate.of(2026, 10, 17)
        event.startTime shouldBe LocalTime.of(19, 30)
        event.room.shouldBeNull()
        event.subtitle shouldBe "Florentina Holzinger · mit dt. und engl. ÜT"
        event.eventType shouldBe EventType.SHOW.name
        event.typeIsFallback shouldBe true
        event.soldOut shouldBe true
        event.sourceUrl shouldBe "https://www.volksbuehne-berlin.de/produktionen/a-year-without-summer/20261017-1730/"
        event.sourceId shouldBe "volksbuehne:a-year-without-summer-20261017-1730"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `bills the acts of a concert from its mit line and keeps the salon as the room`() {
        val event = main.first { it.title == "Space Afrika present: Quiet Storm" }

        event.room shouldBe "Vorbühne"
        event.eventType shouldBe EventType.CONCERT.name
        event.typeIsFallback shouldBe false
        event.ticketUrl shouldBe "https://ticket.volksbuehne-berlin.de/eventim.webshop/webticket/shop?event=23750"
        event.artists.map { it.name } shouldContainExactly
            listOf("Tony Njoku", "Any", "Pike", "Gabriel", "Vanessa Bedoret", "Nardus Williams", "Bapari")
        event.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.HEADLINER)
    }

    @Test
    fun `bills the DJs of a party after von, and no workshop group`() {
        val party = main.first { it.title == "Danse Macabre" }
        val showcase = main.first { it.title == "Raw Voice Lab Showcase" }

        party.eventType shouldBe EventType.PARTY.name
        party.artists.first() shouldBe ScrapedArtist(name = "Leslie Garcia", role = ArtistRole.DJ)
        showcase.artists.map { it.name } shouldContainExactly listOf("Sarmen Almond", "Anna Clementi")
    }

    @Test
    fun `bills a concert's bare names after the title, and no subtitle that reads as a sentence`() {
        val punk = main.first { it.title == "Vergessene Arbeitskämpfe – Ein Punk-Abend" }
        val identityFactory = main.first { it.title == "identity factory (solo version)" }

        punk.artists shouldContainExactly
            listOf(ScrapedArtist(name = "KAOS", role = ArtistRole.HEADLINER), ScrapedArtist(name = "MANGEL", role = ArtistRole.HEADLINER))
        identityFactory.eventType shouldBe EventType.CONCERT.name
        identityFactory.artists.shouldBeEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Konzert | Gibrana Cervantes & Geraldo Salas | Gibrana Cervantes;Geraldo Salas",
            "Konzert | Määäääääääh! Der große Schafsschererstreik · Limboboys, Isolationsgemeinschaft | Limboboys;Isolationsgemeinschaft",
            "Konzert | Between Concert, Reading, Rehearsal, and Happening | ''",
            "Konzert | Moderation: Teresa Bücker | ''",
            "Konzert | Ein Abend mit den schönsten Liedern aus vier Jahrzehnten Pop | ''",
            "Party | Gibrana Cervantes & Geraldo Salas | ''",
            "Lesung | Gibrana Cervantes & Geraldo Salas | ''"
        ]
    )
    fun `reads bare names from a concert's addition only`(
        label: String,
        addition: String,
        names: String
    ) {
        val html =
            """
            <section id="performances"><ul><li class="activity">
              <p class="activity__time"><time datetime="2026-12-14T20:00:00+01:00">20:00</time></p>
              <p class="activity__stage">Große Bühne</p>
              <h3 class="activity__title"><a href="/produktionen/row/20261214-1900/">Row</a></h3>
              <p class="activity__title_addition">$addition</p>
              <p class="activity__production-type-label">$label</p>
            </li></ul></section>
            """.trimIndent()

        VolksbuehneSpielplanScraper(VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ)
            .scrape(Jsoup.parse(html, url), url)
            .single()
            .artists
            .map { it.name } shouldBe
            names.split(';').filter { it.isNotBlank() }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Live Transmission Three mit Sophia Eisenhut, Isabel Lewis, Mira Mann, Jules Reidy, Ingo Reulecke | " +
                "Sophia Eisenhut;Isabel Lewis;Mira Mann;Jules Reidy;Ingo Reulecke",
            "Live Transmission Two mit Afonso Arrepia Ferreira, Isabel Lewis, Mira Mann, Juno Meinecke, Shade Théret, Felix Leon Westner | " +
                "Afonso Arrepia Ferreira;Isabel Lewis;Mira Mann;Juno Meinecke;Shade Théret;Felix Leon Westner",
            "mit Dirk Bell, Isabel Lewis und Mira Mann | Dirk Bell;Isabel Lewis;Mira Mann",
            "Mit Mitski und Smith | Mitski;Smith",
            "Live Transmission mit Mitski | Mitski",
            "Konzertabend mit DJ-Sets von Mitski und Smith | Mitski;Smith",
            "Mitski & Smith | Mitski;Smith",
            "Ein Abend mit den schönsten Liedern aus vier Jahrzehnten Pop | ''",
            "Ein Abend mit Musik nach Brecht | ''",
            "Eins Zwei Drei Vier Fünf Sechs mit Sophia Eisenhut, Isabel Lewis | ''",
            "Live, Transmission mit Sophia Eisenhut, Isabel Lewis | Live;Transmission mit Sophia Eisenhut;Isabel Lewis"
        ]
    )
    fun `drops a part's name of up to five words before a concert line's mit, and reads any other line as before (#6402)`(
        line: String,
        names: String
    ) {
        VolksbuehneSpielplanScraper.concertNames(line) shouldBe names.split(';').filter { it.isNotBlank() }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Konzert | Olan Monk, Nick Klein | Olan Monk;Nick Klein",
            "Konzert | CTM 2027: Klara Lewis presents „Opening“, Radie Peat | Klara Lewis;Radie Peat",
            "Konzert | CTM 2027: Dumama presents „This Moment is Also Fleeting“, Marina Herlop presents „Dja Dja“ | Dumama;Marina Herlop",
            "Konzert | Olan Monk & Nick Klein | ''",
            "Konzert | Low Signal | ''",
            "Konzert | CTM 2027: Klara Lewis presents „Opening“ | ''",
            "Konzert | Lieder, Texte und Tänze nach Motiven von Brecht | ''",
            "Konzert | Ein Abend mit den schönsten Liedern aus vier Jahrzehnten Pop, und Gäste | ''",
            "Party | Olan Monk, Nick Klein | ''",
            "Lesung | Olan Monk, Nick Klein | ''"
        ]
    )
    fun `bills a concert with no addition by a title that lists its acts (#5850)`(
        label: String,
        title: String,
        names: String
    ) {
        val html =
            """
            <section id="performances"><ul><li class="activity">
              <p class="activity__time"><time datetime="2027-01-16T20:00:00+01:00">20:00</time></p>
              <p class="activity__stage">Roter Salon</p>
              <h3 class="activity__title"><a href="/produktionen/row/20270116-2000/">$title</a></h3>
              <p class="activity__production-type-label">$label</p>
            </li></ul></section>
            """.trimIndent()

        VolksbuehneSpielplanScraper(VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ)
            .scrape(Jsoup.parse(html, url), url)
            .single()
            .artists
            .map { it.name } shouldBe
            names.split(';').filter { it.isNotBlank() }
    }

    @Test
    fun `bills a concert's title as its headliner when the page path joins the title and the first guest`() {
        val rows =
            VolksbuehneSpielplanScraper(
                VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ
            ).scrape(fixtureDocument("volksbuehne/volksbuehne-spielplan-2026-11-16.html", url), url)
        val billed = { title: String -> rows.first { it.title == title }.artists.map { it.name } }

        rows.first { it.title == "Daniel Blumberg" }.artists shouldContainExactly
            listOf("Daniel Blumberg", "Gibrana Cervantes", "Geraldo Salas").map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
        billed("Vergessene Arbeitskämpfe – Ein Punk-Abend") shouldContainExactly listOf("Limboboys", "Isolationsgemeinschaft")
        billed("KCMD x DAAD") shouldContainExactly listOf("Alex Chorny", "Shasha Chen")
        billed("Low Signal").shouldBeEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "daniel-blumberg-gibrana-cervantes | Daniel Blumberg;Gibrana Cervantes;Geraldo Salas",
            "daniel-blumberg | Gibrana Cervantes;Geraldo Salas",
            "daniel-blumberg-geraldo-salas | Gibrana Cervantes;Geraldo Salas",
            "daniel-blumberg-gibrana-cervantes-live | Gibrana Cervantes;Geraldo Salas"
        ]
    )
    fun `bills the title only for a page path of exactly the title and the first guest`(
        production: String,
        names: String
    ) {
        val html =
            """
            <section id="performances"><ul><li class="activity">
              <p class="activity__time"><time datetime="2026-12-14T20:30:00+01:00">20:30</time></p>
              <p class="activity__stage">Große Bühne</p>
              <h3 class="activity__title"><a href="/produktionen/$production/20261214-1930/">Daniel Blumberg</a></h3>
              <p class="activity__title_addition">Gibrana Cervantes &amp; Geraldo Salas</p>
              <p class="activity__production-type-label">Konzert</p>
            </li></ul></section>
            """.trimIndent()

        VolksbuehneSpielplanScraper(VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ)
            .scrape(Jsoup.parse(html, url), url)
            .single()
            .artists
            .map { it.name } shouldBe names.split(';')
    }

    @Test
    fun `types a talk and a screening from the format label, and a series evening keys on its page`() {
        val talk = main.first { it.title == "Mapping the Right: Folge 1" }
        val screening = main.first { it.title == "A Friend in Berlin" }

        talk.eventType shouldBe EventType.READING.name
        talk.room shouldBe "Roter Salon"
        talk.sourceId shouldBe "volksbuehne:afd-monitoring-at-mapping-the-right-folge-1"
        screening.eventType shouldBe EventType.SCREENING.name
    }

    @Test
    fun `keeps the Prater's foyer as a room and marks free entry`() {
        val reading = prater.first { it.title.startsWith("Poethical Readings") }
        val perfection = prater.first { it.title == "Perfection" }

        reading.room shouldBe "Foyer"
        reading.sourceId shouldBe "volksbuehne_prater:the-school-of-self-defense-20261031-1300"
        perfection.room.shouldBeNull()
        main.count { it.free } shouldBe 7
    }

    @Test
    fun `types by the first keyword of a compound label and drops nothing it does not know`() {
        VolksbuehneSpielplanScraper.eventType("Konzert und Künstler*innengespräch") shouldBe EventType.CONCERT
        VolksbuehneSpielplanScraper.eventType("Screening und Gespräch") shouldBe EventType.SCREENING
        VolksbuehneSpielplanScraper.eventType("Lesungen und Performances") shouldBe EventType.READING
        VolksbuehneSpielplanScraper.eventType("Sound meditation and album release").shouldBeNull()
        VolksbuehneSpielplanScraper.isOutOfScope("Theaterführung", null) shouldBe true
        VolksbuehneSpielplanScraper.isOutOfScope("Joy Is Not a Metaphor", "Workshop") shouldBe true
        VolksbuehneSpielplanScraper.isOutOfScope("Mononoke", null) shouldBe false
    }

    @Test
    fun `dates a row that prints one time per ticket category from its day and leaves its time to the page`() {
        val later = fixtureDocument("volksbuehne/volksbuehne-spielplan-2026-11-16.html", url)
        val rows =
            VolksbuehneSpielplanScraper(VolksbuehneHouse.PRATER).scrape(later, url) +
                VolksbuehneSpielplanScraper(VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ).scrape(later, url)
        val cursed = rows.filter { it.title == "CURSED – a preinvented world." }

        cursed.map { it.eventDate.toString() } shouldContainExactly
            listOf("10", "11", "14", "17", "18", "19", "21", "22", "30", "31").map { "2026-12-$it" }
        cursed.first().sourceId shouldBe "volksbuehne_prater:cursed-a-preinvented-world-20261210-1800"
        cursed.first().room shouldBe null
        rows.filter { it.startTime == null } shouldContainExactly cursed
    }

    @Test
    fun `marks a children's show`() {
        val html =
            """
            <section id="performances"><ul><li class="activity">
              <p class="activity__time"><time datetime="2026-12-06T11:00:00+01:00">11:00</time></p>
              <p class="activity__stage">Roter Salon</p>
              <h3 class="activity__title"><a href="/produktionen/kasper/20261206-1000/">Kasper und das Krokodil</a></h3>
              <p class="activity__title_addition">Ein Puppenspiel für Kinder ab 4 Jahren</p>
            </li></ul></section>
            """.trimIndent()

        VolksbuehneSpielplanScraper(VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ).scrape(Jsoup.parse(html, url), url).single().forChildrenPhrase shouldBe
            "für Kinder"
    }

    @Test
    fun `moves a programme link on the bare domain to www and keeps its path and identity`() {
        val html =
            """
            <section id="performances"><ul><li class="activity">
              <p class="activity__time"><time datetime="2026-12-14T20:00:00+01:00">20:00</time></p>
              <p class="activity__stage">Große Bühne</p>
              <h3 class="activity__title"><a href="https://volksbuehne-berlin.de/produktionen/row/20261214-1900/?lang=de">Row</a></h3>
            </li></ul></section>
            """.trimIndent()

        val event = VolksbuehneSpielplanScraper(VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ).scrape(Jsoup.parse(html, url), url).single()

        event.sourceUrl shouldBe "https://www.volksbuehne-berlin.de/produktionen/row/20261214-1900/?lang=de"
        event.sourceId shouldBe "volksbuehne:row-20261214-1900"
    }

    @ParameterizedTest
    @CsvSource(
        "https://volksbuehne-berlin.de/en/productions/x/, https://www.volksbuehne-berlin.de/en/productions/x/",
        "http://VOLKSBUEHNE-BERLIN.DE/, http://www.volksbuehne-berlin.de/",
        "https://volksbuehne-berlin.de, https://www.volksbuehne-berlin.de",
        "https://www.volksbuehne-berlin.de/produktionen/x/, https://www.volksbuehne-berlin.de/produktionen/x/",
        "https://ticket.volksbuehne-berlin.de/shop?event=1, https://ticket.volksbuehne-berlin.de/shop?event=1",
        "https://volksbuehne-berlin.de.example/x, https://volksbuehne-berlin.de.example/x",
        "https://example.de/?from=https://volksbuehne-berlin.de/, https://example.de/?from=https://volksbuehne-berlin.de/"
    )
    fun `rewrites only the bare domain to www`(
        url: String,
        expected: String
    ) {
        VolksbuehneSpielplanScraper.onWwwHost(url) shouldBe expected
    }
}
