package de.norm.events.scraper.bigfeeling

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [BigFeelingEventPageScraper] and [bigFeelingBilling], against saved event pages. */
class BigFeelingEventPageScraperTest {
    private val scraper = BigFeelingEventPageScraper()

    private fun row(
        title: String,
        url: String,
        type: EventType = EventType.CONCERT,
        soldOut: Boolean = false
    ) = ScrapedEvent(
        title = title,
        eventType = type.name,
        eventDate = LocalDate.of(2026, 12, 23),
        sourceUrl = url,
        sourceId = "s_arena_bernau:x",
        soldOut = soldOut
    )

    private fun read(
        name: String,
        title: String,
        url: String,
        type: EventType = EventType.CONCERT
    ) = scraper.enrich(row(title, url, type), fixtureDocument("bigfeeling/bigfeeling-$name.html", url)).shouldNotBeNull()

    @Test
    fun `an arena concert takes the doors, subtitle, text, outside shop and the act after mit`() {
        val event = read("oxo-86", "Weihnachtsmarkt mit der Familie OXO 86", "https://arena-bernau.de/de/event/weihnachtsmarkt-mit-der-familie-oxo-86")

        event.doorsTime shouldBe LocalTime.of(18, 30)
        event.subtitle shouldBe "30 Jahre OXO 86"
        event.description.shouldNotBeNull() shouldStartWith "Oha!"
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.bernaupunkrockleague.de/"
        event.pricePresale.shouldBeNull()
        event.artists.map { it.name } shouldBe listOf("OXO 86")
    }

    @Test
    fun `a Stadthalle show sells its own tickets and prints a from price`() {
        val url = "https://www.stadthalle-am-steintor.de/de/event/variete-show-ein-lebenszeichnen"
        val event = read("variete-show", "Varieté Show - \"Ein Lebenszeichnen\"", url, EventType.SHOW)

        event.pricePresale shouldBe BigDecimal("100.00")
        event.priceNote shouldBe "ab 100,00 €"
        event.ticketUrl shouldBe url
        event.doorsTime shouldBe LocalTime.of(18, 0)
    }

    @Test
    fun `an Ofenhaus concert bills the singer, not her trio`() {
        val event = read("youn-sun-nah", "Youn Sun Nah & Trio", "https://www.bigfeeling-events.de/de/event/youn-sun-nah-trio")

        event.artists.map { it.name } shouldBe listOf("Youn Sun Nah")
        event.subtitle shouldBe "The Voice of Modern Jazz"
    }

    @Test
    fun `the Ausverkauft badge under the title marks the night sold out (event 18069)`() {
        val event = read("magic-gregorian-night", "Magic Gregorian Night", "https://www.stadthalle-am-steintor.de/de/event/magic-gregorian-night")

        event.soldOut shouldBe true
        event.subtitle shouldBe "Klang der Mönche - Gregorian chants meets pop music"
    }

    @Test
    fun `a page without the badge keeps the card title's sold-out signal, and adds none of its own`() {
        val url = "https://arena-bernau.de/de/event/weihnachtsmarkt-mit-der-familie-oxo-86"
        val page = fixtureDocument("bigfeeling/bigfeeling-oxo-86.html", url)
        val title = "Weihnachtsmarkt mit der Familie OXO 86"

        scraper.enrich(row(title, url, soldOut = true), page).shouldNotBeNull().soldOut shouldBe true
        scraper.enrich(row(title, url), page).shouldNotBeNull().soldOut shouldBe false
    }

    @ParameterizedTest(name = "badge {0} sells out: {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Ausverkauft|true",
            "  AUSVERKAUFT  |true",
            "Restkarten|false",
            "Abgesagt|false",
            "Verlegt|false"
        ],
        ignoreLeadingAndTrailingWhitespace = false
    )
    fun `only an Ausverkauft badge beside the title sells out`(
        badge: String,
        soldOut: Boolean
    ) {
        val html =
            """
            <article class="bf-event-detail"><div class="bf-event-detail__info">
              <h1 class="bf-event-detail__title"><span>Magic Gregorian Night</span></h1>
              <p class="badge badge-warning">$badge</p>
            </div></article>
            """.trimIndent()
        val url = "https://www.stadthalle-am-steintor.de/de/event/x"

        scraper.enrich(row("Magic Gregorian Night", url), Jsoup.parse(html, url)).shouldNotBeNull().soldOut shouldBe soldOut
    }

    @Test
    fun `an Ausverkauft badge away from the title, as on a ticket tier, does not sell out the night`() {
        val html =
            """
            <article class="bf-event-detail">
              <div class="bf-event-detail__info"><h1 class="bf-event-detail__title"><span>Magic Gregorian Night</span></h1></div>
              <div class="bf-event-detail__tickets"><p class="badge">Ausverkauft</p></div>
            </article>
            """.trimIndent()
        val url = "https://www.stadthalle-am-steintor.de/de/event/x"

        scraper.enrich(row("Magic Gregorian Night", url), Jsoup.parse(html, url)).shouldNotBeNull().soldOut shouldBe false
    }

    @Test
    fun `a comedy whose subtitle is a quoted programme bills its title (event 21860)`() {
        fun page(subtitle: String) =
            Jsoup.parse(
                """<article class="bf-event-detail"><div class="bf-event-detail__subtitle"><p class="bf-event__subtitle">$subtitle</p></div>""" +
                    """<div class="bf-event-detail__description"><div class="bf-event__body"><p>Diese Geschichten werde ich erzählen.</p></div></div></article>"""
            )

        fun acts(
            title: String,
            subtitle: String,
            type: EventType = EventType.COMEDY
        ) = scraper.enrich(row(title, "https://www.stadthalle-am-steintor.de/de/event/x", type), page(subtitle)).shouldNotBeNull().artists

        acts("HORST EVERS", "„DASJADAKNÜLLA“") shouldBe listOf(ScrapedArtist("HORST EVERS", ArtistRole.HEADLINER, titleDerived = true))
        acts("HORST EVERS", "Ein Abend voller Geschichten").shouldBeEmpty()
        acts("HORST EVERS", "„DASJADAKNÜLLA“", EventType.CONCERT).map { it.name } shouldBe listOf("HORST EVERS")
        acts("Die große Weihnachtsshow mit allen", "„Festlich“").shouldBeEmpty()
    }

    @Test
    fun `a page without an event is null`() {
        scraper.enrich(row("x", "https://arena-bernau.de/de/event/x"), Jsoup.parse("<main></main>")).shouldBeNull()
    }

    @ParameterizedTest(name = "{0} bills {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Schlagernacht Bernau mit Marianne Rosenberg, Claudia Jung, Marie Reim u.w.|Marianne Rosenberg, Claudia Jung, Marie Reim",
            "Bernau FEIERT w/. DIE ATZEN, MARCAPASOS, VORTEX|DIE ATZEN, MARCAPASOS, VORTEX",
            "Weihnachtsmarkt mit der Familie OXO 86|OXO 86",
            "Tina Tandler & Band|Tina Tandler",
            "SUZI QUATRO|SUZI QUATRO"
        ]
    )
    fun `the billing names the lineup`(
        title: String,
        billing: String
    ) {
        bigFeelingBilling(title) shouldBe billing
    }

    @ParameterizedTest(name = "{0} bills an orchestra: {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Das Brandenburgische Konzertorchester Eberswalde gastiert mit Strauß.|true",
            "Die Berliner Philharmoniker spielen.|true",
            "Musik von Hans Zimmer, gespielt von Orchester und Chor.|false"
        ]
    )
    fun `a classical orchestra is named, and a bare Orchester is not`(
        description: String,
        orchestra: Boolean
    ) {
        billsAnOrchestra(description) shouldBe orchestra
    }

    @ParameterizedTest(name = "{0} names a production: {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Magic Gregorian Night|true",
            "The Whitney Houston Story|true",
            "Wiener Operetten Weihnacht|true",
            "Bridgerton Musik bei Kerzenschein|true",
            "Viva Frida – Eine musikalische Hommage|true",
            "The Magic of Hans Zimmer - The Concert|true",
            "ATEMLOS – deutsche Hits in Sand gemalt|true",
            "Das große Hitfeuerwerk – Die neue Tournee 2027|true",
            "Lieder Vom Wolgastrand|true",
            "Michael Jackson Tribute Live Experience|true",
            "Weihnachtsmarkt mit der Familie OXO 86|false",
            "Schlagernacht Bernau mit Marianne Rosenberg, Claudia Jung, Marie Reim u.w.|false",
            "Tina Tandler & Band|false",
            "NO ANGELS „Christmas In Your Eyes - Live 2027“|false",
            "Lisa Eckhart - Ich war mal wer|false"
        ]
    )
    fun `a production's title bills no act (events 18069, 18070, 18073, 18086, 18064, 18077, 18080, 18087)`(
        title: String,
        production: Boolean
    ) {
        namesAProduction(title) shouldBe production
    }

    @Test
    fun `the text's list of acts is the lineup, a party's DJs too (events 18060, 18058 and 18087)`() {
        fun acts(text: String) = listedActs(text).map { it.name }

        acts("Seid dabei!\n\n● MARIANNE ROSENBERG\n● CLAUDIA JUNG\n● MARIE REIM\n● JOSHVILLE\n● JULIAN DAVID\n\nAlle Sitzplätze") shouldBe
            listOf("MARIANNE ROSENBERG", "CLAUDIA JUNG", "MARIE REIM", "JOSHVILLE", "JULIAN DAVID")
        acts("Vier Acts.\n\n🎧 Felix Kröcher\n🎧 Thomas Schumacher\n🎧 Martin Books\n🎧 Spyke\n\n📅 27. Dezember 2026") shouldBe
            listOf("Felix Kröcher", "Thomas Schumacher", "Martin Books", "Spyke")
        acts("Lieder vom Wolgastrand – Erinnerungen an Ivan Rebroff\nMit Ronny Weiland\n\nEin besonderes Erlebnis.") shouldBe listOf("Ronny Weiland")
        // The hits a party plays are not its acts, and a sentence opening with Mit is no billing.
        acts("mit den größten Hits von:\nCulture Beat ● Scooter ● Snap").shouldBeEmpty()
        acts("Mit seiner außergewöhnlichen Stimme nimmt er sein Publikum mit.").shouldBeEmpty()
    }

    @Test
    fun `a bullet that names an act before a colon bills it, and a fact bullet does not (events 19002 and 18062)`() {
        fun acts(text: String) = listedActs(text).map { it.name }

        acts(
            "Mit dabei: Die Ladiner, Michael Hirte\n\n• Die Ladiner: Das Erfolgsduo aus Südtirol singt.\n\n" +
                "• Michael Hirte: Der „Mann mit der Mundharmonika“ spielt.\n\n• Liane: Der Sonnenschein singt.\n\n" +
                "• Reiner Kirsten: Als Gastgeber führt er durch das Programm.\n\n• Andreas Hastreiter: Er spielt die Steirische."
        ) shouldBe listOf("Die Ladiner", "Michael Hirte", "Liane", "Reiner Kirsten", "Andreas Hastreiter")
        acts("• DIE ATZEN – Die Könige\n• Wann: Samstag, 23. Januar 2027\n• Wo: Sparkassen-Arena Bernau\n• Einlass & Beginn: ab 20:00 Uhr").shouldBeEmpty()
    }

    @Test
    fun `a party page bills the DJs its text lists`() {
        val html =
            """
            <article class="bf-event-detail"><div class="bf-event-detail__description"><div class="bf-event__body">
              <p>Vier Acts.</p><p>🎧 <strong>Felix Kröcher</strong><br>🎧 <strong>Spyke</strong></p>
            </div></div></article>
            """.trimIndent()
        val url = "https://arena-bernau.de/de/event/technoarena-bernau"
        val event = scraper.enrich(row("TECHNOARENA Bernau", url, EventType.PARTY), Jsoup.parse(html, url)).shouldNotBeNull()

        event.artists.map { it.name } shouldBe listOf("Felix Kröcher", "Spyke")
    }

    @Test
    fun `a recurring night's date tail is cut from the title (events 18072 and 18078)`() {
        withoutDateTail("Ü50 Party 01/2027 - 29.01.2027") shouldBe "Ü50 Party"
        withoutDateTail("Ü50 Party 03/2027 12.03.2027") shouldBe "Ü50 Party"
        withoutDateTail("Bernauer FightNight 2027") shouldBe "Bernauer FightNight 2027"
    }

    @Test
    fun `a postponement is cut from the title`() {
        withoutPostponement("Heino - VERSCHOBEN VOM 22.11.2026") shouldBe "Heino"
    }
}
