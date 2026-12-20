package de.norm.events.scraper.metropol

import de.norm.events.common.deshout
import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [MetropolDetailPageScraper].
 *
 * Parses static snapshots of Metropol `/event/<iso-date-slug>/` pages (2026-11-30) for
 * deterministic, offline-safe testing without HTTP fetching.
 */
class MetropolDetailPageScraperTest {
    private val scraper = MetropolDetailPageScraper()

    private fun scrape(
        fixture: String,
        slug: String
    ): ScrapedEvent {
        val sourceUrl = "https://metropol-berlin.de/event/$slug/"
        return scraper.scrape(fixtureDocument("metropol/metropol-detail-$fixture.html", sourceUrl), sourceUrl)!!
    }

    private fun ScrapedEvent.entity() = toEventEntity(venueId = 1L, venueSlug = "metropol", eventSourceId = 1L)

    @Test
    fun `maps a fully populated detail page`() {
        val event = scrape("zebrahead", "2026-12-10-zebrahead")
        event.title shouldBe "zebrahead"
        event.subtitle shouldBe "DRUNK AND SH*TTY IN EVERY CITY"
        event.eventDate shouldBe LocalDate.of(2026, 12, 10)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.sourceId shouldBe "metropol:2026-12-10-zebrahead"
        event.imageUrl shouldBe "https://metropol-berlin.de/wp-content/uploads/2025/12/2026-12-10-zebraheadlive-metropol-berlin.webp"
        event.ticketUrl!! shouldStartWith "https://www.eventim.de/noapp/event/zebrahead-"
        event.promoters shouldBe listOf("Trinity Music")
        event.status shouldBe EventStatus.SCHEDULED.name
        event.statusNote shouldBe "zebrahead"
    }

    @Test
    fun `keeps each paragraph of the description a line of its own, as #4778`() {
        val description = scrape("berlin-bowie-fest", "2027-01-08-berlin-bowie-fest-2027").description!!
        description shouldContain "TANGERINE DREAM"
        description.lines().size shouldBeGreaterThan 1
    }

    // The venue sets album titles and quotes in italic, and act names in bold (#5983).
    @Test
    fun `keeps the bold and italic of the description`() {
        scrape("zebrahead", "2026-12-10-zebrahead").description!! shouldContain "the _Yellow_ EP"
        scrape("berlin-bowie-fest", "2027-01-08-berlin-bowie-fest-2027").description!! shouldContain "**TANGERINE DREAM**"
    }

    // The type and DJ rules read the plain copy, so every fixture reads the words it read before #5983.
    @Test
    fun `strips the markup to the plain text the readers read before`() {
        val texts =
            FIXTURES.mapNotNull { fixtureDocument("metropol/metropol-detail-$it.html", "https://metropol-berlin.de/").selectFirst(".ebody__text") }
        texts.mapNotNull { it.descriptionText(keepMarkup = true) }.count { "**" in it || "_" in it } shouldBeGreaterThan 3
        texts.forEach { stripMarkupOrNull(it.descriptionText(keepMarkup = true)) shouldBe it.descriptionText() }
    }

    @Test
    fun `leaves the type to the overview's category, which the page no longer carries`() {
        scrape("zebrahead", "2026-12-10-zebrahead").eventType.shouldBeNull()
        scrape("berlin-bowie-fest", "2027-01-08-berlin-bowie-fest-2027").eventType.shouldBeNull()
    }

    @Test
    fun `reads a start-only page that lists no doors time`() {
        val event = scrape("nackt-schlager-ball", "2026-12-27-nackt-schlager-ball")
        event.startTime shouldBe LocalTime.of(19, 0)
        event.doorsTime.shouldBeNull()
        event.promoters.shouldBeEmpty()
    }

    @Test
    fun `reads a promoter that is not Trinity Music`() {
        scrape("zsongo", "2027-01-16-zsongo-x-close-friends").promoters shouldBe listOf("closefriendsworldwide")
    }

    @Test
    fun `drops the house's credit for its own night`() {
        val sourceUrl = "https://metropol-berlin.de/event/2027-01-29-abomination/"
        val html =
            """
            <header class="ehero"><p class="ehero__promoter">Metropol Berlin <span>presents</span></p>
            <h1 class="ehero__title">ABOMINATION</h1></header>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl)!!.promoters.shouldBeEmpty()
    }

    @Test
    fun `drops the house's half of a co-credit`() {
        val sourceUrl = "https://metropol-berlin.de/event/2026-12-06-metropol-pyramid-party-jupiter/"
        val html =
            """
            <header class="ehero"><p class="ehero__promoter">Metropol Berlin &amp; Pyramid Party <span>presents</span></p>
            <h1 class="ehero__title">Pyramid Party: Jupiter</h1></header>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl)!!.promoters shouldBe listOf("Pyramid Party")
    }

    // Event 16021: `Vorverkauf 18€` in the fact block.
    @Test
    fun `reads the presale price from the fact block, as #6983`() {
        val event = scrape("abomination", "2027-01-29-abomination")
        event.pricePresale shouldBe BigDecimal("18")
        event.priceBoxOffice.shouldBeNull()
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `reads no price from a page without the field, nor from its prose`() {
        scrape("zebrahead", "2026-12-10-zebrahead").pricePresale.shouldBeNull()
        page("X", "<p>Vorverkauf 18€, Abendkasse 25€</p>").pricePresale.shouldBeNull()
    }

    @Test
    fun `reads a presale fact only when it names one amount`() {
        fun presale(fact: String) = page("X", "<p>Text</p>", facts = "<div><dt>Vorverkauf</dt><dd>$fact</dd></div>").pricePresale

        presale("18,50€") shouldBe BigDecimal("18.50")
        presale("18 € zzgl. Gebühren") shouldBe BigDecimal("18")
        presale("18-25€").shouldBeNull()
        presale("18€ / 25€").shouldBeNull()
        presale("ab 01.12.").shouldBeNull()
        presale("ausverkauft").shouldBeNull()
        presale("").shouldBeNull()
    }

    @Test
    fun `leaves the image empty when the page shows the placeholder`() {
        scrape("adela", "2027-02-02-adela").imageUrl.shouldBeNull()
    }

    @Test
    fun `keeps a show that moved into the house scheduled`() {
        // Badge `Verlegt`, notice "vom Columbia Theater ins Metropol verlegt": the show happens here.
        val event = scrape("spite-emmure", "2027-02-05-spite-emmure")
        event.status shouldBe EventStatus.RELOCATED.name
        event.statusNote!! shouldContain "Columbia Theater"
        val entity = event.entity()
        entity.status shouldBe EventStatus.SCHEDULED.name
        entity.relocatedTo.shouldBeNull()
    }

    @Test
    fun `marks a show that moved out of the house relocated, with where to`() {
        // Badge `Verlegt`, notice "aus dem Metropol in das Huxleys Verlegt!".
        val entity = scrape("adela", "2027-02-02-adela").entity()
        entity.status shouldBe EventStatus.RELOCATED.name
        entity.relocatedTo shouldBe "Huxleys"
    }

    @Test
    fun `keeps the row a postponed show moved to scheduled, as #2206`() {
        // "vom 02.10.26 auf den 10.09.27 verschoben" and "vom 01.03. auf den 17.10.2027 verschoben".
        val kolja = scrape("kolja-goldstein", "2027-09-10-kolja-goldstein")
        kolja.status shouldBe EventStatus.POSTPONED.name
        kolja.entity().status shouldBe EventStatus.SCHEDULED.name
        scrape("kovacs", "2027-10-17-kovacs").entity().status shouldBe EventStatus.SCHEDULED.name
    }

    @Test
    fun `derives no artists for a concert because the overview carries the support acts`() {
        scrape("spite-emmure", "2027-02-05-spite-emmure").artists.shouldBeEmpty()
    }

    /** An inline page with the given hero badge, fact block and description, as the theme renders it. */
    private fun page(
        title: String,
        text: String,
        badge: String = "",
        facts: String = ""
    ): ScrapedEvent {
        val sourceUrl = "https://metropol-berlin.de/event/2026-12-27-x/"
        val html =
            """
            <main class="event is-scheduled"><header class="ehero"><div class="ehero__body">
            <h1 class="ehero__title">$title</h1>
            <div class="ehero__when"><dl class="ehero__times"><div><dt>Beginn</dt><dd>0:00</dd></div></dl>$badge</div>
            </div></header>
            <section class="einfo"><dl class="einfo__grid">$facts</dl></section>
            <section class="ebody"><div class="prose ebody__text">$text</div></section>
            <section class="sec sec--more"><li class="ev"><span class="ev__badge">Verlegt</span></li></section></main>
            """.trimIndent()
        return scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl)!!
    }

    @Test
    fun `a night whose text bills DJs is a party of those DJs, as event 14867`() {
        val event = page("NACKT-SCHLAGER-BALL", "<p>NACKT-SCHLAGER-BALL</p><p>Einlass bis 23 Uhr!</p><p>Mit den DJs Stern von Avalon und ITZY</p>")

        event.eventType shouldBe EventType.PARTY.name
        event.artists.map { it.name to it.role } shouldBe listOf("Stern von Avalon" to ArtistRole.DJ, "ITZY" to ArtistRole.DJ)
    }

    @Test
    fun `bills DJs the text sets in bold by their plain names`() {
        val event = page("NACKT-SCHLAGER-BALL", "<p>Mit den DJs <b>Stern von Avalon</b> und <b>ITZY</b></p>")

        event.artists.map { it.name } shouldBe listOf("Stern von Avalon", "ITZY")
    }

    @Test
    fun `ends the DJ list where the line runs on into prose, as #6678`() {
        val line =
            "Mit DJ PHELLIX und DJ SIAAH erwartet euch eine Nacht voller Energie, pulsierender Beats und einer besonderen Atmosphäre, " +
                "die Menschen durch Musik verbindet."
        val event = page("TEHRAN HOUSE", "<p>$line</p>")

        event.artists.map { deshout(it.name) to it.role } shouldBe listOf("Phellix" to ArtistRole.DJ, "Siaah" to ArtistRole.DJ)
    }

    @Test
    fun `a night the blurb calls a party format is a party, whatever the overview's category, as #3415`() {
        page("PARTY101", "<p>Die Throwback-Party im Partyformat.</p>").eventType shouldBe EventType.PARTY.name
    }

    @Test
    fun `drops an unset start the venue renders as midnight`() {
        page("X", "<p>Text</p>").startTime.shouldBeNull()
    }

    @Test
    fun `reads the badge in the hero, not one in the Demnächst list below`() {
        page("X", "<p>Text</p>").status shouldBe EventStatus.SCHEDULED.name
        page("X", "<p>Text</p>", "<span class=\"ev__badge ehero__badge\">Abgesagt</span>").status shouldBe EventStatus.CANCELLED.name
    }

    @Test
    fun `returns null for a page without a title`() {
        val sourceUrl = "https://metropol-berlin.de/event/2026-12-10-zebrahead/"
        scraper.scrape(Jsoup.parse("<html><body><article></article></body></html>", sourceUrl), sourceUrl).shouldBeNull()
    }

    private companion object {
        val FIXTURES =
            listOf("abomination", "adela", "berlin-bowie-fest", "kolja-goldstein", "kovacs", "nackt-schlager-ball", "spite-emmure", "zebrahead", "zsongo")
    }
}
