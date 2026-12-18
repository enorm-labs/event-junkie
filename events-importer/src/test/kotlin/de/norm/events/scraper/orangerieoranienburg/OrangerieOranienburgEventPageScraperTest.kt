package de.norm.events.scraper.orangerieoranienburg

import de.norm.events.event.EventType
import de.norm.events.scraper.LIST_ITEM
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class OrangerieOranienburgEventPageScraperTest {
    private val scraper = OrangerieOranienburgEventPageScraper()

    private fun scrape(
        fixture: String,
        slug: String
    ) = "https://www.oranienburg-erleben.de/event/$slug/".let { url ->
        scraper.scrape(fixtureDocument("orangerieoranienburg/$fixture", url), url)
    }

    @Test
    fun `a crime dinner filed under food and theatre is a show with its time range, price and ticket link`() {
        val event = scrape("krimi-dinner-adel-vergiftet.html", "krimi-dinner-adel-vergiftet").shouldNotBeNull()

        event.title shouldBe "Krimi-Dinner „Adel vergiftet“"
        event.eventType shouldBe EventType.SHOW.name
        event.eventDate shouldBe LocalDate.of(2026, 12, 17)
        event.startTime shouldBe LocalTime.of(19, 0)
        event.endDate shouldBe LocalDate.of(2026, 12, 17)
        event.endTime shouldBe LocalTime.of(22, 0)
        event.sourceId shouldBe "orangerie_oranienburg:2026-12-17-krimi-dinner-adel-vergiftet"
        event.pricePresale shouldBe BigDecimal("116.10")
        event.free shouldBe false
        event.ticketUrl.shouldNotBeNull() shouldStartWith "https://tourismus-und-kultur-oranienburg.reservix.de/"
        event.imageUrl shouldBe "https://www.oranienburg-erleben.de/wp-content/uploads/item_1129908_pic_1_orig-1200x800.jpg"
        event.description.shouldNotBeNull()
        event.promoters shouldBe emptyList()
        event.artists shouldBe emptyList()
    }

    @Test
    fun `a crime dinner keeps the lists of its text (event 19183)`() {
        val event = scrape("krimi-dinner-adel-vergiftet.html", "krimi-dinner-adel-vergiftet").shouldNotBeNull()

        event.description
            .shouldNotBeNull()
            .lines()
            .filter { it.startsWith(LIST_ITEM) }
            .shouldNotBeEmpty()
    }

    @Test
    fun `a show printed over two days is one night on its first day, and an outside organiser is its promoter`() {
        val event = scrape("magie-der-travestie.html", "magie-der-travestie-die-nacht-der-ikonen").shouldNotBeNull()

        event.eventDate shouldBe LocalDate.of(2027, 2, 5)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.endDate.shouldBeNull()
        event.endTime.shouldBeNull()
        event.pricePresale shouldBe BigDecimal("47.00")
        event.promoters shouldContainExactly listOf("Känguruh Production Konzertagentur GmbH")
    }

    @Test
    fun `a reading keeps the adult price and lists the concession in the note`() {
        val event = scrape("roland-jankowsky-liest.html", "roland-jankowsky-liest-over-is-back").shouldNotBeNull()

        event.eventType shouldBe EventType.READING.name
        event.pricePresale shouldBe BigDecimal("29.00")
        event.priceNote shouldBe "Erwachsene: 29,00 €; Ermäßigt: 24,00 €"
        event.artists.map { it.name } shouldBe listOf("Roland Jankowsky")
    }

    @Test
    fun `a show bills the act its title names when the text spells it (event 19177)`() {
        val url = "https://www.oranienburg-erleben.de/event/stefan-juergens-nenn-es-liebe/"
        val html =
            """
            <h1 class="post_title">Stefan Jürgens – Nenn‘ es Liebe</h1>
            <div class="post_taxonomy"><span class="term-1 term-theater-tanz-kabarett">Theater</span></div>
            <div class="post_custom_field location_name"><span class="w-post-elm-value">Orangerie im Schlosspark Oranienburg</span></div>
            <div class="post_custom_field datum_von"><span class="w-post-elm-value">20.03.2027</span></div>
            <div class="post_content" itemprop="text"><p>Nennˋ es Liebe – Mutwillige Liebesergüsse<br />Eine Leseperformance mit Stefan Jürgens</p></div>
            """.trimIndent()

        scraper
            .scrape(Jsoup.parse(html, url), url)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe listOf("Stefan Jürgens")
    }

    @Test
    fun `a show whose title names a programme bills no act`() {
        scrape("magie-der-travestie.html", "magie-der-travestie-die-nacht-der-ikonen").shouldNotBeNull().artists shouldBe emptyList()
    }

    @Test
    fun `a classical concert is out of scope`() {
        scrape("festliches-weihnachtskonzert.html", "festliches-weihnachtskonzert").shouldBeNull()
    }

    @Test
    fun `only a stage category types a night`() {
        OrangerieOranienburgEventPageScraper.eventTypeOf(listOf("essen-und-trinken")).shouldBeNull()
        OrangerieOranienburgEventPageScraper.eventTypeOf(listOf("workshop-seminar", "kinder-und-jugendliche")).shouldBeNull()
        OrangerieOranienburgEventPageScraper.eventTypeOf(listOf("rock-pop-jazz")) shouldBe EventType.CONCERT.name
        OrangerieOranienburgEventPageScraper.eventTypeOf(listOf("klassisches-konzert-oper", "theater-tanz-kabarett")).shouldBeNull()
    }
}
