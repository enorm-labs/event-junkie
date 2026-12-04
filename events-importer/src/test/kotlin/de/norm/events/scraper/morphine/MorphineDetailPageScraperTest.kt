package de.norm.events.scraper.morphine

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.withWeekdayWarnings
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [MorphineDetailPageScraper].
 *
 * Uses real detail-page snapshots: a fully-populated night with a sliding-scale price range, a
 * night selling advance tickets through PayPal whose pricing box holds a house rule rather than a
 * price, and a bare night stating a single door price with no image.
 */
class MorphineDetailPageScraperTest {
    private val scraper = MorphineDetailPageScraper()

    private fun parse(
        fixture: String,
        url: String
    ): ScrapedEvent? = scraper.scrape(fixtureDocument("morphine/$fixture", url), url)

    @Test
    fun `bills the act of an act and work set line, never the work`() {
        // #3163: the three shapes the production worklist found stored glued or split into three.
        fun names(
            fixture: String,
            slug: String
        ) = parse(fixture, "http://www.morphinerecords.com/events/$slug").shouldNotBeNull().artists.map { it.name }

        names("morphine-detail-act-work-slash.html", "murmurations") shouldBe listOf("Fred Frith", "Verena Marisa")
        names("morphine-detail-act-work-pipe.html", "daniele-de-santis-prepared") shouldBe listOf("Daniele De Santis")
        names("morphine-detail-act-subtitled-work.html", "sigma-berlin-series-i") shouldBe listOf("Antonio Raia")
    }

    @Test
    fun `parses all detail fields for a fully populated night`() {
        val url = "http://www.morphinerecords.com/events/sardy-fardy-live-recording"
        val event = parse("morphine-detail-simple.html", url).shouldNotBeNull()

        event.title shouldBe "Sardy Fardy - Live Recording"
        event.eventType shouldBe "CONCERT"
        event.eventDate shouldBe LocalDate.of(2026, 8, 7)
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(20, 30)
        event.sourceUrl shouldBe url
        event.sourceId shouldBe "morphine:sardy-fardy-live-recording"
        event.imageUrl shouldBe
            "http://www.morphinerecords.com/media/pages/events/sardy-fardy-live-recording/273308784-1784445631/design-42.png"
        event.description.shouldNotBeNull() shouldStartWith "After the remarkable success"
        event.status shouldBe "SCHEDULED"
        event.soldOut shouldBe false
        event.artists shouldBe listOf(ScrapedArtist("Sardy Fardy", ArtistRole.HEADLINER, titleDerived = true, setStart = Instant.parse("2026-08-07T18:30:00Z")))
    }

    @Test
    fun `keeps a sliding-scale range as a note without inventing a box-office price`() {
        val url = "http://www.morphinerecords.com/events/sardy-fardy-live-recording"
        val event = parse("morphine-detail-simple.html", url).shouldNotBeNull()

        event.priceNote shouldBe "Sliding scale 20- 25 Euro at The Door"
        event.priceBoxOffice shouldBe null
        event.pricePresale shouldBe null
        event.free shouldBe false
    }

    @Test
    fun `reads the presale price from the advance-ticket PayPal form`() {
        val url = "http://www.morphinerecords.com/events/all-about-birds-jon-rose-hinterland"
        val event = parse("morphine-detail-paypal.html", url).shouldNotBeNull()

        event.pricePresale shouldBe BigDecimal("15")
        // The form posts to PayPal instead of linking to a shop, so there is no ticket URL.
        event.ticketUrl shouldBe null
    }

    @Test
    fun `ignores a pricing box that carries a house rule rather than a price`() {
        val url = "http://www.morphinerecords.com/events/all-about-birds-jon-rose-hinterland"
        val event = parse("morphine-detail-paypal.html", url).shouldNotBeNull()

        // "Concert (two sets!) starts at 20:00 sharp. …" — prose, and its "20:00" must not
        // become a box-office price.
        event.priceNote shouldBe null
        event.priceBoxOffice shouldBe null
    }

    @Test
    fun `splits a co-billed lineup entry into two acts, the entry's time on the first`() {
        val url = "http://www.morphinerecords.com/events/all-about-birds-jon-rose-hinterland"
        val event = parse("morphine-detail-paypal.html", url).shouldNotBeNull()

        event.artists shouldBe
            listOf(
                ScrapedArtist("ALL ABOUT BIRDS", ArtistRole.HEADLINER, titleDerived = true, setStart = Instant.parse("2026-09-18T18:00:00Z")),
                // The project after the colon is the work, not the act (#1585).
                ScrapedArtist("JON ROSE", ArtistRole.HEADLINER, titleDerived = true)
            )
        event.doorsTime shouldBe LocalTime.of(19, 30)
        event.startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `bills all three acts of a dash list with a remark after a slash`() {
        // Event 14919, the page as read on 2026-11-20: only Tomomi Adachi was billed.
        val url = "http://www.morphinerecords.com/events/tomomi-adachi"
        val html =
            """<section class="content overlay"><div class="title">Tomomi Adachi - Ignaz Schick- Anais Tuerlinckx</div>
<div class="block day">Saturday, 21.11.26, door  20:00 <ul class="lineup"><li><span>20:30</span>
<span>Tomomi Adachi - Ignaz Schick- Anais Tuerlinckx / solos duos and trios</span></li></ul></div></section>"""

        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.artists.map { it.name } shouldBe listOf("Tomomi Adachi", "Ignaz Schick", "Anais Tuerlinckx")
        event.title shouldBe "Tomomi Adachi - Ignaz Schick- Anais Tuerlinckx"
    }

    // #1674 — a guest promoter's bill on the set line: the frame comes off, the dash list splits.
    @Test
    fun `bills every act of a presented dash list and none of the frame`() {
        val url = "http://www.morphinerecords.com/events/gareth-psaltis-temple-rat-jacob-stoy"
        val event = parse("morphine-detail-presented.html", url).shouldNotBeNull()

        event.artists shouldBe
            listOf(
                ScrapedArtist("Gareth Psaltis", ArtistRole.HEADLINER, titleDerived = true, setStart = Instant.parse("2026-08-07T18:30:00Z")),
                ScrapedArtist("Temple Rat", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Jacob Stoy", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    @Test
    fun `bills the act of an album-release night, not the album, and keeps the published title (#3515)`() {
        val url = "http://www.morphinerecords.com/events/ahmed-maher-maktoub"
        val event = parse("morphine-detail-album-release.html", url).shouldNotBeNull()

        event.title shouldBe "Ahmed Maher - Maktoub Album Release"
        event.artists.map { it.name } shouldBe listOf("Ahmed Maher")
    }

    @Test
    fun `stores the labelled advance and door prices and the ticket link, and no note (#4515)`() {
        val url = "http://www.morphinerecords.com/events/ahmed-maher-maktoub"
        val event = parse("morphine-detail-album-release.html", url).shouldNotBeNull()

        event.pricePresale shouldBe BigDecimal("20")
        event.priceBoxOffice shouldBe BigDecimal("25")
        event.priceNote shouldBe null
        event.ticketUrl shouldBe "https://www.tickettailor.com/events/ahmedmaher/2428316"

        val stored = event.toEventEntity(venueId = 1, venueSlug = "morphine-raum", eventSourceId = 1)
        stored.pricePresale shouldBe BigDecimal("20.00")
        stored.priceBoxOffice shouldBe BigDecimal("25.00")
        stored.free shouldBe false
    }

    private fun pricingBox(paragraph: String): ScrapedEvent {
        val url = "http://www.morphinerecords.com/events/pricing"
        val html =
            """<section class="content overlay"><div class="title">Pricing</div>
            <div class="block day">Friday, 07.08.26, door 20:00</div>
            <div class="block priceevent">$paragraph</div></section>"""
        return scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()
    }

    @Test
    fun `keeps the note without the link's label beside a range or a single figure, with the link`() {
        val ticket = """<a href="https://www.tickettailor.com/events/x/1">Tickets</a>"""

        val range = pricingBox("<p>10 - 15 Euro donation<br />$ticket</p>")
        range.priceNote shouldBe "10 - 15 Euro donation"
        range.priceBoxOffice shouldBe null
        range.ticketUrl shouldBe "https://www.tickettailor.com/events/x/1"

        val single = pricingBox("""<p>10 Euro At The Door <a href="https://www.tickettailor.com/events/x/2026">2026 Tickets</a></p>""")
        single.priceNote shouldBe "10 Euro At The Door"
        single.priceBoxOffice shouldBe BigDecimal("10")
    }

    @Test
    fun `takes no ticket link from a house rule, a mail link or a relative path`() {
        val rule = pricingBox("""<p>Concert starts at 20:00 sharp. <a href="https://example.de/map">Map</a></p>""")
        rule.ticketUrl shouldBe null
        rule.priceNote shouldBe null

        pricingBox("""<p>10 Euro At The Door <a href="mailto:box@example.de">Reserve</a></p>""").ticketUrl shouldBe null
        pricingBox("""<p>10 Euro At The Door <a href="/shop">Shop</a></p>""").ticketUrl shouldBe null
        pricingBox("""<p>10 Euro At The Door <a name="prices">Prices</a></p>""").ticketUrl shouldBe null
    }

    @Test
    fun `keeps a ticket link whose own label is the only price, and no note`() {
        val event = pricingBox("""<p><a href="https://www.tickettailor.com/events/x/3">15 € Tickets</a></p>""")

        event.ticketUrl shouldBe "https://www.tickettailor.com/events/x/3"
        event.priceNote shouldBe null
        event.priceBoxOffice shouldBe null
    }

    @Test
    fun `lets the PayPal form set the presale price over a labelled advance figure`() {
        val url = "http://www.morphinerecords.com/events/pricing"
        val html =
            """<section class="content overlay"><div class="title">Pricing</div>
            <div class="block day">Friday, 07.08.26, door 20:00</div>
            <div class="block paypal"><form><input name="currency_code" value="EUR"><input name="amount" value="18"></form></div>
            <div class="block priceevent"><p>20 € Advance | 25 € Door</p></div></section>"""
        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.pricePresale shouldBe BigDecimal("18")
        event.priceBoxOffice shouldBe BigDecimal("25")
        event.priceNote shouldBe null
    }

    @Test
    fun `bills a band named with an ampersand alone, without its backing line-up (#3565)`() {
        val url = "http://www.morphinerecords.com/events/mitch-mitch-con-il-loro-gruppo-etereofonico"
        val event = parse("morphine-detail-con-il-loro.html", url).shouldNotBeNull()

        event.title shouldBe "Mitch & Mitch con il loro Gruppo Etereofonico - Live Recording"
        event.artists.map { it.name to it.role } shouldBe listOf("Mitch & Mitch" to ArtistRole.HEADLINER)
    }

    @Test
    fun `bills the duo Fat Cat and Drunk Mouse as one act`() {
        // Event 16783, the page as read on 2026-12-04: billed as the two acts `Fat Cat` and `Drunk Mouse`.
        val url = "http://www.morphinerecords.com/events/fat-cat-and-drunk-mouse"
        val html =
            """<section class="content overlay"><div class="title">Fat Cat and Drunk Mouse – Live Recording</div>
<div class="block day">Wednesday, 23.12.26, door  20:00 <ul class="lineup"><li><span>20:30</span>
<span>Fat Cat and Drunk Mouse - Live Recording</span></li></ul></div>
<div class="block paragraph"><p>Fat Cat and Drunk Mouse</p><p>Masahiko Ueji - piano<br />Hui-Chun Lin - cello</p></div></section>"""

        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.artists.map { it.name to it.role } shouldBe listOf("Fat Cat and Drunk Mouse" to ArtistRole.HEADLINER)
    }

    @Test
    fun `credits the promoter a Presented by line names`() {
        val url = "http://www.morphinerecords.com/events/gibrana-cervantes-verdad-y-error-listening-session"
        val event = parse("morphine-detail-listening-session.html", url).shouldNotBeNull()

        event.promoters shouldBe listOf("Radical Sounds Latin America")
    }

    @Test
    fun `joins several paragraph blocks and keeps their line breaks`() {
        val url = "http://www.morphinerecords.com/events/all-about-birds-jon-rose-hinterland"
        val event = parse("morphine-detail-paypal.html", url).shouldNotBeNull()

        // The instrument credits are <br>-separated lines within one paragraph.
        event.description.shouldNotBeNull() shouldContain "Jon Rose | violin & field recordings\nSusanne Fröhlich"
        // Later paragraph blocks are appended, separated by a blank line.
        event.description.shouldNotBeNull() shouldContain "The Potsdam–Berlin collective"
    }

    @Test
    fun `reads a single unambiguous door price as the box-office price`() {
        val url = "http://www.morphinerecords.com/events/neumann-schick-voglsinger"
        val event = parse("morphine-detail-door-price.html", url).shouldNotBeNull()

        event.priceNote shouldBe "10 Euro At The Door"
        event.priceBoxOffice shouldBe BigDecimal("10")
        event.pricePresale shouldBe null
        event.imageUrl shouldBe null
        // The performers come from the credit block, not from the surname-list title.
        event.artists.map { it.name } shouldBe listOf("Andrea Neumann", "Ignaz Schick", "Stefan Voglsinger")
    }

    @Test
    fun `bills the performers of an ensemble piece and keeps the work as the title`() {
        // "VINYL REDUCTION" is a turntable-quartet composition; the four players are credited below it (#1134).
        val url = "http://www.morphinerecords.com/events/vinyl-reduction-2"
        val event = parse("morphine-detail-performers.html", url).shouldNotBeNull()

        event.title shouldBe "VINYL REDUCTION - Day 2"
        event.artists shouldBe
            listOf(
                ScrapedArtist("Sofia Borges", ArtistRole.HEADLINER),
                ScrapedArtist("Stefan Roigk", ArtistRole.HEADLINER),
                ScrapedArtist("Ignaz Schick", ArtistRole.HEADLINER),
                ScrapedArtist("Eliad Wagner", ArtistRole.HEADLINER)
            )
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(20, 30)
        event.priceNote shouldBe "10 - 20 Euro sliding scale"
    }

    @Test
    fun `reads the start from a set entry that carries a time and no name`() {
        // The Attention Span Crisis: "door 20:00" and a bare "20:30" set line under it (#1497).
        val url = "http://www.morphinerecords.com/events/the-attention-span-crisis"
        val event = parse("morphine-detail-nameless-set.html", url).shouldNotBeNull()

        event.eventDate shouldBe LocalDate.of(2026, 9, 16)
        event.doorsTime shouldBe LocalTime.of(20, 0)
        event.startTime shouldBe LocalTime.of(20, 30)
        // No act is billed; the night is its title.
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `reads the start the programme labels when the set entry repeats the door time`() {
        // "door 19:00" over a "19:00 Event start" entry; the prose says "Listening session + intervention: 19:30" (#2419).
        val url = "http://www.morphinerecords.com/events/gibrana-cervantes-verdad-y-error-listening-session"
        val event = parse("morphine-detail-listening-session.html", url).shouldNotBeNull()

        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(19, 30)
    }

    @Test
    fun `bills nobody for a set line that only says the concert starts`() {
        // Event 16668: the acts are in the prose, and the one set line is the start.
        val url = "http://www.morphinerecords.com/events/mnjm-assets"
        val html =
            """
            <section class="content overlay"><div class="title">MNJM - EXCAVATIONS I</div>
            <div class="block day">Wednesday, 09.12.26, door 20:00
            <ul class="lineup"><li><span>20:30</span><span>Concert starts</span></li></ul></div>
            <div class="block paragraph"><p>Featuring live sets from;</p><p>Doors: 20.00<br>Tickets at the door</p></div></section>
            """.trimIndent()

        val event = scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()

        event.startTime shouldBe LocalTime.of(20, 30)
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `keeps a set start after the doors over a start the programme labels`() {
        val url = "http://www.morphinerecords.com/events/two-starts"
        val html =
            """
            <section class="content overlay"><div class="title">Two Starts</div>
            <div class="block day">Friday, 02.10.26, door 19:00
            <ul class="lineup"><li><span>20:00</span><span>Sardy Fardy</span></li></ul></div>
            <div class="block paragraph"><p>doors 19:00<br>Concert: 19:30</p></div></section>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull().startTime shouldBe LocalTime.of(20, 0)
    }

    @Test
    fun `gives each act the start of its own set`() {
        // Two sets an hour apart (#2002). The venue prints no end, so none is stored.
        val url = "http://www.morphinerecords.com/events/bnnt-radwan"
        val event = parse("morphine-detail-several-sets.html", url).shouldNotBeNull()

        event.startTime shouldBe LocalTime.of(20, 30)
        val starts = event.artists.associate { it.name to it.setStart }
        starts.getValue("BNNT") shouldBe Instant.parse("2026-10-14T19:30:00Z")
        event.artists.first().setStart shouldBe Instant.parse("2026-10-14T18:30:00Z")
        event.artists.map { it.setEnd }.distinct() shouldBe listOf(null)
    }

    @Test
    fun `moves a set past midnight to the next day`() {
        val html =
            """
            <section class="content overlay"><div class="title">Late Night</div>
              <div class="block day">Friday, 07.08.26, door 22:00
                <ul class="lineup"><li><span>23:00</span><span>First Act</span></li><li><span>00:30</span><span>Second Act</span></li></ul>
              </div>
            </section>
            """.trimIndent()
        val event = scraper.scrape(Jsoup.parse(html), "http://www.morphinerecords.com/events/late-night").shouldNotBeNull()

        event.artists.map { it.setStart } shouldBe
            listOf(Instant.parse("2026-08-07T21:00:00Z"), Instant.parse("2026-08-07T22:30:00Z"))
    }

    @Test
    fun `bills an ensemble's performers without a set time, since their credits name none`() {
        val url = "http://www.morphinerecords.com/events/vinyl-reduction"
        val event = parse("morphine-detail-performers.html", url).shouldNotBeNull()

        event.artists.map { it.setStart }.distinct() shouldBe listOf(null)
    }

    @Test
    fun `returns null for a page without an event overlay`() {
        val url = "http://www.morphinerecords.com/events/missing"
        scraper.scrape(Jsoup.parse("<html><body></body></html>", url), url) shouldBe null
    }

    @Test
    fun `returns null for an overlay without a title`() {
        val url = "http://www.morphinerecords.com/events/missing"
        val html = """<html><body><section class="content overlay events"></section></body></html>"""
        scraper.scrape(Jsoup.parse(html, url), url) shouldBe null
    }

    @Test
    fun `ignores the listing repeated below the overlay`() {
        val url = "http://www.morphinerecords.com/events/neumann-schick-voglsinger"
        val event = parse("morphine-detail-door-price.html", url).shouldNotBeNull()

        // The page repeats the full /events listing as navigation; nothing from it may leak in.
        event.title shouldBe "Neumann Schick Voglsinger - Live Recording"
        event.eventDate shouldBe LocalDate.of(2026, 8, 31)
    }

    @Test
    fun `moves a night whose English weekday names the neighbouring month`() {
        // 3 September 2026 is a Thursday; the Saturday the heading names is 3 October.
        val html =
            """<section class="content overlay"><div class="title">Late Night</div>""" +
                """<div class="block day">Saturday, 03.09.26, door 20:00</div></section>"""
        val (event, warnings) = withWeekdayWarnings { scraper.scrape(Jsoup.parse(html), "http://www.morphinerecords.com/events/late-night") }

        event.shouldNotBeNull().eventDate shouldBe LocalDate.of(2026, 10, 3)
        warnings shouldHaveSize 1
    }

    private fun seriesNight(firstBlock: String): ScrapedEvent {
        val url = "http://www.morphinerecords.com/events/disquiet-concert-4"
        val html =
            """<section class="content overlay"><div class="title">DISQUIET Concert #4</div>
            <div class="block day">Saturday, 28.11.26, door 20:00<ul class="lineup"><li><span>20:30</span><span>DISQUIET Concert #4</span></li></ul></div>
            <div class="block paragraph">$firstBlock</div>
            <div class="block paragraph"><p>Khabat Abas is an experimental cellist.</p></div></section>"""
        return scraper.scrape(Jsoup.parse(html, url), url).shouldNotBeNull()
    }

    @Test
    fun `bills a numbered series night's acts from its first text block, each cut at the dash`() {
        // #4508, event 12871.
        seriesNight("<p>Khabat Abas</p><p>Palestinian Sound Archive – Mo’min Swaitat</p>").artists.map { it.name } shouldBe
            listOf("Khabat Abas", "Palestinian Sound Archive")
    }

    @Test
    fun `bills nobody on a numbered series night whose first text block is prose`() {
        seriesNight("<p>A night of improvised music from many places, with guests from near and far.</p>").artists.shouldBeEmpty()
    }
}
