package de.norm.events.scraper.zimmer16

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.forChildrenPhrase
import de.norm.events.scraper.isForChildren
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class Zimmer16ScrapersTest {
    private val baseUrl = "https://zimmer16.com/"
    private val events = Zimmer16OverviewPageScraper().scrape(fixtureDocument("zimmer16/zimmer16-home.html", baseUrl), baseUrl)
    private val eventPage = Zimmer16EventPageScraper()
    private val childrensUrl = "https://zimmer16.com/programm-fuer-kinder-mikado-e-v/"
    private val childrens = Zimmer16OverviewPageScraper().scrape(fixtureDocument("zimmer16/zimmer16-kinder.html", childrensUrl), childrensUrl)

    @Test
    fun `reads the homepage's 20 cards with their year and drops the audience from the title`() {
        events shouldHaveSize 20
        events.first().eventDate shouldBe LocalDate.of(2026, 10, 8)
        events.last().eventDate shouldBe LocalDate.of(2026, 10, 31)
        events.forEach { it.title shouldNotContain "(Erwachsene)" }
        val bourbon = events.first { it.title == "Claude Bourbon" }
        bourbon.sourceId shouldBe "zimmer_16:claude-bourbon-erwachsene-10-10-26"
        bourbon.sourceUrl shouldBe "https://www.yesticket.org/event/de/claude-bourbon-erwachsene-10-10-26"
        bourbon.eventType shouldBe EventType.CONCERT.name
        bourbon.artists.shouldBeEmpty()
        bourbon.imageUrl shouldBe "https://zimmer16.com/wp-json/yesticket/v1/picture/28683"
    }

    @Test
    fun `moves a support act out of the title and types the house's other formats`() {
        val rotlicht = events.first { it.title == "Rotlicht" }
        rotlicht.subtitle shouldBe "Support: Isolisation"
        rotlicht.artists.map { it.name to it.role } shouldBe listOf("Isolisation" to ArtistRole.SUPPORT)
        eventPage.enrich(rotlicht, Jsoup.parse(yesticketPage("<p>Rotlicht spielen Postpunk.</p>"), baseUrl)).shouldNotBeNull().artists.map {
            it.name to it.role
        } shouldBe listOf("Rotlicht" to ArtistRole.HEADLINER, "Isolisation" to ArtistRole.SUPPORT)
        events.first { it.title.startsWith("So noch nie") }.eventType shouldBe EventType.READING.name
        events.first { it.title.contains("Kreisler Revue") }.eventType shouldBe EventType.SHOW.name
    }

    @Test
    fun `bills no headliner on a concert card and nobody on another format's tagline`() {
        events
            .filter { it.eventType == EventType.CONCERT.name }
            .flatMap { it.artists }
            .map { it.role }
            .distinct() shouldBe listOf(ArtistRole.SUPPORT)
        events.first { it.title.startsWith("Kaléko") }.artists.shouldBeEmpty()
    }

    @Test
    fun `types improv as comedy and a night that calls itself a show as a show`() {
        val types = scrapeCards(TYPED_TITLES).associate { it.title to it.eventType }

        // Events 13388 and 13404.
        types["Improtheater – Im Freien Fall"] shouldBe EventType.COMEDY.name
        types["A CHRISTMAS CAROL – eine literarisch-musikalische Spook Show, Maria Jamborsky"] shouldBe EventType.SHOW.name
        types["Showcase Trio Berlin"] shouldBe EventType.CONCERT.name
        types["Le Tomboy Release Tour, The Murk Prince"] shouldBe EventType.CONCERT.name
    }

    @Test
    fun `types a night whose text calls it a literary-musical evening as a show`() {
        // Event 17538.
        val card = scrapeCards(listOf("Cora Chilcott: Marlene Dietrich - Die leidenschaftliche Diva")).single()
        val text = "Musikalisch-literarische Soirée mit der Schauspielerin und Sängerin: Cora Chilcott, am Piano: Hartmut Behrsing"

        val enriched = eventPage.enrich(card, Jsoup.parse(yesticketPage("<p>$text</p>"), baseUrl)).shouldNotBeNull()

        card.eventType shouldBe EventType.CONCERT.name
        card.artists.shouldBeEmpty()
        enriched.eventType shouldBe EventType.SHOW.name
        enriched.artists.map { it.name to it.role } shouldBe listOf("Cora Chilcott" to ArtistRole.HEADLINER)
        eventPage
            .enrich(card, Jsoup.parse(yesticketPage("<p>Cora Chilcott singt Chansons.</p>"), baseUrl))
            .shouldNotBeNull()
            .eventType shouldBe EventType.CONCERT.name
    }

    @Test
    fun `keeps the support act a show card billed and reads no headliner from the text`() {
        val card = scrapeCards(listOf("Cora Chilcott: Marlene Dietrich (support: Hartmut Behrsing)")).single()
        val text = "Musikalisch-literarische Soirée mit der Schauspielerin und Sängerin Cora Chilcott."

        val enriched = eventPage.enrich(card, Jsoup.parse(yesticketPage("<p>$text</p>"), baseUrl)).shouldNotBeNull()

        enriched.eventType shouldBe EventType.SHOW.name
        enriched.artists.map { it.name to it.role } shouldBe listOf("Hartmut Behrsing" to ArtistRole.SUPPORT)
    }

    @Test
    fun `types a night whose text opens on a Kabarettist as comedy and bills nobody from a poet's title`() {
        // Event 17433: the title opens with the poet, and the performer sits in its tail.
        val card = scrapeCards(listOf("Joachim Ringelnatz lebt: H. D. Kühn bringt den großen Dichter auf die Bühne")).single()
        val text =
            "Der Berliner Kabarettist H. D. Kühn präsentiert in seiner Rolle als literarische Dame ausgewählte Texte des " +
                "Schriftstellers, Kabarettisten und Malers Joachim Ringelnatz."

        val enriched = eventPage.enrich(card, Jsoup.parse(yesticketPage("<p>$text</p>"), baseUrl)).shouldNotBeNull()

        card.eventType shouldBe EventType.CONCERT.name
        enriched.eventType shouldBe EventType.COMEDY.name
        enriched.artists.shouldBeEmpty()
    }

    @Test
    fun `bills the Kabarettistin a comedy night's text introduces`() {
        val card = scrapeCards(listOf("Anna Muster: Alles halb so wild")).single()
        val text = "Die Kabarettistin Anna Muster kommt mit ihrem neuen Programm. Anna Muster singt auch."

        val enriched = eventPage.enrich(card, Jsoup.parse(yesticketPage("<p>$text</p>"), baseUrl)).shouldNotBeNull()

        enriched.eventType shouldBe EventType.COMEDY.name
        enriched.artists.map { it.name } shouldBe listOf("Anna Muster")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cabaretInPassing")
    fun `keeps a concert whose text names cabaret only after its first sentence`(
        title: String,
        text: String
    ) {
        val card = scrapeCards(listOf(title)).single()

        eventPage
            .enrich(card, Jsoup.parse(yesticketPage(text), baseUrl))
            .shouldNotBeNull()
            .eventType shouldBe EventType.CONCERT.name
    }

    @Test
    fun `bills a reading's name title the text repeats, and nobody on an open stage`() {
        val reading = scrapeCards(listOf("Jakob Muster – Lesebühne am Garbaty")).single()
        val openStage = scrapeCards(listOf("So noch nie – Die offene Lesebühne in Pankow")).single()
        val page = yesticketPage("<p>Jakob Muster liest aus seinem neuen Buch. Die offene Lesebühne lädt ein.</p>")

        reading.eventType shouldBe EventType.READING.name
        reading.artists.shouldBeEmpty()
        eventPage
            .enrich(reading, Jsoup.parse(page, baseUrl))
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe listOf("Jakob Muster")
        eventPage
            .enrich(openStage, Jsoup.parse(page, baseUrl))
            .shouldNotBeNull()
            .artists
            .shouldBeEmpty()
    }

    @Test
    fun `bills no theatre format that heads a comedy title`() {
        // Event 17422.
        val card = scrapeCards(listOf("Improtheater – Im Freien Fall")).single()
        val page = yesticketPage("<p>Improtheater ist Theater ohne Drehbuch.</p>")

        val enriched = eventPage.enrich(card, Jsoup.parse(page, baseUrl)).shouldNotBeNull()

        enriched.eventType shouldBe EventType.COMEDY.name
        enriched.artists.shouldBeEmpty()
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("reportedConcerts", "earlierConcerts", "laterConcerts", "issue6365Concerts", "issue6376Concerts")
    fun `bills only the act the event page's text repeats`(
        event: String,
        title: String,
        text: String,
        expected: List<String>
    ) {
        val card = scrapeCards(listOf(title)).single()

        withClue("event $event") {
            eventPage
                .enrich(card, Jsoup.parse(yesticketPage("<p>$text</p>"), baseUrl))
                .shouldNotBeNull()
                .artists
                .map { it.name } shouldBe expected
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("issue6365Pages")
    fun `bills the acts of the event pages a genre title, a shouted band and a plus bill came from`(
        title: String,
        fixture: String,
        expected: List<String>
    ) {
        val card = scrapeCards(listOf(title)).single()

        eventPage
            .enrich(card, fixtureDocument("zimmer16/$fixture", card.sourceUrl))
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe expected
    }

    @Test
    fun `bills an act and the band it plays with, and not the programme name the text calls no concert`() {
        val card = scrapeCards(listOf("Cello Storm - Christian Grosselfinger mit 5 Seconds to Move")).single()

        eventPage
            .enrich(card, fixtureDocument("zimmer16/yesticket-cello-storm.html", card.sourceUrl))
            .shouldNotBeNull()
            .artists
            .map { it.name to it.role } shouldBe
            listOf("Christian Grosselfinger" to ArtistRole.HEADLINER, "5 Seconds to Move" to ArtistRole.SUPPORT)
    }

    @Test
    fun `adds the time, the end, the price and the full text from the event page`() {
        val bourbon = events.first { it.title == "Claude Bourbon" }

        val enriched = eventPage.enrich(bourbon, fixtureDocument("zimmer16/yesticket-claude-bourbon.html", bourbon.sourceUrl)).shouldNotBeNull()

        enriched.startTime shouldBe LocalTime.of(20, 0)
        enriched.endDate shouldBe LocalDate.of(2026, 10, 10)
        enriched.endTime shouldBe LocalTime.of(22, 0)
        enriched.priceBoxOffice shouldBe BigDecimal("14.00")
        enriched.soldOut shouldBe false
        enriched.imageUrl shouldBe bourbon.imageUrl
        enriched.artists.map { it.name } shouldBe listOf("Claude Bourbon")
        val text = enriched.description.shouldNotBeNull()
        text shouldStartWith "Es ist nicht einfach"
        text shouldContain "spanischer Gitarre."
        text shouldNotContain "Hinweis"
    }

    @Test
    fun `keeps the paragraphs, an act's own line and its emphasis, and bills from the plain text`() {
        val card = scrapeCards(listOf("Thomas MacMillan – Folk")).single()
        // Event 17428: the act heads its paragraph in italics, on a line of its own.
        val paragraphs =
            "<p>Ein Doppelkonzert.</p>\n<p><em>Thomas MacMillan</em>\nDer aus Nordengland stammende Songwriter.</p>\n" +
                "<p><em>Francesca &amp; Francesco</em>\nItalian Classics.</p>"

        val enriched = eventPage.enrich(card, Jsoup.parse(yesticketPage(paragraphs), baseUrl)).shouldNotBeNull()

        enriched.description shouldBe
            "Ein Doppelkonzert.\n\n_Thomas MacMillan_\nDer aus Nordengland stammende Songwriter.\n\n_Francesca & Francesco_\nItalian Classics."
        enriched.artists.map { it.name } shouldBe listOf("Thomas MacMillan")
    }

    @Test
    fun `marks a sold-out night`() {
        val zillmer = events.first { it.title == "Arno Zillmer" }

        eventPage.enrich(zillmer, fixtureDocument("zimmer16/yesticket-arno-zillmer.html", zillmer.sourceUrl)).shouldNotBeNull().soldOut shouldBe true
    }

    @Test
    fun `stores a free night at 0 euros but not a pay-what-you-want one`() {
        val lesebuehne = events.first { it.title.startsWith("So noch nie") }

        val free = eventPage.enrich(lesebuehne, Jsoup.parse(yesticketPage("<p>Eintritt frei</p>"), baseUrl)).shouldNotBeNull()
        free.free shouldBe true
        free.priceNote.shouldBeNull()
        val payWhatYouWant = eventPage.enrich(lesebuehne, Jsoup.parse(yesticketPage("<p>Eintritt frei, but pay what you want</p>"), baseUrl)).shouldNotBeNull()
        payWhatYouWant.free shouldBe false
        payWhatYouWant.priceBoxOffice shouldBe lesebuehne.priceBoxOffice
        payWhatYouWant.priceNote shouldBe "Eintritt frei, but pay what you want"
        payWhatYouWant.description shouldBe "Eintritt frei, but pay what you want"
    }

    @Test
    fun `notes only the pay-what-you-want sentence, and only on a 0 euro night`() {
        val lesebuehne = events.first { it.title.startsWith("So noch nie") }
        val text = "<p>Für Künstler ab 19:00 Uhr geöffnet. Eintritt frei, pay what you want. Bringt Texte mit!</p><p>Moderation: Lothar</p>"

        eventPage.enrich(lesebuehne, Jsoup.parse(yesticketPage(text), baseUrl)).shouldNotBeNull().priceNote shouldBe "Eintritt frei, pay what you want."
        val priced = eventPage.enrich(lesebuehne, Jsoup.parse(yesticketPage(text, price = "8.00"), baseUrl)).shouldNotBeNull()
        priced.priceBoxOffice shouldBe BigDecimal("8.00")
        priced.priceNote.shouldBeNull()
    }

    @Test
    fun `yields nothing for an event page without its JSON-LD`() {
        eventPage.enrich(events.first(), Jsoup.parse("<html><body></body></html>", baseUrl)).shouldBeNull()
        Zimmer16OverviewPageScraper().scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    private fun yesticketPage(
        paragraphs: String,
        price: String = "0.00"
    ): String =
        """
        <script type="application/ld+json">
        {"@context": "https://schema.org", "@type": "Event", "startDate": "2026-10-26T19:30:00",
         "offers": {"@type": "Offer", "price": "$price", "priceCurrency": "EUR"}}
        </script>
        <div class="spacer--C">$paragraphs</div>
        """.trimIndent()

    private fun scrapeCards(titles: List<String>) = Zimmer16OverviewPageScraper().scrape(Jsoup.parse(cards(titles), baseUrl), baseUrl)

    private fun cards(titles: List<String>): String =
        titles.withIndex().joinToString("") { (day, title) ->
            """
            <a href="https://www.yesticket.org/event/de/card-${day + 1}-erwachsene/">
              <div class="ytp-event-card">
                <span class="ytp-event-card-month">Nov.</span><span class="ytp-event-card-day">${day + 1}</span>
                <span class="ytp-event-card-year">2026</span>
                <strong class="ytp-event-card-title">$title (Erwachsene)</strong>
              </div>
            </a>
            """.trimIndent()
        }

    @Test
    fun `marks the children's page cards for children, as shows, and leaves the homepage unmarked`() {
        childrens shouldHaveSize 24
        childrens.all { it.isForChildren && it.forChildrenPhrase == "(Kinder)" } shouldBe true
        childrens.none { it.title.endsWith("(Kinder)") } shouldBe true
        childrens.map { it.eventType }.distinct() shouldBe listOf(EventType.SHOW.name)
        childrens.first().title shouldBe "Wusel und der goldene Ring – Theater Katinchen"
        events.none { it.isForChildren } shouldBe true
    }

    private companion object {
        /** Event 13395, and a concert whose second sentence introduces a Kabarettist. */
        @JvmStatic
        fun cabaretInPassing(): List<Arguments> =
            listOf(
                Arguments.of(
                    "Friederike Ziegler, Zieh Dich aus Petronella",
                    "<p>Friederike Ziegler singt Lieder der Zwanziger.</p><p>Sie erzählt von den Cabarets und dem Cabaret-Zirkus.</p>"
                ),
                Arguments.of("Steffen Jung", "<p>Steffen Jung spielt Gitarre. Der Kabarettist Max Muster liest dazu.</p>")
            )

        val TYPED_TITLES =
            listOf(
                "Improtheater – Im Freien Fall",
                "A CHRISTMAS CAROL – eine literarisch-musikalische Spook Show, Maria Jamborsky",
                "Showcase Trio Berlin",
                "Le Tomboy Release Tour, The Murk Prince"
            )

        /** The reported titles of #4829 and a sentence of their event page's text. */
        @JvmStatic
        fun reportedConcerts(): List<Arguments> =
            listOf(
                Arguments.of("13387", "Weihnachtsgeflüster & Saitenklang, Tom Kahler", "Tom Kahler, gelernter Schauspieler, lädt ein.", listOf("Tom Kahler")),
                Arguments.of(
                    "13389",
                    "Für immer Weihnachten? Manfred Maurenbrecher Solo",
                    "Manfred Maurenbrecher fährt an diesem Abend auf, was es zu entdecken gibt.",
                    listOf("Manfred Maurenbrecher")
                ),
                Arguments.of(
                    "13390",
                    "Lenya träumt vom Broadway, Eine Hommage an Lotte Lenya",
                    "Der musikalische Vortragsabend erzählt das Leben von Lotte Lenya.",
                    emptyList<String>()
                ),
                Arguments.of(
                    "13393",
                    "Ja, Schatz. … und andere Kompromisse Julia Alsheimer",
                    "Mit urkomischen Geschichten gibt Julia Alsheimer Antworten auf alle Beziehungsfragen.",
                    listOf("Julia Alsheimer")
                ),
                Arguments.of("13394", "Stormy Saturdays – Bock auf Rock?", "Stormy Saturdays spielen bekannte Hits.", listOf("Stormy Saturdays")),
                Arguments.of(
                    "13395",
                    "Friederike Ziegler, Zieh Dich aus Petronella",
                    "… ist nicht nur ein Song von Tucholsky, interpretiert von Friederike Ziegler (Schauspielerin).",
                    listOf("Friederike Ziegler")
                ),
                Arguments.of("13397", "saxyarpa – klingt himmlisch und groovt wie Hölle", "Gleich, ob saxyarpa eigene Songs spielen.", listOf("saxyarpa")),
                Arguments.of(
                    "13398",
                    "Tobias Panwitz Folksong-Reisen",
                    "Seit Jahren gehört Tobias Panwitz zum Kern der Folk-Szene.",
                    listOf("Tobias Panwitz")
                ),
                Arguments.of(
                    "13400",
                    "between the trees and me",
                    "Das Berliner Duo „between the trees and me“ webt mit zwei Stimmen.",
                    listOf("between the trees and me")
                ),
                Arguments.of("13401", "Stolzmann & friends", "Stolzmann & friends ist mehr als nur eine Band.", listOf("Stolzmann & friends")),
                Arguments.of(
                    "13404",
                    "A CHRISTMAS CAROL – eine literarisch-musikalische Spook Show, Maria Jamborsky",
                    "Der Abend zitiert das historische Genre der \"Spook Show\".",
                    emptyList<String>()
                )
            )

        /** Events 17536, 17427 and 17428 (#6365), each with its saved YesTicket page. */
        @JvmStatic
        fun issue6365Pages(): List<Arguments> =
            listOf(
                Arguments.of("Bluegrass", "yesticket-bluegrass.html", emptyList<String>()),
                Arguments.of("WEDDING KLEZMER", "yesticket-wedding-klezmer.html", listOf("WEDDING KLEZMER")),
                Arguments.of(
                    "\"concert double\" Thomas MacMillan + Francesca & Francesco",
                    "yesticket-concert-double.html",
                    listOf("Thomas MacMillan", "Francesca & Francesco")
                )
            )

        /** The guards beside #6365: a one-word title inside a longer name, a genre, a shouted band and a plus bill. */
        @JvmStatic
        fun issue6365Concerts(): List<Arguments> =
            listOf(
                Arguments.of(
                    "7167",
                    "\"concert double\" lowladder + Closed Captions",
                    "„concert double“ präsentiert: lowladder spielt zuerst, danach Closed Captions.",
                    listOf("lowladder", "Closed Captions")
                ),
                Arguments.of(
                    "a plus bill whose text names one side",
                    "Anna Berg + Lukas Stein",
                    "Anna Berg spielt.",
                    emptyList<String>()
                ),
                Arguments.of(
                    "a plus bill whose duo the text names only by its members",
                    "Thomas MacMillan + Francesca & Francesco",
                    "Thomas MacMillan spielt. Francesca singt, Francesco spielt Gitarre.",
                    listOf("Thomas MacMillan", "Francesca", "Francesco")
                )
            )

        /** The reported titles of #6267: a shouted one-word act, and a programme name the text repeats beside the act. */
        @JvmStatic
        fun laterConcerts(): List<Arguments> =
            listOf(
                Arguments.of(
                    "17425",
                    "DILIAN – THE VOICE OF LOVE",
                    "DILIAN präsentiert sein Konzertprogramm mit ausschließlich eigenen Songs.",
                    listOf("DILIAN")
                ),
                Arguments.of(
                    "17426",
                    "Variations of me - Angelika Laitenberger",
                    "Angelika Laitenberger ist musikalisch vielseitig. Variations of me vereint die unterschiedlichen Facetten.",
                    listOf("Angelika Laitenberger")
                ),
                Arguments.of(
                    "a shouted act the text does not repeat",
                    "DILIAN – THE VOICE OF LOVE",
                    "Dilian präsentiert sein Konzertprogramm.",
                    emptyList<String>()
                ),
                Arguments.of(
                    "a shouted act after a comma",
                    "Liederabend, DILIAN",
                    "DILIAN singt.",
                    emptyList<String>()
                ),
                Arguments.of(
                    "a one-word title the text names only inside a longer band name",
                    "Rotlicht",
                    "Heute spielen „Rotlicht Express“ aus Leipzig.",
                    emptyList<String>()
                ),
                Arguments.of("a one-word genre title the text repeats", "Bluegrass", "Bluegrass ist Ausgangspunkt für Neues.", emptyList<String>()),
                Arguments.of(
                    "a shouted two-word band the text repeats only in lower case",
                    "WEDDING KLEZMER",
                    "Dieser Musik widmet sich Wedding Klezmer mit Leidenschaft.",
                    emptyList<String>()
                ),
                Arguments.of(
                    "two capitalised sides the text repeats",
                    "Anna Berg - Lukas Stein",
                    "Anna Berg und Lukas Stein spielen.",
                    emptyList<String>()
                )
            )

        /** The guards beside event 17540 (#6376): a `mit` bill, and a side the text calls a format. */
        @JvmStatic
        fun issue6376Concerts(): List<Arguments> =
            listOf(
                Arguments.of(
                    "a mit bill whose first part is one programme word",
                    "Lieder mit Hans Müller",
                    "Lieder und Hans Müller am Klavier.",
                    listOf("Hans Müller")
                ),
                Arguments.of("a mit bill with a common noun", "Anna Berg mit Band", "Anna Berg spielt mit Band.", listOf("Anna Berg")),
                Arguments.of("a mit bill whose band the text does not repeat", "Anna Berg mit Lukas Stein", "Anna Berg spielt.", listOf("Anna Berg")),
                Arguments.of(
                    "a dash side the text calls an evening",
                    "Herbstlaub - Anna Berg",
                    "Herbstlaub ist ein Abend voller Lieder. Anna Berg singt.",
                    listOf("Anna Berg")
                ),
                Arguments.of(
                    "a dash side the text calls a band",
                    "Stormy Saturdays – Bock auf Rock?",
                    "Stormy Saturdays ist eine Band aus Pankow.",
                    listOf("Stormy Saturdays")
                )
            )

        /** Earlier production titles (#3164) and the guards beside them. */
        @JvmStatic
        fun earlierConcerts(): List<Arguments> =
            listOf(
                Arguments.of("7194", "Soundtrack to Sunset, Landmusik", "Denn „Landmusik“ meint auch das ländliche Leben.", emptyList<String>()),
                Arguments.of("7197", "Le Tomboy Release Tour, The Murk Prince", "Le Tomboy ist das Album von The Murk Prince.", listOf("The Murk Prince")),
                Arguments.of("7206", "Lea Willms and MUD/O", "Lea Willms singt. MUD/O ist eine Band aus Warschau.", listOf("Lea Willms", "MUD/O")),
                Arguments.of(
                    "9094",
                    "Grand Cinema Jens Saleh und Oliver Bostroem",
                    "Jens Saleh spielt Gitarre, Oliver Bostroem Saxophon.",
                    emptyList<String>()
                ),
                Arguments.of("7182", "Jörg Bobrik: Folk – Blues – Americana", "Jörg Bobrik spielt Folk und Blues.", listOf("Jörg Bobrik")),
                Arguments.of("the open stage", "Offene Bühne", "Die Offene Bühne ist das Beste am Montag.", emptyList<String>()),
                Arguments.of(
                    "an act the text does not repeat",
                    "Calum Baird – Scottish Singer-Songwriter Live",
                    "Ein Abend aus Schottland.",
                    emptyList<String>()
                )
            )
    }
}
