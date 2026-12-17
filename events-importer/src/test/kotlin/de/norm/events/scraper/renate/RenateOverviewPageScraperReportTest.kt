package de.norm.events.scraper.renate

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** Renate rows reported on the site, cut from the homepage as it read on 2026-12-17. */
class RenateOverviewPageScraperReportTest {
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneId.of("Europe/Berlin"))
    private val baseUrl = "https://www.renate.cc/"

    private fun night(
        title: String,
        text: String
    ) = RenateOverviewPageScraper(clock)
        .scrape(
            Jsoup.parse(
                """
                <div class="prog-row">
                  <div class="prog-day">Sat.</div><div class="prog-date">26.12.</div>
                  <div class="prog-title">$title</div>
                  <span class="cat-btn">CLUB</span>
                  <div class="prog-text">$text$INFO</div>
                </div>
                """.trimIndent(),
                baseUrl
            ),
            baseUrl
        ).single()

    @Test
    fun `counts a b2b line's words per side (event 18990)`() {
        val event =
            night(
                "Renate Klubnacht w/ Alfred Anders, Pitaya Soundsystem x Zero Beghe Festival",
                """
                <p><strong>GREEN Pitaya Soundsystem</strong></p>
                <p>Olivier Shiva b2b Angelo Miles b2b Guidon</p>
                <p><strong> RED (hosted by Zero Beghe Festival)</strong></p>
                <p>Alfred Anders</p>
                <p>Nevena Jeremic</p>
                """
            )
        event.artists.filter { it.stage == "GREEN" }.map { it.name } shouldContainExactly listOf("Olivier Shiva", "Angelo Miles", "Guidon")
        event.artists.filter { it.stage == "RED" }.map { it.name } shouldContainExactly listOf("Alfred Anders", "Nevena Jeremic")
    }

    @Test
    fun `credits no promoter for a title name the floor bills with one letter changed (event 18997)`() {
        val event =
            night(
                "Renate Klubnacht w/  Lena Brecht &#038; stinia3000, Ida Daugaard, ābnamā, Chaz Maloney",
                """
                <p><strong>GREEN</strong></p><p>ābnamā</p><p>Albal</p><p>Lena Brecht</p><p>stinia3000 </p>
                <p><strong>BLACK</strong></p><p>Chaz Moloney</p><p>EMIRA</p><p>Mikrotakt</p>
                <p><strong>RED</strong></p><p>Ida Daugaard</p><p>Lewin Paul b2b Kevin STN</p>
                """
            )
        event.promoters.shouldBeEmpty()
        // The Klubnacht's info block holds house notes only.
        event.description.shouldBeNull()
    }

    @Test
    fun `takes a night's own words from the info block (events 18996 and 18998)`() {
        night(
            "OUR HOUSE IS YOUR HOUSE  hosted by Lena Brecht &#038; stinia3000",
            """
            <p>16:00 - 22:00 Uhr  Lena Brecht &amp; Stinia300 Invite</p>
            <div class="info-text"><div><p>OUR HOUSE IS YOUR HOUSE: Free Entry until 20:00 PM Renate is back for a new year.</p></div></div>
            """
        ).description shouldBe "OUR HOUSE IS YOUR HOUSE: Free Entry until 20:00 PM Renate is back for a new year."
        night(
            "FREDDY K PRES. KEY VINYL &#8211; THE BERLIN GATHERING",
            """
            <div class="info-text"><div><p>KEY VINYL POP UP &#8211; The Berlin Gathering &#8211; EXCLUSIVE MERCH + VINYL DJ SETS FOOD + DRINK MARKET &#8212; CURATED &amp; HOSTED BY FREDDY K</p></div></div>
            """
        ).description shouldBe
            "KEY VINYL POP UP – The Berlin Gathering – EXCLUSIVE MERCH + VINYL DJ SETS FOOD + DRINK MARKET — CURATED & HOSTED BY FREDDY K"
    }

    private companion object {
        /** The house notes every Klubnacht row repeats. */
        const val INFO =
            """
            <div class="info-text"><div>
              <p>Renate Klubnacht opens from 22:00.</p>
              <p>Tickets are available on Resident Advisor and at the door. Resident Advisor ticket does not guarantee entry.</p>
              <p>Please note we are fully cashless, we ONLY accept CARD payments at the club.</p>
              <p>Renate should be a safe space for any ethnicity, gender or sexual orientation.</p>
              <p>In case you feel that you have been treated wrongly, please notify our awareness team or our staff.</p>
              <p>Hot Tip: We open from 18:00 Fridays and 16:00 Saturdays.<br />Free till 20:00 and you can stay for klubnacht at no extra cost!</p>
              <p>Friday 18:00 &#8211; 22:00 / Saturday 16:00 &#8211; 22:00</p>
              <p>Our House is Your House for the winter. Much like summer in the garten, you can expect concerts and more!</p>
            </div></div>
            """
    }
}
