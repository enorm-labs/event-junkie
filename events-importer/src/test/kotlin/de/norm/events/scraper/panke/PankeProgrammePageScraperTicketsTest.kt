package de.norm.events.scraper.panke

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

/**
 * Ticket-link and title-act tests for [PankeProgrammePageScraper]: `feat.` (#3377), `with` and a tour (#5851).
 *
 * The fixture is three upcoming articles of the 2026-10-16 page. Bassism names its acts after
 * `feat.` and prints `Tickets: <link>`. FUKSTEP prints a `Tickets on RA` paragraph with no link
 * before its `TICKETS: <link>`. Herr Kuchen prints no ticket paragraph.
 */
class PankeProgrammePageScraperTicketsTest {
    private val scraper = PankeProgrammePageScraper()
    private val sourceUrl = "https://www.pankeculture.com/programme/"

    private val events: List<ScrapedEvent> by lazy {
        scraper.scrape(fixtureDocument("panke/panke-programme-tickets.html", sourceUrl), sourceUrl)
    }

    private fun event(sourceId: String): ScrapedEvent = events.first { it.sourceId == sourceId }

    @Test
    fun `reads the link of a tickets paragraph`() {
        event("panke:17489").ticketUrl shouldBe "https://ra.co/events/2514638"
    }

    @Test
    fun `skips a tickets paragraph without a link for the one that has it`() {
        event("panke:17492").ticketUrl shouldBe "https://ra.co/events/2501586"
    }

    @Test
    fun `stores no ticket link for a night without a tickets paragraph`() {
        event("panke:17504").ticketUrl.shouldBeNull()
    }

    @Test
    fun `bills the acts a title names after feat, not the night's name`() {
        val bassism = event("panke:17489")
        bassism.artists.map { it.name } shouldContainExactly listOf("N-Type", "Slowie")
        bassism.artists.all { it.titleDerived } shouldBe true
        // The body says "all night long": a club night, whatever the title bills.
        bassism.eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `a title without feat bills no act from the title`() {
        event("panke:17492").artists.shouldBeEmpty()
    }

    @Test
    fun `reads each label form the venue prints`() {
        val forms =
            listOf(
                "Tickets: <a href=\"https://ra.co/events/1\">https://ra.co/events/1</a>",
                "TICKETS: <a href=\"https://ra.co/events/1\">https://ra.co/events/1</a>",
                "Tickets on RA: <a href=\"https://ra.co/events/1\">https://ra.co/events/1</a>",
                "Tickets <a href=\"https://ra.co/events/1\">https://ra.co/events/1</a>",
                "Tickets: <a href=\"https://ra.co/events/1\">here</a>"
            )
        forms.map { pankeTicketUrl(paragraphs(it)) }.distinct() shouldContainExactly listOf("https://ra.co/events/1")
    }

    @Test
    fun `takes any seller's link`() {
        pankeTicketUrl(paragraphs("Tickets: <a href=\"https://www.tixforgigs.com/Event/1\">Tixforgigs</a>")) shouldBe
            "https://www.tixforgigs.com/Event/1"
    }

    @Test
    fun `ignores a link that prose separates from the label, and a mail link`() {
        pankeTicketUrl(paragraphs("Tickets at the door, more on <a href=\"https://instagram.com/panke\">Instagram</a>")).shouldBeNull()
        pankeTicketUrl(paragraphs("Tickets: <a href=\"mailto:tickets@example.org\">tickets@example.org</a>")).shouldBeNull()
        pankeTicketUrl(paragraphs("More on <a href=\"https://ra.co/events/1\">RA</a>")).shouldBeNull()
    }

    @Test
    fun `featured acts follow feat or ft and nothing else`() {
        featuredActs("Bassism 5.0 feat. N-Type & Slowie").map { it.name } shouldContainExactly listOf("N-Type", "Slowie")
        featuredActs("Dub Night ft. Mista Baptiste").map { it.name } shouldContainExactly listOf("Mista Baptiste")
        featuredActs("FUKSTEP").shouldBeEmpty()
        featuredActs("Featherweight Disko").shouldBeEmpty()
    }

    @Test
    fun `acts after with or mit are billed, a LIVE tail as a live act, and the series before is not`() {
        titleActs("THE MINE with Koloah LIVE, Cleo AD LIVE, Bop, Jan Loup, DUKU").map { it.name to it.role } shouldContainExactly
            listOf(
                "Koloah" to ArtistRole.LIVE,
                "Cleo AD" to ArtistRole.LIVE,
                "Bop" to ArtistRole.HEADLINER,
                "Jan Loup" to ArtistRole.HEADLINER,
                "DUKU" to ArtistRole.HEADLINER
            )
        titleActs("French Connection Berlin mit El9Six und Swift Guad").map { it.name } shouldContainExactly listOf("El9Six", "Swift Guad")
        titleActs("5 years of Disko International with Kava").map { it.name } shouldContainExactly listOf("Kava")
        titleActs("THE MINE with Koloah LIVE").forEach { it.titleDerived shouldBe true }
    }

    @Test
    fun `the act before a dash is billed only when the tail names a tour`() {
        titleActs("Lucie Frank – Last Tour Date").map { it.name } shouldContainExactly listOf("Lucie Frank")
        titleActs("SA-ROC – EUROPEAN TOUR 2026").map { it.name } shouldContainExactly listOf("SA-ROC")
        titleActs("Herr Kuchen – Süß und Salzig Tour").map { it.name } shouldContainExactly listOf("Herr Kuchen")
        titleActs("We regret to inform you… – A Rejection Fair").shouldBeEmpty()
        titleActs("SADA – صدى PRESENTS NYE-1").shouldBeEmpty()
        titleActs("Sherryaeri presents: Rage’N’Bounce – Stay Core – TDC 2026").shouldBeEmpty()
    }

    @Test
    fun `a presented bill that ends in and friends bills its host as a DJ`() {
        // Event 22265: the crew presents the night, and DJ SPINN hosts it.
        titleActs("TEKLIFE Presents: DJ SPINN and friends").map { it.name to it.role } shouldContainExactly listOf("DJ SPINN" to ArtistRole.DJ)
        titleActs("TEKLIFE Presents: DJ SPINN and friends").forEach { it.titleDerived shouldBe true }
        titleActs("Crew presents: Anna & friends").map { it.name } shouldContainExactly listOf("Anna")
        // Without `and friends`, a presented bill names the night.
        titleActs("Sherryaeri presents: Rage’N’Bounce – Stay Core – TDC 2026").shouldBeEmpty()
        titleActs("Crew presents: Anna").shouldBeEmpty()
    }

    @Test
    fun `a with inside a bracket, a live-bands tail and a plain title bill nobody`() {
        titleActs(">>Who got da Props?!?<< (Open Mic with DJ BOOM BAP)").shouldBeEmpty()
        titleActs("SOULFUL SKA DANCE MIT LIVE BANDS").shouldBeEmpty()
        titleActs("SA-ROC").shouldBeEmpty()
        titleActs("DLTLLY Proving Grounds").shouldBeEmpty()
    }

    @Test
    fun `a tour title in the fixture bills its act`() {
        event("panke:17504").artists.map { it.name } shouldContainExactly listOf("Herr Kuchen")
    }

    private fun paragraphs(vararg html: String) = Jsoup.parse(html.joinToString("") { "<p>$it</p>" }, sourceUrl).select("p")
}
