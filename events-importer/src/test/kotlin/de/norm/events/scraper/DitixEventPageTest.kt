package de.norm.events.scraper

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.ZonedDateTime

/** Unit tests for [readDitixEventPage], against saved copies of two ditix pages with different description layouts. */
class DitixEventPageTest {
    private val ue30 by lazy { read("ditix-ue30-party.html", "https://partytickets.ditix.shop/event/4rq6wf1vsjof40zj") }
    private val mega by lazy { read("ditix-mega-party.html", "https://partytickets.ditix.shop/event/8e1wvlbon925j1x0") }

    private fun read(
        file: String,
        url: String
    ) = readDitixEventPage(fixtureDocument("ditix/$file", url)).shouldNotBeNull()

    @Test
    fun `the start and the end come from the page's timestamps in Berlin time`() {
        ue30.name shouldBe "Ü30 PARTY BERLIN"
        ue30.start shouldBe ZonedDateTime.parse("2027-04-03T22:00+02:00[Europe/Berlin]")
        ue30.end shouldBe ZonedDateTime.parse("2027-04-04T04:00+02:00[Europe/Berlin]")
    }

    @Test
    fun `the description is the prose before the first labelled block, without the contact blocks`() {
        val description = ue30.description.shouldNotBeNull()
        description shouldStartWith "Samstag, den 03.04. ab 22 Uhr"
        description shouldEndWith "Raus aus der Routine, rein ins Vergnügen – wir sehen uns auf der Tanzfläche!"
        description shouldNotContain "MUSIK"
        description shouldNotContain "12345678"
        description shouldNotContain "@"
    }

    @Test
    fun `labels written as Musik with a colon and an emoji end the prose too`() {
        val description = mega.description.shouldNotBeNull()
        description shouldStartWith "Am Samstag, den 20.03.2027"
        description shouldEndWith "sei dabei! 🚀"
        description shouldNotContain "Datum"
    }

    @Test
    fun `the presale price is the amount on the VVK or Vorverkauf line`() {
        ue30.pricePresale shouldBe "11.99".toBigDecimal()
        mega.pricePresale shouldBe "9.99".toBigDecimal()
    }

    @Test
    fun `the styles are the listing lines under the music label, without the by credit or a sentence`() {
        ue30.genre shouldBe "House, Pop, RnB, 80s, 90s, 2000er & 2010er Classics"
        mega.genre shouldBe "Pop, Dance, Hip Hop, RnB"
    }

    @Test
    fun `the website is the domain under the website label`() {
        ue30.website shouldBe "https://www.ue30party-berlin.de"
        mega.website shouldBe "https://www.diemegaparty.de"
    }

    @Test
    fun `a page without the Next data payload yields nothing`() {
        readDitixEventPage(Jsoup.parse("<html><body><h1>Shop</h1></body></html>")).shouldBeNull()
    }

    @Test
    fun `a description without labels is all prose and has no price, styles or website`() {
        val page = readDitixEventPage(nextData("""{"name":"X","description":"<p>Nur Text.</p><p>Mehr Text.</p>"}""")).shouldNotBeNull()
        page.description shouldBe "Nur Text.\n\nMehr Text."
        page.pricePresale.shouldBeNull()
        page.genre.shouldBeNull()
        page.website.shouldBeNull()
        page.start.shouldBeNull()
    }

    @Test
    fun `only a ditix shop's event page counts as one`() {
        isDitixEventPage("https://partytickets.ditix.shop/event/4rq6wf1vsjof40zj").shouldBeTrue()
        isDitixEventPage("https://hausofus.ditix.shop/event/66p0v12m0t41xn3m").shouldBeTrue()
        isDitixEventPage("https://partytickets.ditix.shop/checkout/4rq6wf1vsjof40zj").shouldBeFalse()
        isDitixEventPage("https://www.newyearseve.berlin/").shouldBeFalse()
    }

    private fun nextData(event: String) =
        Jsoup.parse("""<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"event":$event}}}</script>""")
}
