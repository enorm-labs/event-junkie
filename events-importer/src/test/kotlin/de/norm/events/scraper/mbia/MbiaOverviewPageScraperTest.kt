package de.norm.events.scraper.mbia

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.wixFitted
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class MbiaOverviewPageScraperTest {
    private val scraper = MbiaOverviewPageScraper()
    private val baseUrl = "https://www.m-bia.de/veranstaltungen"

    private fun scrape(fixture: String) = scraper.scrape(fixtureDocument("mbia/$fixture", baseUrl), baseUrl)

    private val events by lazy { scrape("mbia-veranstaltungen.html").associateBy { it.title } }

    @Test
    fun `reads every record of the collection, past nights included`() {
        events.keys shouldContainExactlyInAnyOrder
            listOf(
                "Silvester Bäng 2026 by Intoxication",
                "Rave Cage w/ Blondee & Bassmassage",
                "GOA MAGIC pres. REVERENCE",
                "9Y TEKKNOLOGIE",
                "Nyctophilia Halloween SPCL",
                "Hypenotic",
                "Inception with Luminatix",
                "VEXED presents BERBA",
                "Sanctus pres. Diztorted [Belfast]"
            )
    }

    @Test
    fun `keeps the Berlin date and drops the time no page prints`() {
        // 2026-10-30T21:00Z is 22:00 in winter time; 2026-03-20T20:00Z is 21:00 before the clocks change.
        events.getValue("Nyctophilia Halloween SPCL").eventDate shouldBe LocalDate.of(2026, 10, 30)
        events.getValue("Hypenotic").eventDate shouldBe LocalDate.of(2026, 3, 20)
        events.values.forEach { it.startTime.shouldBeNull() }
    }

    @Test
    fun `maps a record to a club night with its page, styles, flyer and id`() {
        val night = events.getValue("9Y TEKKNOLOGIE")

        night.eventType shouldBe EventType.PARTY.name
        night.sourceId shouldBe "m_bia:06b37d6c-b323-4902-8a99-e5cf415470aa"
        night.sourceUrl shouldBe "https://www.m-bia.de/events/efn-november-2026"
        night.genre shouldBe "Tekkno, Hardtekk, Hardtechno"
        night.imageUrl shouldBe wixFitted("f2ae2b_7a2dde53600044ad82832dd41c344a21~mv2.jpg")
        night.description.shouldBeNull()
    }

    @Test
    fun `keeps a flyer stored as a plain URL`() {
        events.getValue("GOA MAGIC pres. REVERENCE").imageUrl!! shouldStartWith "https://lh3.googleusercontent.com/d/"
    }

    @Test
    fun `reads the description and trims a title's trailing newline`() {
        events.getValue("Inception with Luminatix").description!! shouldStartWith "14 | NOV"
    }

    @Test
    fun `keeps a ticket link only when it sells one night`() {
        events.getValue("Nyctophilia Halloween SPCL").ticketUrl shouldBe "https://de.ra.co/events/2481473"
        events.getValue("Inception with Luminatix").ticketUrl!! shouldStartWith "https://www.eventbrite.de/e/"
        events.getValue("Rave Cage w/ Blondee & Bassmassage").ticketUrl.shouldBeNull()
    }

    private val december by lazy { scrape("mbia-veranstaltungen-2026-12.html").associateBy { it.sourceId.removePrefix("m_bia:") } }

    // #6312: a night sold on Eventim Light carries only the embed URL; an RA promoter page still sells none.
    @Test
    fun `takes the Eventim Light shop from the embed URL when the ticket link is missing or sells no night`() {
        december.getValue("4485b8bb-9da2-4ffd-9a43-2ea483580cdb").ticketUrl shouldBe
            "https://www.eventim-light.com/de/a/645cd56ac31d9b21e43c5631/e/6b0e92be0babea4acabff857"
        december.getValue("5f6dee97-dfce-45cb-bec1-554598354864").ticketUrl shouldBe
            "https://www.eventim-light.com/de/a/645cd56ac31d9b21e43c5631/e/6ae087cf26d33ed7b3d41e04?lang=en"
        december.getValue("26e4ab61-4c92-4e24-8a3f-cc9bedbec541").ticketUrl shouldBe "https://de.ra.co/events/2510316"
        december.getValue("e891e43c-c486-4722-b1ae-d38eff4c1ebc").ticketUrl.shouldBeNull()
    }

    @Test
    fun `names the floor of each act when both floors have acts, without the style line`() {
        events.getValue("Nyctophilia Halloween SPCL").artists shouldContainExactly
            listOf("Vansessy", "NYXEA", "SON!CA", "Kimberly", "Särathonin").map { ScrapedArtist(it, ArtistRole.DJ, stage = "Arena Floor") } +
            listOf("Alica Røugh", "Shanty", "Erin_onair", "Lisa Mona").map { ScrapedArtist(it, ArtistRole.DJ, stage = "Bunker Floor") }
    }

    @Test
    fun `drops emoji, a floor note and a placeholder`() {
        events.getValue("GOA MAGIC pres. REVERENCE").artists.map { it.name to it.stage } shouldContainExactly
            listOf("Reverence", "Daora", "Lewii", "Baraquz", "John Kotti", "Joki").map { it to "Arena Floor" } + ("Støffwechsel" to "Bunker Floor")
        events.getValue("Rave Cage w/ Blondee & Bassmassage").artists shouldContainExactly
            listOf(ScrapedArtist("Blondee", ArtistRole.DJ), ScrapedArtist("Bassmassage", ArtistRole.DJ))
    }

    @Test
    fun `drops a contest slot and the city an act comes from`() {
        events
            .getValue("VEXED presents BERBA")
            .artists
            .map { it.name }
            .none { it.contains("CONTEST", ignoreCase = true) } shouldBe true
        events
            .getValue("Sanctus pres. Diztorted [Belfast]")
            .artists
            .first()
            .name shouldBe "Diztorted"
    }

    // `PsyLab – Escape the Grey` (2026-11-28) billed its birthday note.
    @Test
    fun `drops a birthday note printed among the acts`() {
        val html =
            fixtureDocument("mbia/mbia-veranstaltungen.html", baseUrl).outerHtml().replace("Vansessy", "Klausis BDay Bash (FYT Bunker Floor)")

        val night = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single { it.title == "Nyctophilia Halloween SPCL" }

        night.artists.take(2).map { it.name } shouldContainExactly listOf("NYXEA", "SON!CA")
    }

    // `Nebula x Inception` (2026-12-26) billed both floors' headings (#6441).
    @Test
    fun `drops a floor heading above the acts and keeps the fixed floor names`() {
        val html =
            fixtureDocument("mbia/mbia-veranstaltungen.html", baseUrl)
                .outerHtml()
                .replace(">Vansessy<", ">🌀 <strong>PSY FLOOR</strong></p><p>Vansessy<")
                .replace(">Alica Røugh<", ">⚡ <strong>Techno &amp; Bounce Floor</strong></p><p>Alica Røugh<")

        val night = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single { it.title == "Nyctophilia Halloween SPCL" }

        night.artists shouldContainExactly events.getValue("Nyctophilia Halloween SPCL").artists
    }

    @Test
    fun `reads a trailing LIVE as a live set`() {
        val acts = events.getValue("9Y TEKKNOLOGIE").artists

        acts.take(2) shouldContainExactly listOf(ScrapedArtist("D-FENCE", ArtistRole.LIVE), ScrapedArtist("FABITEKK", ArtistRole.LIVE))
        acts.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.LIVE)
    }

    @Test
    fun `a night without a lineup or a title marker has no acts`() {
        events.getValue("Silvester Bäng 2026 by Intoxication").artists.shouldBeEmpty()
    }

    @Test
    fun `a night without a lineup takes its acts from the title`() {
        actsFromTitle("Rave Cage with Dr. Sheppat & NYXEA").map { it.name } shouldContainExactly listOf("Dr. Sheppat", "NYXEA")
        actsFromTitle("GOA Herbst Edition [pres. Naturalize, Vertigos]").map { it.name } shouldContainExactly listOf("Naturalize", "Vertigos")
        actsFromTitle("Freakquency").shouldBeEmpty()
    }

    @Test
    fun `a Goa night named in the title gets the Goa style`() {
        mbiaGenre(listOf("Progressive Psytrance", "Proggy"), "GOA MAGIC pres. REVERENCE") shouldBe "Progressive Psytrance, Goa"
        mbiaGenre(listOf("Fullon", "Proggy"), "PsyLab with FLEGMA") shouldBe "Full-On, Progressive Psytrance"
        mbiaGenre(listOf("Hard Trance"), "Goanautika Nikolaus Special") shouldBe "Hard Trance, Goa"
        mbiaGenre(listOf("Techno"), "Goalkeeper Rave") shouldBe "Techno"
        mbiaGenre(emptyList(), "Inception").shouldBeNull()
    }

    @Test
    fun `reads the doors time a description line states`() {
        events.getValue("GOA MAGIC pres. REVERENCE").doorsTime shouldBe LocalTime.of(23, 0)
        events.getValue("Sanctus pres. Diztorted [Belfast]").doorsTime shouldBe LocalTime.of(23, 0)
        events.getValue("Nyctophilia Halloween SPCL").doorsTime.shouldBeNull()
    }

    @Test
    fun `reads a doors line in each spelling the club writes`() {
        mbiaDoorsTime("Am 20. November.\n🕚 Einlass: 23:00 Uhr") shouldBe LocalTime.of(23, 0)
        mbiaDoorsTime("🕚 Doors Open: 23:00 Uhr") shouldBe LocalTime.of(23, 0)
        mbiaDoorsTime("🕚 Doors Open: 23:00") shouldBe LocalTime.of(23, 0)
        mbiaDoorsTime("🚪 Doors: 22.30") shouldBe LocalTime.of(22, 30)
    }

    @Test
    fun `leaves a clock in prose and a text without a time unread`() {
        mbiaDoorsTime("📅 21.11. ab 23 Uhr").shouldBeNull()
        mbiaDoorsTime("The party starts at 11:00 PM, we open our doors at 23:00").shouldBeNull()
        mbiaDoorsTime("Alle VVK-Tickets bieten bevorzugten Einlass").shouldBeNull()
        mbiaDoorsTime(null).shouldBeNull()
    }

    @Test
    fun `a page without the collection yields nothing`() {
        scrape("mbia-veranstaltungen-no-collection.html").shouldBeEmpty()
    }

    // `Crazy X3 Back 2 Back only` (event 20189) billed both style lines and its `uvm.`.
    @Test
    fun `drops a style line with colons and an uvm, and closes up spaced letters`() {
        val html =
            fixtureDocument("mbia/mbia-veranstaltungen.html", baseUrl)
                .outerHtml()
                .replace(">Vansessy<", ">Arena :: Hard Bounce // Hard Trance // Reverse Bass&nbsp;</p><p>L X S</p><p>uvm.<")
                .replace(">Alica Røugh<", ">Bunker :: Hardtechno // Techno // Schranz<")

        val names =
            scraper
                .scrape(Jsoup.parse(html, baseUrl), baseUrl)
                .single { it.title == "Nyctophilia Halloween SPCL" }
                .artists
                .map { it.name }

        names.filter { "//" in it || "uvm" in it }.shouldBeEmpty()
        names.filter { it.startsWith("L") && it.length <= "L X S".length } shouldContainExactly listOf("LXS")
    }

    // Event 20189 prints the act with its partner on one line. The import splits the line at the `B2B`.
    @Test
    fun `closes up spaced letters on either side of a B2B, and in no other name`() {
        val billed = listOf("L X S&nbsp;B2B EiLØ", "EiLØ b2b L X S", "DJ X", "Type O Negative", "DJ X B2B Type O Negative")
        val html =
            fixtureDocument("mbia/mbia-veranstaltungen.html", baseUrl)
                .outerHtml()
                .replace(">Vansessy<", billed.joinToString("</p><p>", prefix = ">", postfix = "<"))

        val names =
            scraper
                .scrape(Jsoup.parse(html, baseUrl), baseUrl)
                .single { it.title == "Nyctophilia Halloween SPCL" }
                .artists
                .map { it.name }

        names shouldContainAll listOf("LXS B2B EiLØ", "EiLØ b2b LXS", "DJ X", "Type O Negative", "DJ X B2B Type O Negative")
    }
}
