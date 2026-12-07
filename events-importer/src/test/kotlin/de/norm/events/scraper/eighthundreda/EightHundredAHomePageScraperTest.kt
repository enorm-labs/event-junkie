package de.norm.events.scraper.eighthundreda

import de.norm.events.event.EventType
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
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

class EightHundredAHomePageScraperTest {
    private val baseUrl = "https://www.800aberlin.com/"
    private val events =
        EightHundredAHomePageScraper().scrape(
            fixtureDocument("eighthundreda/800a-home.html", baseUrl),
            baseUrl
        )

    private fun event(slug: String) = events.single { it.sourceUrl.endsWith("/events/$slug") }

    @Test
    fun `reads the calendar rows and leaves out the courses`() {
        events shouldHaveSize 31
        events.map { it.title } shouldNotContain "Improv Beginners"
    }

    @Test
    fun `reads a burlesque night in Berlin time with doors, price, performers and image`() {
        val show = event("naughty-horror-show-Oct-25")

        show.sourceId shouldBe "eight_hundred_a:911d5e72-4ce4-4822-9a7d-d2a70eab9883"
        show.eventType shouldBe EventType.SHOW.name
        show.eventDate shouldBe LocalDate.of(2026, 10, 25)
        show.startTime shouldBe LocalTime.of(19, 0)
        show.doorsTime shouldBe LocalTime.of(18, 0)
        show.endTime shouldBe LocalTime.of(22, 0)
        show.pricePresale shouldBe BigDecimal("17.56")
        show.ticketUrl!! shouldStartWith "https://rausgegangen.de/en/events/naughty-horror-show-0/"
        show.imageUrl shouldBe "https://pkuixlkyxclroyymxkyf.supabase.co/storage/v1/object/public/event-images/09572761-ec5c-4078-97f8-9f9bf8f3ea3c.png"
        show.artists shouldContainExactly listOf(ScrapedArtist("Alice La Douce"), ScrapedArtist("Harpy Fatale"))
        show.promoters.shouldBeEmpty()
        show.descriptionAlt!! shouldStartWith "GET READY"
    }

    @Test
    fun `reads the Thursday open stage as a donation concert, not a free one`() {
        val night = event("thursday-night-special-Oct-29")

        night.eventType shouldBe EventType.CONCERT.name
        night.subtitle shouldBe "Open stage & Variety"
        night.free shouldBe false
        night.priceNote shouldBe "Donation 5–10 €"
        night.pricePresale.shouldBeNull()
        night.artists.shouldBeEmpty()
    }

    @Test
    fun `drops a placeholder time and keeps the date`() {
        val comedy = event("xhuliano-dule-remuntada-Oct-30")

        comedy.eventType shouldBe EventType.COMEDY.name
        comedy.eventDate shouldBe LocalDate.of(2026, 10, 30)
        comedy.startTime.shouldBeNull()
        comedy.doorsTime.shouldBeNull()
        comedy.endTime.shouldBeNull()
        comedy.artists shouldContainExactly listOf(ScrapedArtist("XHULIANO DULE"))
        comedy.descriptionAlt.shouldBeNull()
    }

    @Test
    fun `bills an external host as the promoter`() {
        event("drunk-classics-Oct-24-1").promoters shouldContainExactly listOf("Drunk Classics Berlin")
        event("b-movie-night-chopping-mall-1986-Nov-25").eventType shouldBe EventType.SCREENING.name
    }

    @Test
    fun `cuts a run of empty lines in both languages to one (event 15888)`() {
        val html =
            fixtureText("eighthundreda/800a-home.html")
                .replace("""HELL 🔥😈\\n\\nBerlin""", """HELL 🔥😈\\n\\n \\n\\n\\nBerlin""")
        val show =
            EightHundredAHomePageScraper()
                .scrape(Jsoup.parse(html, baseUrl), baseUrl)
                .single { it.sourceUrl.endsWith("/events/naughty-horror-show-Oct-25") }

        show.description!! shouldStartWith "GET READY FOR A NIGHT STRAIGHT OUT OF HELL 🔥😈\n\nBerlin"
        show.descriptionAlt!! shouldStartWith "GET READY FOR A NIGHT STRAIGHT OUT OF HELL 🔥😈\n\nBerlin"
    }

    @Test
    fun `bills the last name of a performers line typed as a sentence (event 17011)`() {
        val html =
            fixtureText("eighthundreda/800a-home.html")
                .replace("Alice La Douce, Harpy Fatale", "Alice La Douce, Poppe, and Harpy Fatale. ")
        val show =
            EightHundredAHomePageScraper()
                .scrape(Jsoup.parse(html, baseUrl), baseUrl)
                .single { it.sourceUrl.endsWith("/events/naughty-horror-show-Oct-25") }

        show.artists.map { it.name } shouldContainExactly listOf("Alice La Douce", "Poppe", "Harpy Fatale")
    }

    @Test
    fun `reads each published second tier into the presale, the door or the note (#6093)`() {
        event("multilingual-impro-jam-Nov-22").let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe
            Triple(BigDecimal("10"), BigDecimal("12"), null)
        event("comedy-shorts-Nov-13").let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe
            Triple(BigDecimal("12"), BigDecimal("14"), null)
        event("house-of-spice-cabaret-Dec-12").let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe
            Triple(BigDecimal("25.8"), null, "Early bird 20 €")
        event("drunk-classics-Oct-24-1").let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe
            Triple(BigDecimal("14"), null, "reduced 10 €")
    }

    @Test
    fun `keeps a concession tier with a comma in its label as the note (#6093)`() {
        val event = scrapeRow(""""price_euros":15,"price_label":"regular","price_secondary_euros":10,"price_secondary_label":"Student, Unemployed"""")

        event.pricePresale shouldBe BigDecimal("15")
        event.priceBoxOffice.shouldBeNull()
        event.priceNote shouldBe "Student, Unemployed 10 €"
    }

    @Test
    fun `reads a door or presale label in any case and spacing (#6093)`() {
        scrapeRow(""""price_euros":12,"price_label":" PRE-SALES ","price_secondary_euros":14,"price_secondary_label":"  On The  DOOR """")
            .let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe Triple(BigDecimal("12"), BigDecimal("14"), null)
        scrapeRow(""""price_euros":12,"price_label":"Door","price_secondary_euros":10,"price_secondary_label":"Online"""")
            .let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe Triple(BigDecimal("10"), BigDecimal("12"), null)
    }

    @Test
    fun `moves a regular first tier to the door when the second tier sells online (#6093)`() {
        scrapeRow(""""price_euros":15,"price_label":"regular","price_secondary_euros":12,"price_secondary_label":"online"""")
            .let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe Triple(BigDecimal("12"), BigDecimal("15"), null)
    }

    @Test
    fun `keeps a second tier of the first tier's kind, or with no label, as the note (#6093)`() {
        scrapeRow(""""price_euros":12,"price_label":"Presale","price_secondary_euros":10,"price_secondary_label":"online"""")
            .let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe Triple(BigDecimal("12"), null, "online 10 €")
        scrapeRow(""""price_euros":15,"price_label":"regular","price_secondary_euros":12.5,"price_secondary_label":null""")
            .let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe Triple(BigDecimal("15"), null, "12.50 €")
    }

    @Test
    fun `reads a one-tier row as the presale, or the door when its label says so (#6093)`() {
        event("naughty-horror-show-Oct-25").let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe
            Triple(BigDecimal("17.56"), null, null)
        scrapeRow(""""price_euros":12,"price_label":"on the door","price_secondary_euros":null,"price_secondary_label":null""")
            .let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe Triple(null, BigDecimal("12"), null)
    }

    @Test
    fun `keeps a donation row's note and adds a concession tier after it (#6093)`() {
        event("duck-duck-laugh-mar-25").let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe
            Triple(BigDecimal("10"), null, "Donation")
        scrapeRow(
            """"is_donation_based":true,"price_euros":15,"price_label":"regular","price_secondary_euros":10,""" +
                """"price_secondary_label":"Student, Unemployed""""
        ).let { Triple(it.pricePresale, it.priceBoxOffice, it.priceNote) } shouldBe
            Triple(BigDecimal("15"), null, "Donation; Student, Unemployed 10 €")
    }

    /** One published comedy row with [priceFields] spliced in, behind the island the page carries. */
    private fun scrapeRow(priceFields: String): ScrapedEvent {
        val row =
            """{"id":"r1","status":"published","title_en":"Row","starts_at":"2026-12-20T19:00:00+00:00","share_slug":"row",""" +
                """"category":{"slug":"comedy"},$priceFields}"""
        val props = SCRAPER_JSON.writeValueAsString(mapOf("calendarEvents" to listOf(0, "[$row]")))
        val island = Jsoup.parse("<astro-island component-url=\"/EventsSection.js\"></astro-island>", baseUrl)
        island.selectFirst("astro-island")!!.attr("props", props)
        return EightHundredAHomePageScraper().scrape(island, baseUrl).single()
    }

    @Test
    fun `answers nothing for a page without the island`() {
        EightHundredAHomePageScraper().scrape(Jsoup.parse("<html><body></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }
}
