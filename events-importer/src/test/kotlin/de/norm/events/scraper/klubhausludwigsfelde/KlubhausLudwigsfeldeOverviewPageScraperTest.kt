package de.norm.events.scraper.klubhausludwigsfelde

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.wixFitted
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class KlubhausLudwigsfeldeOverviewPageScraperTest {
    private val scraper = KlubhausLudwigsfeldeOverviewPageScraper()
    private val baseUrl = "https://www.klubhaus-ludwigsfelde.de/programmuebersicht"
    private val events by lazy {
        scraper.scrape(fixtureDocument("klubhausludwigsfelde/klubhausludwigsfelde-programmuebersicht.html", baseUrl), baseUrl)
    }

    private fun event(title: String) = events.single { it.title == title }

    @Test
    fun `reads every record but the book fair, the classical concerts and the cinema`() {
        events shouldHaveSize 20
        val titles = events.map { it.title }
        titles shouldNotContain "WortREICH"
        titles shouldNotContain "Neujahrskonzert"
        titles shouldNotContain "Klassik Populär mit Matthias Glander"
        titles shouldNotContain "Weihnachten wie noch nie"
        titles shouldNotContain "„WARUM ICH – Wolf D. Kroll“"
    }

    @Test
    fun `maps one record fully`() {
        val hirte = event("Weihnachten mit Michael Hirte")

        hirte.subtitle shouldBe "Das Weihnachtskonzert der großen Emotionen"
        hirte.eventType shouldBe EventType.CONCERT.name
        hirte.typeIsFallback shouldBe false
        hirte.eventDate shouldBe LocalDate.of(2026, 12, 15)
        hirte.startTime shouldBe LocalTime.of(15, 0)
        hirte.doorsTime shouldBe LocalTime.of(13, 30)
        hirte.room shouldBe "Saal"
        hirte.pricePresale shouldBe BigDecimal("49")
        hirte.priceNote.shouldBeNull()
        hirte.promoters shouldContainExactly listOf("HC Hainich Concerts GmbH")
        hirte.artists shouldContainExactly listOf(ScrapedArtist("Michael Hirte", ArtistRole.HEADLINER, titleDerived = true))
        hirte.description!! shouldStartWith "Weihnachten mit Michael Hirte"
        hirte.imageUrl shouldBe wixFitted("fb9778_96fd1936122e4ee3afd2c93a8cbc42f8~mv2.jpg")
        hirte.sourceUrl shouldBe "https://www.klubhaus-ludwigsfelde.de/programmuebersicht/weihnachtskonzert"
        hirte.sourceId shouldBe "klubhaus_ludwigsfelde:7a92d375-1e1a-469b-8d29-ff2f796f55bc"
        hirte.ticketUrl!! shouldStartWith "https://www.reservix.de/tickets-weihnachten-mit-michael-hirte"
    }

    @Test
    fun `a house series gives the night's own name as the title`() {
        val blues = event("Steamtroller Bluesband")

        blues.subtitle shouldBe "Live in Lu"
        blues.artists.map { it.name } shouldContainExactly listOf("Steamtroller Bluesband")
        event("Vom neuen Glanz alter Gutsgemäuer").subtitle shouldBe "Willkommen im Klub"
        event("Vom neuen Glanz alter Gutsgemäuer").eventType shouldBe EventType.READING.name
    }

    @Test
    fun `a concert's act comes from the mit line, never from a tribute description`() {
        event("Irisch Folk Party").artists.map { it.name } shouldContainExactly listOf("Bad Penny")
        event("Weihnachtsparty mit Beatles Tribute Band").artists.shouldBeEmpty()
        event("Dirk & Durstig").artists.map { it.name } shouldContainExactly listOf("Dirk & Durstig")
    }

    @Test
    fun `a party bills the DJs of its second line`() {
        event("Weihnachten verboten!").artists shouldContainExactly
            listOf("Nicolas Binder", "Klipp & Klar", "Blondee", "D´Joy", "Mike la Funk").map { ScrapedArtist(it, ArtistRole.DJ) }
        event("Neujahrsparty").artists.map { it.name } shouldContainExactly listOf("OsTEKKe", "Zombic", "Technoir")
    }

    @Test
    fun `a night on two floors names no room, and a doors time equal to the start is dropped`() {
        val party = event("Neujahrsparty")

        party.room.shouldBeNull()
        party.startTime shouldBe LocalTime.of(22, 0)
        party.doorsTime.shouldBeNull()
        party.pricePresale shouldBe BigDecimal("15")
        party.priceBoxOffice shouldBe BigDecimal("22")
        party.promoters.shouldBeEmpty()
    }

    @Test
    fun `the price notes keep the door and booking prices the price field leaves out`() {
        val beatles = event("Weihnachtsparty mit Beatles Tribute Band")

        beatles.pricePresale shouldBe BigDecimal("20")
        beatles.priceNote shouldBe "Abendkasse: 26,00 €\nVorbestellung live-in-lu.de: 22,00 €"
    }

    @Test
    fun `the family categories are marked for children, and a musical is a show`() {
        event("Professor Bummbastic - WOW!").features.map { it.feature } shouldContainExactly listOf(EventFeature.FOR_CHILDREN)
        event("Tarzan").eventType shouldBe EventType.SHOW.name
        event("Tarzan").features.map { it.feature } shouldContainExactly listOf(EventFeature.FOR_CHILDREN)
        event("Crown Ballett").features.shouldBeEmpty()
    }

    @Test
    fun `wrestling is a show, and a record with no category falls back to other`() {
        event("WrestleMaximum 2027").eventType shouldBe EventType.SHOW.name
        event("WrestleMaximum 2027").subtitle shouldBe "Wrestling in Ludwigsfelde"
        event("True Crime").eventType shouldBe EventType.OTHER.name
        event("True Crime").typeIsFallback shouldBe true
    }

    @Test
    fun `a page without the collection yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `the out-of-scope categories and the type map`() {
        isOutOfScope(" Klassik ") shouldBe true
        isOutOfScope("Kino") shouldBe true
        isOutOfScope("Konzert") shouldBe false
        isOutOfScope(null) shouldBe false
        klubhausEventType("Sandtheater  ", "SANDTHEATER ON TOUR", null) shouldBe EventType.SHOW.name
        klubhausEventType("Unbekannt", "X", null).shouldBeNull()
    }
}
