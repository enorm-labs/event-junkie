package de.norm.events.scraper.stadtklubhaushennigsdorf

import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class StadtklubhausHennigsdorfEventPageScraperTest {
    private val scraper = StadtklubhausHennigsdorfEventPageScraper()

    private fun scrape(
        fixture: String,
        fid: String
    ) = "https://www.hennigsdorf.de/Stadtleben/Veranstaltungen/event.php?ModID=11&FID=$fid".let { url ->
        scraper.scrape(fixtureDocument("stadtklubhaushennigsdorf/$fixture", url), url).shouldNotBeNull()
    }

    @Test
    fun `a comedy night with a ticket shop stores its one price as presale and reads the doors line`() {
        val event = scrape("lachnacht.html", "3590.839.1")

        event.title shouldBe "8. Hennigsdorfer Lachnacht"
        event.eventType shouldBe EventType.COMEDY.name
        event.eventDate shouldBe LocalDate.of(2027, 2, 20)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.endTime.shouldBeNull()
        event.pricePresale shouldBe BigDecimal("28.00")
        event.priceBoxOffice.shouldBeNull()
        event.priceNote shouldBe "Tickets: 28,00 € / ermäßigt 24,00 €"
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://www.reservix.de/"
        event.sourceId shouldBe "stadtklubhaus_hennigsdorf:3590.839.1"
        event.description.shouldNotBeNull() shouldContain "Atze Bauer"
    }

    @Test
    fun `a presale amount beside the listed price makes the listed one the door price`() {
        val event = scrape("rock-im-ello.html", "3590.871.1")

        event.eventType shouldBe EventType.CONCERT.name
        event.pricePresale shouldBe BigDecimal("19.00")
        event.priceBoxOffice shouldBe BigDecimal("22.00")
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.artists.map { it.name } shouldBe listOf("BON")
    }

    @Test
    fun `a children's play keeps its end time, the doors as minutes before, and the for-children mark`() {
        val event = scrape("die-kleine-hexe.html", "3590.872.1")

        event.eventType shouldBe EventType.SHOW.name
        event.startTime shouldBe LocalTime.of(15, 0)
        event.endDate shouldBe LocalDate.of(2027, 3, 7)
        event.endTime shouldBe LocalTime.of(16, 30)
        event.doorsTime shouldBe LocalTime.of(14, 30)
        event.features.map { it.feature } shouldBe listOf(EventFeature.FOR_CHILDREN)
        event.description.shouldNotBeNull() shouldContain "räsentiert von"
        event.promoters shouldBe emptyList()
    }

    @Test
    fun `the Veranstalter line names the guest producer as the promoter`() {
        val event = scrape("weihnachtsgeschichte.html", "3590.827.1")

        event.title shouldBe "Eine Weihnachtsgeschichte nach Charles Dickens"
        event.promoters shouldBe listOf("Schlossfestspiele Ribbeck gUG")
    }

    @Test
    fun `a page without a Veranstalter line names no promoter`() {
        scrape("lachnacht.html", "3590.839.1").promoters shouldBe emptyList()
    }

    @Test
    fun `the New Year's Eve party ends on the next day, and a price with no ticket shop is the door price`() {
        val event = scrape("silvesterparty.html", "3590.892.1")

        event.eventType shouldBe EventType.PARTY.name
        event.startTime shouldBe LocalTime.of(20, 0)
        event.endDate shouldBe LocalDate.of(2027, 1, 1)
        event.endTime shouldBe LocalTime.of(2, 0)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.priceBoxOffice shouldBe BigDecimal("110.00")
        event.pricePresale.shouldBeNull()
        event.ticketUrl.shouldBeNull()
    }

    @Test
    fun `the dance tea is a party sold at the door`() {
        val event = scrape("tanztee.html", "3590.904.1")

        event.eventType shouldBe EventType.PARTY.name
        event.eventDate shouldBe LocalDate.of(2027, 1, 7)
        event.doorsTime shouldBe LocalTime.of(14, 30)
        event.priceBoxOffice shouldBe BigDecimal("15.00")
        event.artists shouldBe emptyList()
    }

    @Test
    fun `the text keeps the page's bold (event 19161)`() {
        val description = scrape("tanztee.html", "3590.904.1").description.shouldNotBeNull()

        description shouldContain "**Einlass:**"
        description shouldContain "**nur**"
    }

    @Test
    fun `a children's or family theatre title marks the show for children`() {
        StadtklubhausHennigsdorfEventPageScraper.childrensPhrase("Kindertheater | Die kleine Hexe") shouldBe "Kindertheater"
        StadtklubhausHennigsdorfEventPageScraper.childrensPhrase("Kinder- und Familientheater \"Der furiose Küchenirkus\"") shouldBe "Familientheater"
        StadtklubhausHennigsdorfEventPageScraper.childrensPhrase("8. Hennigsdorfer Lachnacht").shouldBeNull()
    }

    @Test
    fun `a doors line reads as a clock time or minutes before the start, and never after it`() {
        val start = LocalTime.of(20, 0)
        StadtklubhausHennigsdorfEventPageScraper.doorsTime("Einlass: 19.00 Uhr | Eine Pause", start) shouldBe LocalTime.of(19, 0)
        StadtklubhausHennigsdorfEventPageScraper.doorsTime("Einlass ab 15:00 Uhr", LocalTime.of(16, 0)) shouldBe LocalTime.of(15, 0)
        StadtklubhausHennigsdorfEventPageScraper.doorsTime("Einlass: 60 Minuten vor Veranstaltung", start) shouldBe LocalTime.of(19, 0)
        StadtklubhausHennigsdorfEventPageScraper.doorsTime("Einlass: 21 Uhr", start).shouldBeNull()
        StadtklubhausHennigsdorfEventPageScraper.doorsTime("Kein Hinweis", start).shouldBeNull()
    }
}
