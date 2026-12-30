package de.norm.events.scraper.pandaplatforma

import de.norm.events.common.stripMarkup
import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.BilingualDescription
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.splitBilingualDescription
import de.norm.events.scraper.tecDescription
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class PandaPlatformaApiScraperTest {
    private val scraper = PandaPlatformaApiScraper()

    private val page by lazy { scraper.scrapePage(fixtureText("pandaplatforma/pandaplatforma-events.json")) }

    private fun event(slug: String) = page.events.single { it.sourceId == "panda_platforma:$slug" }

    /** The fixture's `igr-titov` event alone, priced at [cost] with [amounts] as its `cost_details`. */
    private fun pricedAs(
        cost: String,
        vararg amounts: String
    ): ScrapedEvent =
        JsonMapper().let { mapper ->
            val root = mapper.readTree(fixtureText("pandaplatforma/pandaplatforma-events.json")) as ObjectNode
            val events = root.withArray("events")
            val night = events.first { it.path("slug").asString() == "igr-titov" } as ObjectNode
            night.put("cost", cost)
            amounts.forEach(night.withObject("cost_details").putArray("values")::add)
            events.removeAll()
            events.add(night)
            scraper.scrapePage(mapper.writeValueAsString(root)).events.single()
        }

    private fun names(slug: String) = event(slug).artists.map { it.name }

    /** The fixture's `igr-titov` concert alone, with [title] and [description] in place of its own. */
    private fun concert(
        title: String,
        description: String
    ) = JsonMapper().let { mapper ->
        val root = mapper.readTree(fixtureText("pandaplatforma/pandaplatforma-events.json")) as ObjectNode
        val events = root.withArray("events")
        val night = events.first { it.path("slug").asString() == "igr-titov" } as ObjectNode
        night.put("title", title).put("description", description)
        events.removeAll()
        events.add(night)
        scraper.scrapePage(mapper.writeValueAsString(root)).events.single()
    }

    @Test
    fun `reads every event except the night at another club`() {
        page.events shouldHaveSize 21
        page.events.none { it.sourceId.contains("pandagoes-frannz") } shouldBe true
        page.nextPageUrl.shouldBeNull()
    }

    @Test
    fun `maps a jazz night with its credited players`() {
        val jazz = event("pandajazz-haffner-reznichenko-mills-breu")

        jazz.title shouldBe "Haffner / Reznichenko / Mills / Breu"
        jazz.eventType shouldBe "CONCERT"
        jazz.typeIsFallback shouldBe false
        jazz.genre shouldBe "Experimental, Jazz"
        jazz.eventDate shouldBe LocalDate.of(2026, 10, 28)
        jazz.startTime shouldBe LocalTime.of(20, 0)
        jazz.endTime shouldBe LocalTime.of(22, 30)
        jazz.pricePresale shouldBe BigDecimal("10")
        jazz.free shouldBe false
        jazz.sourceUrl shouldBe "https://panda-platforma.berlin/event/pandajazz-haffner-reznichenko-mills-breu/"
        jazz.imageUrl shouldBe "https://panda-platforma.berlin/wp-content/uploads/Black-and-White-Design-6-.jpg"
        jazz.artists.map { it.name } shouldContainExactly listOf("Jonathon Haffner", "Olga Reznichenko", "Kellen Mills", "Maximilian Breu")
        jazz.promoters.shouldBeEmpty()
    }

    @Test
    fun `types a night by its series, text before music`() {
        event("tobias-bamborschke-aus-der-ferne-wirkt-die-h-lle-wie-ein-abenteuer").eventType shouldBe "READING"
        event("panda-poetry-slam-halloween").eventType shouldBe "READING"
        event("55th-bday-of-delphinov-theatrical-poetry-performance-44").eventType shouldBe "SHOW"
        event("exhibition-opening-the-eye-of-the-beholder-by-ekaterina-sisfontes").eventType shouldBe "EXHIBITION"
        event("trawy-i-kamienie").genre shouldBe "World"
    }

    @Test
    fun `falls back on the title for an event filed under no series`() {
        val reading = event("28-staged-reading")

        // "“28”: staged reading" names its format in English.
        reading.eventType shouldBe "READING"
        reading.typeIsFallback shouldBe true
        reading.ticketUrl shouldBe "https://www.eventbrite.com/e/28-staged-reading-tickets-2002750668161"
        reading.pricePresale.shouldBeNull()
        reading.free shouldBe false
    }

    @Test
    fun `bills the title's acts on an uncategorised night whose opening line says live, as event 22267`() {
        val night =
            JsonMapper().let { mapper ->
                val root = mapper.readTree(fixtureText("pandaplatforma/pandaplatforma-events.json")) as ObjectNode
                val events = root.withArray("events")
                val event = events.first { it.path("slug").asString() == "igr-titov" } as ObjectNode
                event.put("title", "bauSTELLE + Unicorn Partisans").putArray("categories")
                event.put(
                    "description",
                    "<div>ElektroPunk, DarkWave und DIY-Rave: bauSTELLE und Unicorn Partisans live bei PANDA platforma Berlin.</div>" +
                        "<p><strong>bauSTELLE</strong></p><p>Bei bauSTELLE muss niemand irgendwas.</p>"
                )
                events.removeAll()
                events.add(event)
                scraper.scrapePage(mapper.writeValueAsString(root)).events.single()
            }

        night.eventType shouldBe "CONCERT"
        night.typeIsFallback shouldBe true
        night.artists.map { it.name } shouldContainExactly listOf("bauSTELLE", "Unicorn Partisans")
        event("28-staged-reading").eventType shouldBe "READING"
    }

    @Test
    fun `reads a free event and a price range`() {
        val lecture = event("gasan-gusejnov-russian-profanity-in-a-disintegrating-empire")
        lecture.free shouldBe true
        lecture.pricePresale.shouldBeNull()

        val range = event("foaie-verde-virtuosic-world-music-from-budapest-across-the-balkans-to-the-black-sea")
        range.pricePresale shouldBe BigDecimal("20")
        range.priceNote shouldBe "€20.00 – €25.00"
    }

    @Test
    fun `credits players named before a colon, bold or not`() {
        names("incense-of-music-76-under-the-voice") shouldContainExactly listOf("AJ Nilles", "Grégoire Simon", "Yodfat Miron")
        names("trawy-i-kamienie") shouldContainExactly listOf("Emilia Niezbecka", "Zhenja Oks", "Stefan Ziemer")
        names("pandajazz-ensemble-su") shouldContainExactly listOf("SO Sol-I", "Peter EHWALD", "KIM Bo-Sung", "SHIN Hyo Jin")
    }

    @Test
    fun `credits players named before a dash without bold`() {
        names("foaie-verde-virtuosic-world-music-from-budapest-across-the-balkans-to-the-black-sea") shouldContainExactly
            listOf("Katalin Horvath", "Jordan Djevic", "Felix Borel", "Frank Wekenmann", "Veit Hübner")
    }

    @Test
    fun `bills the title of a concert without a credit list`() {
        val titov = event("igr-titov").artists
        titov.map { it.name } shouldContainExactly listOf("Igr Titov")
        titov.single().titleDerived shouldBe true
        names("llull-machines-present-dear-boy") shouldContainExactly listOf("LLULL MACHINES")
        names("god-is-a-perfect-sine-d-arcangelo") shouldContainExactly listOf("GOD IS A PERFECT SINE", "D’Arcangelo")
    }

    @Test
    fun `bills nobody on a series night that names its players only in prose`() {
        event("peyvand-3-iran-ava-iran-muss-man-h-ren").artists.shouldBeEmpty()
    }

    @Test
    fun `takes no label, photo credit or prose sentence for a player`() {
        val night =
            concert(
                title = "Series: A Night",
                description =
                    "<p><strong>Incense</strong>: Frankincense from Yemen<br />Credits: Dovile Sermokas, Nicklas Koppe<br />" +
                        "foto: manuel miethe<br />Text and performance: Alexander Delphinov<br />" +
                        "Peter Ehwald: the saxophonist who won the German Jazz Prize for woodwinds this year brings his quartet " +
                        "to the house for a night of new pieces</p>"
            )

        night.artists.shouldBeEmpty()
    }

    @Test
    fun `reads a credit list split by paragraphs and named once per language`() {
        val night =
            concert(
                title = "Some Title",
                description = "<p>Anna Kaluza: altosax</p><p>Céline Voccia &#8211; piano</p><div>Anna Kaluza: Altsaxophon</div>"
            )

        night.artists.map { it.name } shouldContainExactly listOf("Anna Kaluza", "Céline Voccia")
        night.artists.none { it.titleDerived } shouldBe true
    }

    @Test
    fun `decodes the entities WordPress leaves in a title`() {
        page.events.map { it.title }.forEach { it shouldNotContain "&#" }
    }

    @Test
    fun `returns no events for a body that is not JSON`() {
        scraper.scrapePage("<html>maintenance</html>").events.shouldBeEmpty()
    }

    // The `[EN]` heading on a line of its own cuts the German text from the venue's English (#4778).
    @Test
    fun `stores the German half as the description and the English half as the venue's own second language`() {
        val sine = event("god-is-a-perfect-sine-d-arcangelo").toEventEntity(venueId = 1L, venueSlug = "panda-platforma", eventSourceId = 1L)

        sine.description.shouldNotBeNull() shouldStartWith "**God Is A Perfect Sine** – das Duo"
        sine.description.shouldNotBeNull() shouldNotContain "[EN]"
        sine.descriptionAlt.shouldNotBeNull() shouldStartWith "**God Is A Perfect Sine** — the duo"
        sine.descriptionAltLanguage shouldBe "en"
    }

    @Test
    fun `stores the lowest tier as a from price and keeps the tiers as the note`() {
        pricedAs("€15", "15").run {
            pricePresale shouldBe BigDecimal("15")
            priceNote.shouldBeNull()
            free shouldBe false
        }
        pricedAs("€10 – €15", "10", "15").run {
            pricePresale shouldBe BigDecimal("10")
            priceNote shouldBe "€10 – €15"
            free shouldBe false
        }
        pricedAs("Free", "0").run {
            pricePresale.shouldBeNull()
            priceNote.shouldBeNull()
            free shouldBe true
        }
        pricedAs("€8 – €20", "12", "8", "20").run {
            pricePresale shouldBe BigDecimal("8")
            priceNote shouldBe "€8 – €20"
        }
        pricedAs("€0 – €10", "0", "10").run {
            pricePresale.shouldBeNull()
            priceNote shouldBe "€0 – €10"
            free shouldBe false
        }
    }

    // The bold names the players of a credit list (#5983).
    @Test
    fun `keeps the bold of a credit list`() {
        val ursonate = event("pandajazz-die-ursonate").description.shouldNotBeNull()
        ursonate shouldContain "**Nikolaus Neuser**"
        ursonate shouldContain "**Silke Eberhard**"
    }

    // No reader takes the description, so this proves only that the words stay: both sides are stripped, because
    // the venue types its own `_afar and atide_` and `*…*`, which the plain text kept and the marked text now formats.
    @Test
    fun `keeps every word of a description beside its markup`() {
        val events =
            listOf(
                "pandaplatforma/pandaplatforma-events.json"
            ).flatMap { SCRAPER_JSON.readTree(fixtureText(it)).path("events").toList() }
        events.mapNotNull { it.tecDescription(keepMarkup = true) }.count { "**" in it } shouldBeGreaterThan 10
        events.forEach { stripMarkupOrNull(it.tecDescription(keepMarkup = true)) shouldBe stripMarkupOrNull(it.tecDescription()) }
        // A bold `[EN]` still cuts the German half from the English one.
        events.forEach { node ->
            val marked = splitBilingualDescription(node.tecDescription(keepMarkup = true))
            val plain = splitBilingualDescription(node.tecDescription())
            marked?.let { BilingualDescription(stripMarkup(it.original), stripMarkup(it.alt)) } shouldBe
                plain?.let { BilingualDescription(stripMarkup(it.original), stripMarkup(it.alt)) }
        }
    }
}
