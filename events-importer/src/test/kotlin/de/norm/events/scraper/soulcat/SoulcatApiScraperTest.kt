package de.norm.events.scraper.soulcat

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class SoulcatApiScraperTest {
    private val events = SoulcatApiScraper().scrapePage(fixtureText("soulcat/soulcat-events.json")).events

    private fun event(slug: String) = events.single { it.sourceId.matches(Regex("""soulcat:\d{4}-\d{2}-\d{2}-$slug""")) }

    @Test
    fun `skips the football screenings`() {
        events shouldHaveSize 21
        events.map { it.title } shouldNotContain "BL: BVB – Werder"
    }

    // Events 16090 and 16095: the bar posts its closed days as events of their own.
    @Test
    fun `skips a closed day and keeps the nights beside it`() {
        val nights = SoulcatApiScraper().scrapePage(fixtureText("soulcat/soulcat-closed-days.json")).events

        nights.map { it.eventDate.toString() } shouldContainExactly listOf("2026-12-22", "2026-12-28", "2026-12-30", "2026-12-31")
    }

    @Test
    fun `keeps a night whose title only mentions a closure`() {
        scrapeTitles("closed", "Closed Captions &#8211; Soul &#038; Funk").map { it.title } shouldContainExactly listOf("Closed Captions – Soul & Funk")
    }

    @Test
    fun `reads the DJs before the dash and the genre after it`() {
        val night = event("dj-krawallisch-60s-rnb-soul-blues")

        night.title shouldBe "DJ Krawallisch – 60s RnB, Soul & Blues"
        night.eventType shouldBe EventType.PARTY.name
        night.eventDate shouldBe LocalDate.of(2026, 10, 13)
        night.startTime shouldBe LocalTime.of(18, 30)
        night.endDate shouldBe LocalDate.of(2026, 10, 14)
        night.endTime shouldBe LocalTime.of(1, 0)
        night.genre shouldBe "R&B, Soul, Blues"
        night.artists shouldContainExactly listOf(ScrapedArtist(name = "Krawallisch", role = ArtistRole.DJ))
        night.sourceUrl shouldBe "https://soulcat-berlin.com/events/dj-krawallisch-60s-rnb-soul-blues/"
    }

    @Test
    fun `splits two DJs and cuts the tail markers, marking a free night`() {
        val night = event("djs-lobotomy-mr-bacon-in-the-pan-soul-funk-60s-rnb-free-entry-dancers-welcome-vinyl-only")

        night.title shouldBe "DJs Lobotomy & Mr.Bacon in the Pan – Soul, Funk & 60s RnB"
        night.artists.map { it.name } shouldContainExactly listOf("Lobotomy", "Mr.Bacon in the Pan")
        night.free shouldBe true
    }

    @Test
    fun `cuts markers that follow an ellipsis`() {
        val night = event("dj-amok77-soul-rocknroll")

        night.title shouldBe "DJs DC Reverend & DCO – Working Class Dub – Roots & Dub"
        night.genre shouldBe "Roots, Dub"
        night.artists.map { it.name } shouldContainExactly listOf("DC Reverend", "DCO")
        night.free shouldBe true
    }

    @Test
    fun `reads a house night's head as its genre and names no act`() {
        val night = event("60s-rnb-soul-blues-rocknroll-bartenders-choice-vinyl-only-6")

        night.title shouldBe "60s RnB & Soul & Blues & RocknRoll – Bartenders Choice"
        night.genre shouldBe "R&B, Soul, Blues, Rock'n'Roll"
        night.artists.shouldBeEmpty()
        night.free shouldBe false
    }

    @Test
    fun `leaves the genre to the house genre when the head is the whole title`() {
        val night = event("60s-rnb-soul-vinyl-only")

        night.title shouldBe "60s RnB & Soul"
        night.genre.shouldBeNull()
    }

    @Test
    fun `keeps only the tags of a descriptive genre segment`() {
        val night = event("dj-stulle-scruffy-indie-anthems-some-underground-gems-vinyl-only")

        night.title shouldBe "DJ Stulle – Scruffy Indie Anthems & some Underground Gems"
        night.genre shouldBe "Indie"
        night.artists.map { it.name } shouldContainExactly listOf("Stulle")
    }

    @Test
    fun `leaves no marker in any title`() {
        events.forEach { it.title.lowercase() shouldNotContain "vinyl only" }
    }

    @Test
    fun `keeps the DJ in an alias that carries it`() {
        // Event 7255; the operator confirmed the alias.
        val night =
            """{ "slug": "dj-kassettendeck-soul-rnb-vinyl-only", "title": "DJ Kassettendeck – Soul & RnB –> VINYL ONLY!",
                 "start_date": "2026-10-29 18:30:00", "url": "https://soulcat-berlin.com/events/dj-kassettendeck-soul-rnb-vinyl-only/" }"""

        val page = SoulcatApiScraper().scrapePage("""{ "events": [$night] }""")

        page.events.single().artists shouldContainExactly listOf(ScrapedArtist(name = "DJ Kassettendeck", role = ArtistRole.DJ))
    }

    @Test
    fun `keeps the DJ in Blow-Up's alias, and no other DJ of the bar takes it`() {
        val (blowUp, krawallisch) = scrapeTitles("DJ Blow-Up – Soul, Funk & RnB", "DJ Krawallisch – Soul")

        blowUp.artists.map { it.name } shouldContainExactly listOf("DJ Blow-Up")
        krawallisch.artists.map { it.name } shouldContainExactly listOf("Krawallisch")
    }

    private fun scrapeTitles(vararg titles: String) =
        SoulcatApiScraper()
            .scrapePage(
                titles.withIndex().joinToString(",", """{ "events": [""", "] }") { (index, title) ->
                    """{ "slug": "night-$index", "title": "$title", "start_date": "2026-11-20 18:30:00",
                         "url": "https://soulcat-berlin.com/events/night-$index/" }"""
                }
            ).events

    // Events 13268 and 13266: asterisk runs in the title, and VINYL-SESSION read as a genre.
    @Test
    fun `cuts asterisk runs from the title and keeps VINYL-SESSION out of the genre`() {
        val (lobotomy, cat) =
            scrapeTitles("DJ LOBOTOMY – VINYL-SESSION – Rocksteady Got Soul **60s **", "DJ CAT – 50’s Heartbreakers, Soul & Popcorn *** ***")

        lobotomy.title shouldBe "DJ LOBOTOMY – VINYL-SESSION – Rocksteady Got Soul 60s"
        lobotomy.artists.map { it.name } shouldContainExactly listOf("LOBOTOMY")
        cat.title shouldBe "DJ CAT – 50’s Heartbreakers, Soul & Popcorn"
    }

    // Events 13266, 13267/13268 and 12192 (#5055): the tail is a phrase or carries a night's name.
    @Test
    fun `builds the genre from the tail's tags, without a night's name`() {
        val (cat, rocksteady, sixties) =
            scrapeTitles(
                "DJ CAT – 50’s Heartbreakers, Soul & Popcorn",
                "DJ LOBOTOMY – VINYL-SESSION – Rocksteady Got Soul 60s",
                "DJ LOBOTOMY – VINYL-SESSION 60s"
            )

        cat.genre shouldBe "Soul, Popcorn"
        rocksteady.genre shouldBe "Soul"
        sixties.genre shouldBe "60s"
    }

    @Test
    fun `leaves the Frantic Intros out of the genre (event 18839)`() {
        val night = scrapeTitles("DJ Mr. Bacon in the Pan – Soul, Frantic Intros & Blues").single()

        night.genre shouldBe "Soul, Blues"
        night.artists.map { it.name } shouldContainExactly listOf("Mr. Bacon in the Pan")
    }

    @Test
    fun `gives no genre to a night whose tail is missing or only its format`() {
        val (noTail, formatOnly) = scrapeTitles("DJ Krawallisch", "DJ LOBOTOMY – VINYL-SESSION")

        noTail.genre.shouldBeNull()
        noTail.artists.map { it.name } shouldContainExactly listOf("Krawallisch")
        formatOnly.genre.shouldBeNull()
    }

    @Test
    fun `keeps every style of a real genre list`() {
        scrapeTitles("DJ Preon der Lofi – Kitchen Jazz, Psychedelic & Indie Rock").single().genre shouldBe "Jazz, Psychedelic, Indie"
    }

    @Test
    fun `keeps apart two dates of a recurring night that share one slug`() {
        val recurring =
            listOf("2026-10-20", "2026-10-27").joinToString(",") { date ->
                """{ "slug": "dj-krawallisch", "title": "DJ Krawallisch – Soul", "start_date": "$date 20:00:00",
                     "url": "https://soulcat-berlin.com/event/dj-krawallisch/$date/" }"""
            }

        val page = SoulcatApiScraper().scrapePage("""{ "events": [$recurring] }""")

        page.events.map { it.sourceId } shouldContainExactly
            listOf("soulcat:2026-10-20-dj-krawallisch", "soulcat:2026-10-27-dj-krawallisch")
    }

    @Test
    fun `keys a recycled post by its date, so a later night is a new event and not a move`() {
        // Event 12193: the bar moved post `…-vinyl-only-13` from 23 November to 7 December once the first night was past.
        fun keyOn(date: String) =
            SoulcatApiScraper()
                .scrapePage(
                    """{ "events": [{ "slug": "bartenders-choice-13", "title": "60s RnB & Soul – Bartenders Choice",
                         "start_date": "$date 18:30:00", "url": "https://soulcat-berlin.com/events/bartenders-choice-13/" }] }"""
                ).events
                .single()
                .sourceId

        keyOn("2026-11-23") shouldBe "soulcat:2026-11-23-bartenders-choice-13"
        keyOn("2026-12-07") shouldBe "soulcat:2026-12-07-bartenders-choice-13"
    }
}
