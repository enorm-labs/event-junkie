package de.norm.events.scraper.pas

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class PasApiScraperTest {
    private val scraper = PasApiScraper()

    private val page by lazy { scraper.scrapePage(fixtureText("pas/pas-events.json")) }

    private fun event(slug: String) = page.events.single { it.sourceId == "pas:$slug" }

    /** The fixture's `slightly-imperfect-songs-of-ivor-cutler` event alone, priced at [cost] with [amounts] as its `cost_details`. */
    private fun pricedAs(
        cost: String,
        vararg amounts: String
    ): ScrapedEvent =
        JsonMapper().let { mapper ->
            val root = mapper.readTree(fixtureText("pas/pas-events.json")) as ObjectNode
            val events = root.withArray("events")
            val night = events.first { it.path("slug").asString() == "slightly-imperfect-songs-of-ivor-cutler" } as ObjectNode
            night.put("cost", cost)
            amounts.forEach(night.withObject("cost_details").putArray("values")::add)
            events.removeAll()
            events.add(night)
            scraper.scrapePage(mapper.writeValueAsString(root)).events.single()
        }

    private fun names(slug: String) = event(slug).artists.map { it.name }

    /** The fixture's first concert alone, with [title], [categories] and [venue] in place of its own; null when skipped. */
    private fun variant(
        title: String,
        categories: List<String> = listOf("Concert"),
        venue: String? = null,
        description: String? = null
    ): ScrapedEvent? =
        JsonMapper().let { mapper ->
            val root = mapper.readTree(fixtureText("pas/pas-events.json")) as ObjectNode
            val events = root.withArray("events")
            val night = events.first() as ObjectNode
            night.put("title", title)
            val categoryNodes = night.putArray("categories")
            categories.forEach { categoryNodes.addObject().put("name", it) }
            if (venue != null) night.putObject("venue").put("venue", venue)
            if (description != null) night.put("description", description)
            events.removeAll()
            events.add(night)
            scraper.scrapePage(mapper.writeValueAsString(root)).events.singleOrNull()
        }

    @Test
    fun `an event with no cost takes its prices from the Tickets lines of its text (event 19235)`() {
        val night =
            JsonMapper().let { mapper ->
                val root = mapper.readTree(fixtureText("pas/pas-events.json")) as ObjectNode
                val events = root.withArray("events")
                val first = events.first() as ObjectNode
                first.put("cost", "")
                first.withObject("cost_details").putArray("values")
                first.put(
                    "description",
                    "<p>Only 80 tickets.</p><p><strong>Tickets 🎫</strong><br>" +
                        "15 € — <a href=\"https://example.de/t\">buy on our site</a><br>20 € — at the entrance</p>"
                )
                events.removeAll()
                events.add(first)
                scraper.scrapePage(mapper.writeValueAsString(root)).events.single()
            }

        night.pricePresale shouldBe BigDecimal("15")
        night.priceBoxOffice shouldBe BigDecimal("20")
    }

    @Test
    fun `reads every event except the two held at other venues`() {
        page.events shouldHaveSize 21
        page.events.none { it.sourceId == "pas:pas-berlin-at-zk-u-openhaus-event" } shouldBe true
        page.events.none { it.sourceId == "pas:pas-event-at-kallasch-bar" } shouldBe true
        page.nextPageUrl.shouldBeNull()
    }

    @Test
    fun `maps a concert with its players, its doors and its styles`() {
        val concert = event("ernesto-rodrigues-eric-wong-guilherme-rodrigues-alexander-markvart")

        concert.title shouldBe "Ernesto Rodrigues, Eric Wong, Guilherme Rodrigues / Alexander Markvart"
        concert.eventType shouldBe "CONCERT"
        concert.typeIsFallback shouldBe false
        concert.genre shouldBe "Experimental, Free Improvisation"
        concert.eventDate shouldBe LocalDate.of(2026, 3, 17)
        concert.doorsTime shouldBe LocalTime.of(19, 30)
        concert.startTime.shouldBeNull()
        concert.endDate shouldBe LocalDate.of(2026, 3, 17)
        concert.endTime shouldBe LocalTime.of(23, 0)
        concert.sourceUrl shouldBe "https://pas-berlin.org/event/ernesto-rodrigues-eric-wong-guilherme-rodrigues-alexander-markvart/"
        concert.imageUrl.shouldNotBeNull() shouldStartWith "https://pas-berlin.org/wp-content/uploads/2026/03/"
        concert.ticketUrl.shouldBeNull()
        concert.pricePresale.shouldBeNull()
        concert.promoters.shouldBeEmpty()
        concert.artists.map { it.name } shouldContainExactly
            listOf("Ernesto Rodrigues", "Eric Wong", "Guilherme Rodrigues", "Alexander Markvart")
    }

    @Test
    fun `keeps the plugin's date and calendar-export blocks out of the description`() {
        val description = event("ernesto-rodrigues-eric-wong-guilherme-rodrigues-alexander-markvart").description.shouldNotBeNull()

        // A `<p>` is a paragraph, set off by a blank line, and a `<br>` a line (#4778).
        description shouldStartWith "Sudden concert in PAS:\n\ntrio:\nErnesto Rodrigues"
        description shouldNotContain "Google Calendar"
        description shouldNotContain "iCalendar"
    }

    @Test
    fun `reads a start after the doors from the description`() {
        val night = event("certain-lives-idol-worship-olive-ivy-beth-ellen-rosenbaum-piano-dingo-date-night")

        night.doorsTime shouldBe LocalTime.of(19, 0)
        night.startTime shouldBe LocalTime.of(19, 30)
    }

    @Test
    fun `keeps the api time as the start when the description names no doors`() {
        event("music-for-cosmos-rafgak").startTime shouldBe LocalTime.of(16, 0)
        event("music-for-cosmos-rafgak").doorsTime.shouldBeNull()
    }

    @Test
    fun `drops the series or label before a colon and bills an ensemble without its players`() {
        names("music-for-cosmos-rafgak") shouldContainExactly listOf("RAFGAK")
        names("music-for-cosmos-deeppopotamus-sic-logs") shouldContainExactly listOf("Deeppopotamus", "SIC!+", "Logs")
        names("akt-produkt-label-day-sic-martin-kuchen-joel-grip") shouldContainExactly listOf("SIC!", "Martin Küchen", "Joel Grip")
        names("sudden-concert-catherine-lamb-xavier-lopez-polivoks-trio-asnan-hall-markvart") shouldContainExactly
            listOf("Catherine Lamb", "Xavier Lopez", "Polivoks Trio")
        names("toshimaru-nakamura-kaffe-matthews-rafgak-bryan-eubanks-alexander-markvart") shouldContainExactly
            listOf("Toshimaru Nakamura", "Kaffe Matthews", "RAFGAK")
    }

    @Test
    fun `completes a surname from the credit lines, and keeps one no line credits`() {
        names("tuerlinckx-cusack-zabelka-hackel-strasser-markvart") shouldContainExactly
            listOf("Anaïs Tuerlinckx", "Peter Cusack", "Zabelka", "Teresa Hackel", "Stefan Strasser", "Alexander Markvart")
        names("cp-unit-with-lorena-izquierdo-reznichenko-denker-steidle") shouldContainExactly
            listOf("CP Unit with Lorena Izquierdo", "Olga Reznichenko", "Beat Denker", "Oliver Steidle")
    }

    @Test
    fun `drops a player's instrument from the billed name`() {
        names("certain-lives-idol-worship-olive-ivy-beth-ellen-rosenbaum-piano-dingo-date-night") shouldContainExactly
            listOf("Certain Lives", "Idol Worship", "Olive Ivy", "Beth Ellen Rosenbaum", "Dingo Date Night")
    }

    @Test
    fun `bills no act for a series night titled by its name`() {
        event("hard-to-talk-september-edition-3").artists.shouldBeEmpty()
        event("himmelsduft").artists.shouldBeEmpty()
        event("music-for-cosmos-meets-dissidents").artists.shouldBeEmpty()
    }

    @Test
    fun `drops a colon that closes the title and still bills the act`() {
        val night = variant("Iva Nova:").shouldNotBeNull()

        night.title shouldBe "Iva Nova"
        night.artists.map { it.name } shouldContainExactly listOf("Iva Nova")
    }

    @Test
    fun `bills the band and the guests credited below the plus line for a plus guests title (events 15059, 15060)`() {
        val description =
            """<p>The Electrics: Day I at PAS</p>
            <p>Axel Dörner &#8211; trumpet<br>Sture Ericson &#8211; saxophones<br>Joe Williamson &#8211; bass<br>Raymond Strid &#8211; drums<br>+<br>Tobias Delius &#8211; saxophones<br>Olaf Rupp &#8211; guitar</p>
            <p>Entrance in the courtyard, Aufgang II, 1OG<br>Doors 19:30, music a bit later</p>"""
        val night = variant("The Electrics + guests. Day I", description = description).shouldNotBeNull()

        night.artists.map { it.name to it.role } shouldContainExactly
            listOf("The Electrics" to ArtistRole.HEADLINER, "Tobias Delius" to ArtistRole.GUEST, "Olaf Rupp" to ArtistRole.GUEST)
        variant("The Electrics + guests. Day II", description = "<p>The Electrics</p>").shouldNotBeNull().artists.map { it.name } shouldContainExactly
            listOf("The Electrics")
    }

    // Event 21506 billed nobody: the title names the label.
    @Test
    fun `bills the players a label night credits, each once`() {
        val description =
            """<p>Dear friends, we present a couple of newest releases:</p>
            <p>solo:<br>Erika Beispiel &#8211; bass clarinet, electronics</p>
            <p>duo:<br>Max Muster &#8211; trumpet<br>Otto Probe &#8211; guitar, objects</p>
            <p>logs:<br>Anna Test &#8211; electronics<br>Otto Probe &#8211; guitar</p>"""
        val night = variant("Akt-Produkt label party!", description = description).shouldNotBeNull()

        night.artists.map { it.name to it.role } shouldContainExactly
            listOf(
                "Erika Beispiel" to ArtistRole.HEADLINER,
                "Max Muster" to ArtistRole.HEADLINER,
                "Otto Probe" to ArtistRole.HEADLINER,
                "Anna Test" to ArtistRole.HEADLINER
            )
    }

    @Test
    fun `bills no act from a kick-off title`() {
        variant("Kick-off: Jazzfest Community Week & Kiez-Session #1").shouldNotBeNull().artists.shouldBeEmpty()
        variant("KICKOFF: Season Opening / Open Stage").shouldNotBeNull().artists.shouldBeEmpty()
    }

    @Test
    fun `keeps a price range as a note from its lower bound and infers the type of an uncategorised event`() {
        val songs = event("slightly-imperfect-songs-of-ivor-cutler")

        songs.priceNote shouldBe "10€ – 15€"
        songs.pricePresale shouldBe BigDecimal("10")
        songs.eventType shouldBe "CONCERT"
        songs.typeIsFallback shouldBe true
        songs.endTime.shouldBeNull()
    }

    @Test
    fun `skips an event whose venue record names another place`() {
        variant("Kerbaj / Markvart", venue = "Kallasch&").shouldBeNull()
        variant("Kerbaj / Markvart", venue = "PAS Riverside").shouldNotBeNull()
    }

    @Test
    fun `skips an event whose title alone puts it at another venue`() {
        variant("PAS event at Kallasch&amp;!").shouldBeNull()
        variant("PAS Berlin at ZK/U OPENHAUS event").shouldBeNull()
    }

    @Test
    fun `keeps an event whose title puts it at the house, without that tail`() {
        variant("DANCE at PAS", listOf("Concert", "Performance")).shouldNotBeNull().title shouldBe "DANCE"
        variant("BANVIVAN at PAS").shouldNotBeNull().title shouldBe "BANVIVAN"
        variant("Party Perfect Label Showcase at PAS Berlin, Night 1").shouldNotBeNull().title shouldBe
            "Party Perfect Label Showcase at PAS Berlin, Night 1"
        variant("DISSIDENTS LXV at PAS Berlin").shouldNotBeNull().title shouldBe "DISSIDENTS LXV"
    }

    @Test
    fun `skips an event filed only under workshop or social`() {
        variant("Queer Life Drawing Session", listOf("workshop")).shouldBeNull()
        variant("Sprachcafé at PAS", listOf("sprachcafe / social")).shouldBeNull()
    }

    @Test
    fun `types an event by its first music, stage or art category`() {
        variant("Femmedecks", listOf("Club / Party", "Installation")).shouldNotBeNull().eventType shouldBe "PARTY"
        variant("Klub Demboh", listOf("Theatre", "Performance")).shouldNotBeNull().eventType shouldBe "SHOW"
        variant("Stills", listOf("Exhibition")).shouldNotBeNull().eventType shouldBe "EXHIBITION"
        variant("Film night", listOf("Film screening")).shouldNotBeNull().eventType shouldBe "SCREENING"
    }

    @Test
    fun `types an event without a category by its credited players, and bills none (event 15319)`() {
        val players = "<p>Max Evstropov – voice, text<br />Axel Dörner – trumpet</p>"

        variant("DISSIDENTS LXXXVI", emptyList(), description = players).shouldNotBeNull().run {
            eventType shouldBe "CONCERT"
            typeIsFallback shouldBe true
            artists.shouldBeEmpty()
        }
        variant("DISSIDENTS LXXXVI", emptyList(), description = "<p>Max Evstropov – voice</p>").shouldNotBeNull().eventType shouldBe "OTHER"
        variant("Stills", listOf("Exhibition"), description = players).shouldNotBeNull().eventType shouldBe "EXHIBITION"
    }

    @Test
    fun `stores the lowest tier as a from price and keeps the tiers as the note`() {
        pricedAs("€15", "15").run {
            pricePresale shouldBe BigDecimal("15")
            priceNote.shouldBeNull()
        }
        pricedAs("€10 – €15", "10", "15").run {
            pricePresale shouldBe BigDecimal("10")
            priceNote shouldBe "€10 – €15"
        }
        pricedAs("Free", "0").run {
            pricePresale.shouldBeNull()
            priceNote.shouldBeNull()
        }
        pricedAs("€8 – €20", "12", "8", "20").run {
            pricePresale shouldBe BigDecimal("8")
            priceNote shouldBe "€8 – €20"
        }
        pricedAs("€0 – €10", "0", "10").run {
            pricePresale.shouldBeNull()
            priceNote shouldBe "€0 – €10"
        }
    }

    @Test
    fun `bills a one-name title the description prints above its players, and no series night (event 15320)`() {
        val players = "Max Evstropov – voice, text<br />Axel Dörner – trumpet"

        val band = variant("Sacrifices", description = "<p>Monday concert at PAS:</p><p>Sacrifices:<br />$players</p>").shouldNotBeNull()
        band.artists.map { it.name } shouldContainExactly listOf("Sacrifices")

        variant("DISSIDENTS LXXXVI", description = "<p>DISSIDENTS LXXXVI</p><p>$players</p>").shouldNotBeNull().artists.shouldBeEmpty()
        variant("Sacrifices", description = "<p>Sacrifices:</p><p>an evening of songs</p>").shouldNotBeNull().artists.shouldBeEmpty()
    }

    @Test
    fun `bills a one-name title the description names as a band, and not its players (event 20790)`() {
        val players = "<p>Max Evstropov &#8211; voice, electronics<br />Axel Dörner &#8211; trumpet<br />The American &#8211; balloon bowl</p>"
        val intro = "<p>Long time no see &#8211; SUM* big band invites you to a special Christmas gig at PAS Berlin!</p>"

        val band = variant("SUM", description = intro + players).shouldNotBeNull()
        band.artists.map { it.name to it.role } shouldContainExactly listOf("SUM" to ArtistRole.HEADLINER)

        variant("SUM", description = "<p>The SUM supergroup plays once more.</p>$players").shouldNotBeNull().artists.map { it.name } shouldContainExactly
            listOf("SUM")
        variant("SUM", description = intro + "<p>Max Evstropov &#8211; voice</p>").shouldNotBeNull().artists.shouldBeEmpty()
        variant("Silvester 2027", description = "<p>Silvester 2027 at PAS</p><p>PAS Cover Band is coming back for you!</p>")
            .shouldNotBeNull()
            .artists
            .shouldBeEmpty()
    }

    @Test
    fun `bills the acts of a night in no category it types a concert from its credits (event 15802)`() {
        val live = scraper.scrapePage(fixtureText("pas/pas-events-2026-11-29.json")).events.associateBy { it.sourceId }

        live.getValue("pas:sagittarius-orchestra-voutchkova-varoutas-dimitriadis").run {
            eventType shouldBe "CONCERT"
            typeIsFallback shouldBe true
            artists.map { it.name } shouldContainExactly
                listOf("Sagittarius Orchestra", "Biliana Voutchkova", "Giorgos Varoutas", "Yorgos Dimitriadis")
        }
        live.getValue("pas:dissidents-lxxxvi").run {
            eventType shouldBe "CONCERT"
            artists.shouldBeEmpty()
        }
        live.getValue("pas:sacrifices").artists.map { it.name } shouldContainExactly listOf("Sacrifices")
    }

    @Test
    fun `bills a night in no category as it bills the same night filed under concert`() {
        val players = "<p>Biliana Voutchkova &#8211; violin, voice<br>Giorgos Varoutas &#8211; live sound processing</p>"
        val acts = List(12) { "Player Number$it" }
        val titles =
            listOf(
                "Voutchkova & Varoutas",
                "Akt Produkt Label Day: SIC! / Voutchkova & Varoutas",
                "ABGESAGT: Voutchkova & Varoutas",
                "Voutchkova & Varoutas (POSTPONED)",
                "Voutchkova & Varoutas + guests",
                "Kick-off: Jazzfest & Kiez-Session",
                "Sagittarius Orchestra",
                acts.joinToString(", ")
            )

        titles.forEach { title ->
            val uncategorised = variant(title, emptyList(), description = players).shouldNotBeNull()
            val concert = variant(title, description = players).shouldNotBeNull()
            uncategorised.eventType shouldBe "CONCERT"
            uncategorised.artists shouldBe concert.artists
        }
        variant(acts.joinToString(", "), emptyList(), description = players).shouldNotBeNull().artists.map { it.name } shouldContainExactly acts
    }

    @Test
    fun `bills nobody on a night in no category it does not type a concert`() {
        variant("Voutchkova & Varoutas", emptyList(), description = "<p>An evening of improvised music.</p>").shouldNotBeNull().run {
            eventType shouldBe "OTHER"
            artists.shouldBeEmpty()
        }
        variant("Voutchkova & Varoutas", emptyList(), description = "<p>Biliana Voutchkova &#8211; violin</p>").shouldNotBeNull().run {
            eventType shouldBe "OTHER"
            artists.shouldBeEmpty()
        }
    }

    @Test
    fun `bills nobody on a series night in no category whose credits name the night itself`() {
        val description = "<p>DISSIDENTS LXXXVI &#8211; Night of improvisation<br>Anna Clementi &#8211; voice</p>"

        variant("DISSIDENTS LXXXVI", emptyList(), description = description).shouldNotBeNull().run {
            eventType shouldBe "CONCERT"
            artists.shouldBeEmpty()
        }
    }
}
