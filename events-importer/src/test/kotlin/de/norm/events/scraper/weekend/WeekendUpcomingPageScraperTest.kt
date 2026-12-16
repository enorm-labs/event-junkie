package de.norm.events.scraper.weekend

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class WeekendUpcomingPageScraperTest {
    private val sourceUrl = "https://www.weekendclub.berlin/upcoming"
    private val scraper = WeekendUpcomingPageScraper()

    private val events by lazy {
        scraper.scrape(fixtureDocument("weekend/weekend-upcoming.html", sourceUrl), sourceUrl)
    }

    private fun event(title: String) = events.first { it.title == title }

    private fun djs(title: String) = event(title).artists.map { it.name }

    @Test
    fun `reads the upcoming nights and leaves out the past ones`() {
        events shouldHaveSize 14
        events.minOf { it.eventDate } shouldBe LocalDate.of(2026, 10, 16)
        events.maxOf { it.eventDate } shouldBe LocalDate.of(2026, 12, 31)
        events.map { it.sourceId }.distinct() shouldHaveSize 14
    }

    @Test
    fun `maps a night with its overnight end, ticket shop and DJs`() {
        val operator = event("WKND X OPERATOR")

        operator.eventType shouldBe "PARTY"
        operator.eventDate shouldBe LocalDate.of(2026, 11, 13)
        operator.startTime shouldBe LocalTime.of(22, 0)
        operator.endDate shouldBe LocalDate.of(2026, 11, 14)
        operator.endTime shouldBe LocalTime.of(6, 0)
        operator.doorsTime.shouldBeNull()
        operator.sourceUrl shouldBe "https://www.weekendclub.berlin/upcoming/d83xspd4cy8bk5d-ng5ha"
        operator.sourceId shouldBe "weekend:d83xspd4cy8bk5d-ng5ha"
        operator.ticketUrl shouldBe "https://xceed.me/en/berlin/event/wknd-x-operator-2/243252/channel/weekend-club-berlin"
        operator.imageUrl!! shouldStartWith "https://images.squarespace-cdn.com/"
        operator.description!! shouldStartWith "🖤 WKND X OPERATOR\n"
        operator.description shouldContain "Hosted by Dennis Beutler"
        // Event 13502: a `<p>` is a paragraph, a `<br>` inside it a line break.
        operator.description shouldContain "(please check our Instagram for updates)\n\nOn November 13th, OPERATOR returns"
        operator.artists.map { it.name to it.role } shouldContainExactly listOf("Dennis Beutler" to ArtistRole.DJ)
    }

    @Test
    fun `reads the ticket shop from the Xceed anchor the page has used since 2026-11-26`() {
        // Event 13969: the shop link is an anchor, and the page holds no iframe any more.
        val html =
            """
            <article class="eventlist-event eventlist-event--upcoming">
              <h1><a class="eventlist-title-link" href="/upcoming/heartbreaksandpromises-xmas">HEARTBREAKS &amp; PROMISES – XMAS EDITION</a></h1>
              <time class="event-date" datetime="2026-12-26">Sat, 26 Dec</time>
              <div class="eventlist-description"><div class="sqs-html-content"><p>Xmas edition</p></div>
                <div class="wknd-xceed-wrapper"><a class="wknd-xceed-link" href="https://xceed.me/en/berlin/event/heartbreaks-promises-xmas/252257/channel/weekend-club-berlin">Tickets</a></div>
              </div>
            </article>
            """.trimIndent()

        val night = scraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl).single()

        night.ticketUrl shouldBe "https://xceed.me/en/berlin/event/heartbreaks-promises-xmas/252257/channel/weekend-club-berlin"
    }

    @Test
    fun `keeps a dated slug whole`() {
        event("80'S & 90'S PARTY VOL. 2").sourceId shouldBe "weekend:2026/10/8/80s-90s-party-vol-2"
    }

    @Test
    fun `reads a DJ line-up paragraph`() {
        djs("80'S & 90'S PARTY VOL. 2") shouldContainExactly listOf("Bat", "DEGREE", "Rokit")
    }

    @Test
    fun `reads a Line-Up list that follows another line of its paragraph (event 17160)`() {
        val html =
            """
            <article class="eventlist-event eventlist-event--upcoming">
              <h1><a class="eventlist-title-link" href="/upcoming/heartbreaksandpromises-valentines-day">HEARTBREAKS &amp; PROMISES – VALENTINE'S DAY</a></h1>
              <time class="event-date" datetime="2027-02-13">Sat, 13 Feb</time>
              <div class="eventlist-description"><div class="sqs-html-content">
                <p>No filler, just bangers.</p>
                <p>Genres: Lovesongs, R&amp;B, Hip Hop, Oldschool, Pop<br>Line-Up:<br>🎧 HB&amp;P Soundsystem<br>🎧 Rokit</p>
                <p>Ready to feel something?</p>
              </div></div>
            </article>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(html, sourceUrl), sourceUrl)
            .single()
            .artists
            .map { it.name } shouldContainExactly
            listOf("HB&P Soundsystem", "Rokit")
    }

    @Test
    fun `reads only the headphone lines of a Line-Up list and no unnamed DJs (event 18832)`() {
        val html =
            """
            <article class="eventlist-event eventlist-event--upcoming">
              <h1><a class="eventlist-title-link" href="/upcoming/propaganda-pre-new-years-eve">PROPAGANDA – PRE NEW YEAR'S EVE</a></h1>
              <time class="event-date" datetime="2026-12-30">Wed, 30 Dec</time>
              <div class="eventlist-description"><div class="sqs-html-content">
                <p>Genres: Pop, House, 90s, 2000s, Disco, R&amp;B, All-Time Classics<br>Line-Up:<br>🎧 Hot DJs<br>🎧 Rokit<br>🎤 Hosting &amp; Live on Stage<br>👑 Drag Show</p>
                <p>See you on the dancefloor!</p>
              </div></div>
            </article>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(html, sourceUrl), sourceUrl)
            .single()
            .artists
            .map { it.name } shouldContainExactly
            listOf("Rokit")
    }

    @Test
    fun `drops the role label after a name (issue 6679)`() {
        val html =
            """
            <article class="eventlist-event eventlist-event--upcoming">
              <h1><a class="eventlist-title-link" href="/upcoming/school-of-hip-hop-2027-season-opener">SCHOOL OF HIP HOP – 2027 SEASON OPENER</a></h1>
              <time class="event-date" datetime="2027-01-09">Sat, 9 Jan</time>
              <div class="eventlist-description"><div class="sqs-html-content">
                <p>🎶 LINE UP:<br>Amuze · Visiting Professor<br>Rokit · Resident Professor<br>Omso · Visiting Professor<br>Harris · Resident<br>Gallus · Host</p>
              </div></div>
            </article>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(html, sourceUrl), sourceUrl)
            .single()
            .artists
            .map { it.name } shouldContainExactly
            listOf("Amuze", "Rokit", "Omso", "Harris", "Gallus")
    }

    @Test
    fun `reads the line-up of each room`() {
        djs("NEW YEAR'S EVE 2026/27 – ROOFTOP OVER BERLIN") shouldContainExactly
            listOf("Harris", "Gallus", "Rokit", "Dennis Beutler", "PayPaul", "Miguel", "Jacques Dupont")
    }

    @Test
    fun `reads a DJs line and drops its continuation`() {
        djs("PORNFILM FESTIVAL AFTERPARTY") shouldContainExactly
            listOf("pomoZ", "JayCap", "Ivo Bischoff", "Sara Moshiri", "DÖRTE", "SONY STRAIGHT")
    }

    @Test
    fun `bills the members of a crew`() {
        djs("WKND X THE MICHELINS") shouldContainExactly listOf("Phonique", "Misha Svirid")
        // The members play b2b (#5753).
        event("WKND X THE MICHELINS").artists.map { it.b2bWithPrevious } shouldContainExactly listOf(false, true)
    }

    @Test
    fun `a line-up of styles bills nobody`() {
        event("LAtin FIESTA").artists.shouldBeEmpty()
        event("LAtin FIESTA").ticketUrl.shouldBeNull()
    }

    @Test
    fun `a night without a line-up paragraph bills nobody`() {
        event("WKND X STUCK IN SPACE – PRE HALLOWEEN").artists.shouldBeEmpty()
    }

    @Test
    fun `a page without events yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Nothing planned</p></body></html>", sourceUrl), sourceUrl).shouldBeEmpty()
    }
}
