package de.norm.events.scraper.hausdersinne

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class HausDerSinneApiScraperTest {
    private val scraper = HausDerSinneApiScraper()

    private val fixture = fixtureText("hausdersinne/hausdersinne-events.json")

    private val page by lazy { scraper.scrapePage(fixture) }

    private fun event(slug: String) = page.events.single { it.sourceId == "haus_der_sinne:$slug" }

    private fun acts(slug: String) = event(slug).artists.map { it.name to it.role }

    /** The fixture's About Aphrodite concert alone, with [categories] in place of its own. */
    private fun aphroditeAs(vararg categories: String) =
        JsonMapper().let { mapper ->
            val root = mapper.readTree(fixture) as ObjectNode
            val events = root.withArray("events")
            val night = events.first { it.path("slug").asString() == "about-aphrodite" } as ObjectNode
            night.withArray("categories").apply {
                removeAll()
                categories.forEach { addObject().put("name", it) }
            }
            events.removeAll()
            events.add(night)
            scraper.scrapePage(mapper.writeValueAsString(root)).events
        }

    @Test
    fun `keeps the stage and the milongas, and drops the classes, the prácticas and the closure notice`() {
        page.events shouldHaveSize 16
        page.nextPageUrl.shouldBeNull()
        page.events
            .map { it.eventType }
            .groupingBy { it }
            .eachCount() shouldBe
            mapOf("PARTY" to 5, "CONCERT" to 6, "READING" to 4, "EXHIBITION" to 1)
        page.events.filter { it.title.contains("Unterricht") || it.title.startsWith("Sentidos") || it.title.contains("Neujahrspause") }.shouldBeEmpty()
    }

    @Test
    fun `maps a milonga with its DJs`() {
        val milonga = event("milonga-pista-doble-mit-den-djs-juliana-neo-und-maria-august-traditional")

        milonga.title shouldBe "Milonga Pista Doble mit den DJs Juliana (Neo) und Maria August (traditional)"
        milonga.eventType shouldBe "PARTY"
        milonga.eventDate shouldBe LocalDate.of(2027, 2, 5)
        milonga.startTime shouldBe LocalTime.of(21, 0)
        milonga.endDate shouldBe LocalDate.of(2027, 2, 6)
        milonga.endTime shouldBe LocalTime.of(2, 0)
        milonga.sourceUrl shouldBe "https://hausdersinne-berlin.de/event/milonga-pista-doble-mit-den-djs-juliana-neo-und-maria-august-traditional/"
        milonga.imageUrl shouldBe
            "https://hausdersinne-berlin.de/wp-content/uploads/2024/02/Orange-DJ-Join-And-Dance-Party-Instagram-Post-Facebook-Titelbilder-10.jpg"
        milonga.pricePresale shouldBe BigDecimal("12")
        milonga.priceNote shouldBe "12 € – 14 €"
        milonga.free shouldBe false
        milonga.artists shouldContainExactly
            listOf(
                ScrapedArtist(name = "Juliana", role = ArtistRole.DJ, titleDerived = true),
                ScrapedArtist(name = "Maria August", role = ArtistRole.DJ, titleDerived = true)
            )
    }

    @Test
    fun `bills a live milonga's band and its DJ`() {
        acts("live-milonga-orquesta-de-senoritas-aus-rosario-argentinien-und-djingo-neo-trad-mix") shouldContainExactly
            listOf("Orquesta de Señoritas" to ArtistRole.HEADLINER, "DJingo" to ArtistRole.DJ)
        acts("live-milonga-ensemble-tangocito-berlin-dj-uw-neo-trad-mix") shouldContainExactly
            listOf("Ensemble Tangocito Berlin" to ArtistRole.HEADLINER, "UW" to ArtistRole.DJ)
        event("live-milonga-ensemble-tangocito-berlin-dj-uw-neo-trad-mix").eventType shouldBe "CONCERT"
    }

    @Test
    fun `bills a concert's acts after mit, or its head before a colon or a dash`() {
        acts("the-secret-sessions-vol-7-mit-power-muesli-of-death-synthpoptroubadour-zofia-charchan").map { it.first } shouldContainExactly
            listOf("Power Müsli of Death", "SynthPopTroubadour", "Zofia Charchan")
        acts("swingparty-mit-der-berlin-jive-company-3").map { it.first } shouldContainExactly listOf("Berlin Jive Company")
        acts("about-aphrodite").map { it.first } shouldContainExactly listOf("About Aphrodite")
        acts("bernardo-monk-tango-cuarteto-meisterwerke-zwischen-tango-jazz-konzert-25-jahre-tango-passion").map { it.first } shouldContainExactly
            listOf("Bernardo Monk Tango Cuarteto")
    }

    @Test
    fun `types a reading by its category before the concert and the tango it also files`() {
        val reading = event("tango-vicioso-eine-musikalische-lesung")

        reading.eventType shouldBe "READING"
        reading.pricePresale shouldBe BigDecimal("15")
        reading.priceNote.shouldBeNull()
        reading.artists.shouldBeEmpty()
        event("a-schwoazzes-gebiss-hochenergie-lyrik-von-dada-bis-mundart-poetry-punk").eventType shouldBe "READING"
    }

    @Test
    fun `bills a Lesebühne's readers and its star guest`() {
        acts("rakete-2000-lesebuehne-mit-mareike-barmeyer-lea-streisand-jacinta-nandi-insa-sanders-eva-mirasol-stargast-moses-wolff") shouldContainExactly
            listOf("Mareike Barmeyer", "Lea Streisand", "Jacinta Nandi", "Insa Sanders", "Eva Mirasol").map { it to ArtistRole.HEADLINER } +
            ("Moses Wolff" to ArtistRole.GUEST)
    }

    @Test
    fun `bills a Lesebühne's crew and the guest after zu Gast ist`() {
        acts("die-brauseboys-lesebuehne-52") shouldContainExactly listOf("Die Brauseboys" to ArtistRole.HEADLINER, "George Leitenberger" to ArtistRole.GUEST)
    }

    @Test
    fun `bills a reading's head when the text opens with it in quotes`() {
        acts("a-schwoazzes-gebiss-hochenergie-lyrik-von-dada-bis-mundart-poetry-punk") shouldContainExactly
            listOf("A Schwoazzes Gebiss" to ArtistRole.HEADLINER)
    }

    @Test
    fun `keeps the flea-market milonga with the DJ its prose names, and a vernissage as an exhibition`() {
        val flohmarkt = event("flohmarkt-milonga-stoebern-entdecken-verkaufen-und-tanzen")
        flohmarkt.eventType shouldBe "PARTY"
        flohmarkt.pricePresale.shouldBeNull()
        flohmarkt.free shouldBe false
        flohmarkt.artists shouldContainExactly listOf(ScrapedArtist(name = "Juliana", role = ArtistRole.DJ))

        val vernissage = event("vernissage-ellen-ernst-berlin-zwischen-stadtwelten-und-zeitbruecken")
        vernissage.eventType shouldBe "EXHIBITION"
        vernissage.description!! shouldStartWith "Wie kann Bewegung im Bild erlebbar werden?"
    }

    @Test
    fun `drops Avada's YouTube consent box and keeps the text around it`() {
        page.events.mapNotNull { it.description }.forEach {
            it shouldNotContain "Einwilligung"
            it shouldNotContain "Akzeptieren"
        }
        event("milonga-pista-doble-mit-den-djs-juliana-neo-und-maria-august-traditional").description!! shouldContain "Hier geht’s zum Trailer:"
        event("live-milonga-orquesta-de-senoritas-aus-rosario-argentinien-und-djingo-neo-trad-mix").description!! shouldContain "Drum herum legt DJingo"
    }

    @Test
    fun `keys each date of a weekly milonga apart`() {
        page.events.map { it.sourceId }.distinct() shouldHaveSize page.events.size
    }

    @Test
    fun `drops a class or a práctica whatever else it files`() {
        aphroditeAs("Tango", "Workshop/Tanzunterricht").shouldBeEmpty()
        aphroditeAs("Tango Práctica", "Tanz").shouldBeEmpty()
        aphroditeAs().shouldBeEmpty()
        aphroditeAs("Tango", "Tanz").single().eventType shouldBe "PARTY"
        aphroditeAs("Flohmarkt").single().run {
            eventType shouldBe "OTHER"
            typeIsFallback shouldBe true
        }
    }
}
