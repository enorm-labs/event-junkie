package de.norm.events.scraper.buergerhausneuenhagen

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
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
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate

/** Unit tests for [BuergerhausNeuenhagenEventPageScraper], against saved event pages. */
class BuergerhausNeuenhagenEventPageScraperTest {
    private val scraper = BuergerhausNeuenhagenEventPageScraper()

    private fun row(
        title: String,
        type: EventType = EventType.CONCERT
    ) = ScrapedEvent(
        title = title,
        eventType = type.name,
        typeIsFallback = true,
        eventDate = LocalDate.of(2026, 12, 20),
        sourceUrl = "$BASE/veranstaltungen/1/x",
        sourceId = "buergerhaus_neuenhagen:1"
    )

    private fun read(
        name: String,
        title: String,
        type: EventType = EventType.CONCERT
    ) = scraper
        .enrich(
            row(title, type),
            fixtureDocument("buergerhausneuenhagen/buergerhaus-neuenhagen-$name.html", "$BASE/veranstaltungen/1/x")
        ).shouldNotBeNull()

    private fun isForChildren(event: ScrapedEvent) = event.features.any { it.feature == EventFeature.FOR_CHILDREN }

    @Test
    fun `a concert takes the text, the promoter, the ticket shop and the large image from its page`() {
        val event = read("kunze", "Heinz Rudolf Kunze - Konzert")

        event.description.shouldNotBeNull() shouldStartWith "Das sagt der Richtige - Live Solo"
        event.promoters shouldBe listOf("MB-Konzerte GmbH")
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.reservix.de/"
        event.imageUrl shouldBe "https://fotos.verwaltungsportal.de/events/2/8/5/9/1/9/5/gross/250701-Heinz-Rudolf-Kunze-Creator-Rene-Gaens.webp"
        event.artists.map { it.name } shouldBe listOf("Heinz Rudolf Kunze")
        event.free shouldBe false
        isForChildren(event) shouldBe false
    }

    @Test
    fun `a free screening for Kita children is free and for children`() {
        val event = read("kurzfilmtag", "Kurzfilmtag - Film ab!", EventType.SCREENING)

        event.free shouldBe true
        isForChildren(event) shouldBe true
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `a puppet show recommended for children from three is for children`() {
        isForChildren(read("pittiplatsch", "Pittiplatsch im Zauberwald")) shouldBe true
    }

    @Test
    fun `a puppet theatre is for children`() {
        val event =
            scraper.enrich(
                row("Tränkler's Puppentheater – Kasper und der verzauberte Weihnachtsmann", EventType.SHOW),
                Jsoup.parse("<div id=single-view-1></div>", BASE)
            )

        isForChildren(event.shouldNotBeNull()) shouldBe true
    }

    @Test
    fun `a travel slide show is not for children`() {
        isForChildren(read("multivisionsshow-norwegen", "Multivisionsshow Norwegen Hurtigruten", EventType.READING)) shouldBe false
    }

    @Test
    fun `a page without an event is null`() {
        scraper.enrich(row("x"), Jsoup.parse("<main></main>", BASE)).shouldBeNull()
    }

    @ParameterizedTest(name = "{0} bills {1}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Heinz Rudolf Kunze - Konzert|Heinz Rudolf Kunze",
            "Dirk Michaelis - Weihnachtstournee 2027|Dirk Michaelis",
            "FOREVER QUEEN - performed by Queen Alive|Queen Alive",
            "Frauentag-Spezial mit den MEDLZ: A cappella mit Power und Nostalgie!|MEDLZ",
            "Die große Schlager Hitparade präsentiert von Maximilian Arland|Maximilian Arland",
            "Die Hommage an UDO JÜRGENS - \"Das Konzert mit ALEX PARKER\"|ALEX PARKER",
            "Patricia Kelly – „Blessed Christmas“ – Songs & Stories|Patricia Kelly",
            "Die Udo Lindenberg Tribute Show - Panik Power Band|Panik Power Band",
            "We Salute You - World's biggest Tribute to AC/DC|We Salute You"
        ]
    )
    fun `a concert bills the act before the tour name, or the band named last`(
        title: String,
        act: String
    ) {
        scraper
            .enrich(row(title), Jsoup.parse("<div id=single-view-1></div>", BASE))
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe listOf(act)
    }

    @ParameterizedTest(name = "{1} bills nobody")
    @CsvSource(
        delimiter = '|',
        value = [
            "abba|ABBA - The Concert",
            "tina|TINA - The Rock Legend",
            "k-pop|K-Pop Live! - Die Hits. Die Moves. Die Show."
        ]
    )
    fun `a tribute named after its idol, or a genre for a name, bills nobody (#6503)`(
        fixture: String,
        title: String
    ) {
        read(fixture, title).artists.shouldBeEmpty()
    }

    @Test
    fun `a tribute band with a name of its own keeps its act`() {
        read("mirage", "MIRAGE – Visions Of Fleetwood Mac").artists.map { it.name } shouldBe listOf("MIRAGE")
    }

    @Test
    fun `a band whose text names the idol, not the band, keeps its act`() {
        val page =
            Jsoup.parse(
                """<div id=single-view-1><div id=modern-view-image></div><div>Johnny Cash ist wieder da! Eine Tribute-Show der Extraklasse.</div></div>""",
                BASE
            )

        scraper
            .enrich(row("The Cashbags - The Johnny Cash Show"), page)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe listOf("The Cashbags")
    }

    @ParameterizedTest(name = "{0} bills nobody")
    @ValueSource(
        strings = [
            "Magic Gregorian Night",
            "The Whitney Houston Story",
            "Viva Frida – Eine musikalische Hommage",
            "SCHLAGER TOTAL - Die große deutsche Hitparade",
            "Nuvole Bianche - The Einaudi Experience - Original Tribute from Italy"
        ]
    )
    fun `a touring production bills no act (#6527)`(title: String) {
        scraper
            .enrich(row(title), Jsoup.parse("<div id=single-view-1></div>", BASE))
            .shouldNotBeNull()
            .artists
            .shouldBeEmpty()
    }

    @ParameterizedTest(name = "{0} bills {2}")
    @CsvSource(
        delimiter = '|',
        value = [
            "Die Cowboys - DER WILDE, WILDE WESTEN|CONCERT|Die Cowboys",
            "Kings of Floyd|CONCERT|Kings of Floyd",
            "Golden Ace – Die Magier|SHOW|Golden Ace"
        ]
    )
    fun `an act before a dash keeps its billing (#6527)`(
        title: String,
        type: EventType,
        act: String
    ) {
        scraper
            .enrich(row(title, type), Jsoup.parse("<div id=single-view-1></div>", BASE))
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe listOf(act)
    }

    @Test
    fun `a production whose text names its ensemble bills the ensemble (#6527)`() {
        val page =
            Jsoup.parse(
                """<div id=single-view-1><div id=modern-view-image></div><div>Weihnachten wird es wieder.
                |Ein Familienmusical von MONIKA EHRHARDT und REINHARD LAKOMY mit dem REINHARD LAKOMY-Ensemble</div></div>
                """.trimMargin(),
                BASE
            )

        scraper
            .enrich(row("Der Traumzauberbaum - Herr Kellerstaub rettet Weihnachten", EventType.SHOW), page)
            .shouldNotBeNull()
            .artists
            .map { it.name to it.role } shouldBe listOf("Reinhard Lakomy-Ensemble" to ArtistRole.HEADLINER)
    }

    @Test
    fun `a children's concert played by puppets bills no act (#6527)`() {
        read("pittiplatsch", "Pittiplatsch im Zauberwald").artists.shouldBeEmpty()
    }

    @Test
    fun `a ventriloquist's show for adults keeps its act`() {
        val page =
            Jsoup.parse(
                """<div id=single-view-1><div id=modern-view-image></div><div>Wenn Bauchredner Roy Reinker die Bühne betritt, geraten nicht
                |nur seine Puppen außer Kontrolle. Ein rasender Mix aus Comedy, Puppenspiel und Technik.</div></div>
                """.trimMargin(),
                BASE
            )

        scraper
            .enrich(row("Roy Reinker - Irre Zeiten - Wenn Puppen am Zeiger drehen"), page)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe listOf("Roy Reinker")
    }

    @Test
    fun `the house's own jam night bills nobody`() {
        val event = scraper.enrich(row("Jazz und Jam im Bürgerhaus - Swing und Latin Jazz vom Feinsten"), Jsoup.parse("<div id=single-view-1></div>", BASE))

        event.shouldNotBeNull().artists.shouldBeEmpty()
    }

    @Test
    fun `a party bills the DJ of its title as main act and the warm-up of its text as support (#6520)`() {
        val event = read("dance-deluxe", "DANCE DELUXE mit DJ Thomas Lizzara", EventType.PARTY)

        event.artists.map { it.name to it.role } shouldBe
            listOf("DJ Thomas Lizzara" to ArtistRole.HEADLINER, "DJ RIC´OH" to ArtistRole.SUPPORT)
    }

    @Test
    fun `a warm-up after a colon runs to the next and`() {
        val page = Jsoup.parse("<div id=single-view-1><div id=modern-view-image></div><div>WARM-UP: DJ Anna und Tanz bis spät</div></div>", BASE)

        scraper
            .enrich(row("Disco Night mit DJ Ben, live!", EventType.PARTY), page)
            .shouldNotBeNull()
            .artists
            .map { it.name to it.role } shouldBe listOf("DJ Ben" to ArtistRole.HEADLINER, "DJ Anna" to ArtistRole.SUPPORT)
    }

    @Test
    fun `a party that names no DJ bills nobody`() {
        scraper
            .enrich(row("Ü30 Party im Bürgerhaus", EventType.PARTY), Jsoup.parse("<div id=single-view-1></div>", BASE))
            .shouldNotBeNull()
            .artists
            .shouldBeEmpty()
    }

    @Test
    fun `a text that lists a band's musicians with their instruments bills none of them (#6520)`() {
        read("jazz-und-jam", "Jazz und Jam im Bürgerhaus - Swing und Latin Jazz vom Feinsten").artists.shouldBeEmpty()
    }

    private companion object {
        const val BASE = "https://www.buergerhaus-neuenhagen.de"
    }
}
