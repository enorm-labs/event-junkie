package de.norm.events.scraper.ritterbutzke

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Parses static snapshots of Ritter Butzke `/event/DDMMYY-<Name>` pages. The snapshots predate the
 * pages' JSON-LD, so their lineups come from the rendered rows.
 */
class RitterButzkeDetailPageScraperTest {
    private val scraper = RitterButzkeDetailPageScraper(readsDescription = true, lineupFromJsonLd = true)

    private fun scrape(
        fixture: String,
        slug: String
    ): ScrapedEvent {
        val sourceUrl = "https://club.ritterbutzke.com/event/$slug"
        return scraper.scrape(fixtureDocument("ritterbutzke/ritterbutzke-detail-$fixture.html", sourceUrl), sourceUrl)!!
    }

    @Test
    fun `maps a fully populated detail page`() {
        val unison = scrape("unison", "070826-Unisonw-ZappedRecords-NizarSarakbi-JosefinaTapia")
        unison.title shouldBe "Unison w/ Zapped Records, Nizar Sarakbi, Josefina Tapia"
        unison.eventType shouldBe EventType.PARTY.name
        unison.eventDate shouldBe LocalDate.of(2026, 8, 7)
        unison.startTime shouldBe LocalTime.of(22, 0)
        unison.doorsTime.shouldBeNull()
        unison.sourceId shouldBe "ritter_butzke:070826-Unisonw-ZappedRecords-NizarSarakbi-JosefinaTapia"
        unison.imageUrl!! shouldStartWith "https://club.ritterbutzke.com/img/"
    }

    @Test
    fun `reads the header only once despite the duplicated breakpoint blocks`() {
        // The whole header is rendered twice, for the mobile and desktop breakpoints.
        val unison = scrape("unison", "070826-Unisonw-ZappedRecords-NizarSarakbi-JosefinaTapia")
        unison.title shouldBe "Unison w/ Zapped Records, Nizar Sarakbi, Josefina Tapia"
        unison.eventDate shouldBe LocalDate.of(2026, 8, 7)
    }

    @Test
    fun `reads the rendered date rather than the stale date in the slug`() {
        val deeportament = scrape("deeportament", "310726-DeeportamentCommunityw-NicoMorano-OpenAir-Indoor")
        deeportament.eventDate shouldBe LocalDate.of(2026, 9, 4)
        deeportament.startTime shouldBe LocalTime.of(18, 0)
    }

    @Test
    fun `falls back to the rendered DJ rows without JSON-LD, and never stores the title`() {
        val unison = scrape("unison", "070826-Unisonw-ZappedRecords-NizarSarakbi-JosefinaTapia")
        unison.artists.map { it.role }.toSet() shouldBe setOf(ArtistRole.DJ)
        unison.artists.map { it.name } shouldBe
            listOf("JOSEFINA TAPIA", "NIZAR SARAKBI", "PAUL K", "CYKO", "SCOOPSI", "TRC", "VICTOR VONE", "ZAHARA", "HANAFIA")
    }

    @Test
    fun `reads a single-act lineup`() {
        scrape("extrawelt", "100427-WeltauswahlbyExtrawelt").artists shouldBe listOf(ScrapedArtist("EXTRAWELT (live)", ArtistRole.LIVE))
    }

    @Test
    fun `prefers the JSON-LD performers over the rendered rows, and reads the live mark from the row`() {
        val sourceUrl = "https://club.ritterbutzke.com/event/281126-Lexy-K-Paul-live"
        val html =
            """
            <html><head><script type="application/ld+json">
            [{"@type": "MusicEvent", "name": "Lexy & K-Paul", "performer": [{"@type": "MusicGroup", "name": "LEXY &amp; K-PAUL"},
             {"@type": "MusicGroup", "name": "MATCHY"}]}]
            </script></head><body><h1>Lexy &amp; K-Paul</h1>
            <div><p>Line Up:</p><div style="padding-left: 1rem"><a href="#">LEXY &amp; K-PAUL live</a></div>
            <div style="padding-left: 1rem"><a href="#">MATCHY</a></div></div>
            </body></html>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl)!!.artists shouldBe
            listOf(ScrapedArtist("LEXY & K-PAUL", ArtistRole.LIVE), ScrapedArtist("MATCHY", ArtistRole.DJ))
    }

    // 211126-AlanFitzpatrick billed the floor's takeover, event 17607 the floor `SECOND FLOOR BY DISCOFORBREAKFAST`, and
    // event 21797 a heading `BZZBZZ TECHNO FLOOR:` over its floor's DJs.
    @Test
    fun `drops a floor credit from the performers and from the rendered rows`() {
        val sourceUrl = "https://club.ritterbutzke.com/event/211126-AlanFitzpatrick"
        for (floor in listOf("Huettenbar Takeover", "SECOND FLOOR BY DISCOFORBREAKFAST", "BZZBZZ TECHNO FLOOR:")) {
            val jsonLd =
                """
                <script type="application/ld+json">[{"@type": "MusicEvent", "name": "Night", "performer":
                [{"@type": "MusicGroup", "name": "Solvane"}, {"@type": "MusicGroup", "name": "$floor"}]}]</script>
                """.trimIndent()
            val rows =
                """<h1>Night</h1><div><p>Line Up:</p><div style="padding-left: 1rem">Solvane</div>
                <div style="padding-left: 1rem">$floor</div></div>"""
            listOf(jsonLd, "").forEach { head ->
                val document = Jsoup.parse("<html><head>$head</head><body>$rows</body></html>", sourceUrl)
                scraper.scrape(document, sourceUrl)!!.artists.map { it.name } shouldBe listOf("Solvane")
            }
        }
    }

    @Test
    fun `reads the pretix widget's shop url`() {
        // The widget renders client-side; its `event` attribute is the only server-rendered copy.
        val unison = scrape("unison", "070826-Unisonw-ZappedRecords-NizarSarakbi-JosefinaTapia")
        unison.ticketUrl!! shouldStartWith "https://tickets.ritterbutzke.com/"
    }

    @Test
    fun `falls back to the Resident Advisor button when there is no pretix widget`() {
        val deeportament = scrape("deeportament", "310726-DeeportamentCommunityw-NicoMorano-OpenAir-Indoor")
        deeportament.ticketUrl!! shouldStartWith "https://de.ra.co/events/"
        deeportament.artists shouldHaveSize 7
    }

    @Test
    fun `publishes no price`() {
        val unison = scrape("unison", "070826-Unisonw-ZappedRecords-NizarSarakbi-JosefinaTapia")
        unison.pricePresale.shouldBeNull()
        unison.priceBoxOffice.shouldBeNull()
        unison.soldOut shouldBe false
    }

    @Test
    fun `reads the night's blurb and cuts the refund terms after it in the same block`() {
        scrape("unison", "070826-Unisonw-ZappedRecords-NizarSarakbi-JosefinaTapia").description!!.let {
            it shouldStartWith "We are the union of creatives.\n\nUnison invites Zapped Records"
            it shouldEndWith "*+ Selector policy*\n\nGet love and give love."
        }
    }

    @Test
    fun `reads the blurb, then one bio per act, and skips the video embeds`() {
        val description = scrape("deeportament", "310726-DeeportamentCommunityw-NicoMorano-OpenAir-Indoor").description!!
        val paragraphs = description.split("\n\n")
        paragraphs.first() shouldStartWith "Deeportament Community is a cult event series from sunny Odessa"
        paragraphs[1] shouldStartWith "Now, Deeportament takes its next step onto the international stage"
        paragraphs[2] shouldStartWith "Belgian DJ and producer Nico Morano"
        paragraphs.last() shouldStartWith "Vlad Yaki – High-Energy House & Tech"
        description shouldNotContain "Cookies"
    }

    @Test
    fun `stores the act's bio without the refund terms and the ticket desk's address (#5112)`() {
        val description = scrape("extrawelt", "100427-WeltauswahlbyExtrawelt").description!!
        description shouldStartWith "Extrawelt – German Techno Pioneers & Live Innovators"
        description shouldEndWith "For fans of: Stephan Bodzin, Dominik Eulberg, Gui Boratto, progressive & melodic techno"
        listOf("Bei Fragen", "Mindestalter", "@", "(at)", "Cookies").forEach { description shouldNotContain it }
    }

    @Test
    fun `cuts the doors-and-timetable note, a presale line before it and a stray byte-order mark`() {
        val sourceUrl = "https://club.ritterbutzke.com/event/281126-Lexy-K-Paul-live"
        val html =
            """
            <html><body><h1>Lexy &amp; K-Paul</h1><div class="row"><div>
            <div class="mt-3"><p>Tickets on sale at 11am CET on Friday</p><p>Einlass ab 22 Uhr // Grundsätzlich veröffentlichen wir
            den timetable vorab nicht.</p><p>Doors open at 10pm // We do not publish the timetable in advance.</p></div>
            <div class="youtube-embedding mt-3"><p>Um dieses Video zu sehen, müssen Sie Cookies akzeptieren.</p></div>
            <div class="mt-3"><p>Lexy &amp; K-Paul – German Club Legends</p><p>&#xFEFF;</p></div>
            </div></div></body></html>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl)!!.description shouldBe "Lexy & K-Paul – German Club Legends"
    }

    @Test
    fun `leaves the description out when the page carries only house text`() {
        val sourceUrl = "https://club.ritterbutzke.com/event/200227-REWI"
        val html =
            """
            <html><body><h1>REWI</h1><div class="row"><div class="mt-3">
            <p>Bei Fragen schreibt bitte eine Mail an <a href="mailto:t-masked@example.de">tickets(at)ritter-butzke.de</a></p>
            <p>Mindestalter 18+</p></div></div></body></html>
            """.trimIndent()
        scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl)!!.description.shouldBeNull()
    }

    @Test
    fun `stores no image for a night whose poster is the image directory (event 21303)`() {
        val sourceUrl = "https://kreuzwerk.club/event/260227-PowerDanceClub"
        val html = """<html><body><h1>Power Dance Club</h1><img class="img-fluid" src="https://kreuzwerk.club/img/" alt=""></body></html>"""
        scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl)!!.imageUrl.shouldBeNull()
    }

    @Test
    fun `returns null for a page without a title`() {
        val sourceUrl = "https://club.ritterbutzke.com/event/070826-Unison"
        val document = Jsoup.parse("<html><body><main></main></body></html>", sourceUrl)
        scraper.scrape(document, sourceUrl).shouldBeNull()
    }
}
