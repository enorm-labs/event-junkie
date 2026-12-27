package de.norm.events.scraper.waschhaus

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

/** Unit tests for [WaschhausEventPageScraper], against saved event pages. */
class WaschhausEventPageScraperTest {
    private val scraper = WaschhausEventPageScraper()

    private fun row(
        title: String,
        type: EventType,
        subtitle: String? = null
    ) = ScrapedEvent(
        title = title,
        subtitle = subtitle,
        eventType = type.name,
        eventDate = LocalDate.of(2027, 1, 13),
        sourceUrl = "https://www.waschhaus.de/veranstaltungen/x",
        sourceId = "waschhaus:1"
    )

    private fun page(name: String) = fixtureDocument("waschhaus/waschhaus-$name.html", "https://www.waschhaus.de/veranstaltungen/$name")

    /** An event page whose description block holds [description], as the Odoo editor writes it. */
    private fun inline(description: String) =
        Jsoup.parse(
            """<div id="o_wevent_event_main"><div class="col-lg-7"><div class="card-body"><div>$description</div></div></div></div>""",
            "https://www.waschhaus.de/veranstaltungen/x"
        )

    private fun enriched(
        title: String,
        type: EventType,
        subtitle: String?,
        description: String
    ) = scraper.enrich(row(title, type, subtitle), inline(description)).shouldNotBeNull()

    @Test
    fun `a night whose Eintritt fact says Eintritt frei is free (event 6639)`() {
        val event =
            scraper
                .enrich(row("Heimatsounds - Weihnachtssingen", EventType.CONCERT), page("heimatsounds-weihnachtssingen"))
                .shouldNotBeNull()

        event.free shouldBe true
        event.pricePresale.shouldBeNull()
        event.priceBoxOffice.shouldBeNull()
    }

    @Test
    fun `the text and the presale price are read`() {
        val event = scraper.enrich(row("The Notwist", EventType.CONCERT), page("the-notwist")).shouldNotBeNull()

        event.description.shouldNotBeNull() shouldStartWith "Mit »News from Planet Zombie« kehren The Notwist"
        event.pricePresale shouldBe BigDecimal("36.00")
        event.priceBoxOffice.shouldBeNull()
        event.priceNote.shouldBeNull()
        event.free shouldBe false
    }

    @Test
    fun `a price from the cheapest tier is stored as the from figure, and kept as the note`() {
        val event = scraper.enrich(row("POTSDAM BOUNCE", EventType.PARTY), page("potsdam-bounce-19-12-2026")).shouldNotBeNull()

        event.priceNote shouldBe "Ab 9,90 € (zzgl. Geb.)"
        event.pricePresale shouldBe BigDecimal("9.90")
    }

    @Test
    fun `a from presale keeps the plain box-office price beside it`() {
        val event = scraper.enrich(row("Pizza Connection 2.0 Pt. XIV", EventType.PARTY), page("pizza-connection-2-0-pt-xiv")).shouldNotBeNull()

        event.pricePresale shouldBe BigDecimal("15.50")
        event.priceBoxOffice shouldBe BigDecimal("20.00")
        event.priceNote shouldBe "Ab 15,50 € (zzgl. Geb.) · 20,00 €"
    }

    @Test
    fun `a night sold only in the venue's own shop links its own page (event 21369)`() {
        val event = scraper.enrich(row("Klub Color Revival", EventType.PARTY), page("klub-color-revival-12-03-2027")).shouldNotBeNull()

        event.ticketUrl shouldBe "https://www.waschhaus.de/veranstaltungen/x"
        event.pricePresale shouldBe BigDecimal("8.00")
    }

    @Test
    fun `an outside shop from the list wins over the own shop`() {
        val listed = row("The Notwist", EventType.CONCERT).copy(ticketUrl = "https://t.rausgegangen.de/tickets/the-notwist")

        scraper.enrich(listed, page("the-notwist")).shouldNotBeNull().ticketUrl shouldBe "https://t.rausgegangen.de/tickets/the-notwist"
    }

    @Test
    fun `a free night, a sold-out night and a sold-out ticket get no ticket link`() {
        scraper
            .enrich(row("Heimatsounds - Weihnachtssingen", EventType.CONCERT), page("heimatsounds-weihnachtssingen"))
            .shouldNotBeNull()
            .ticketUrl
            .shouldBeNull()
        scraper
            .enrich(row("Eisheilige Nacht 2026", EventType.CONCERT).copy(soldOut = true), page("eisheilige-nacht-2026-30-12-2026"))
            .shouldNotBeNull()
            .ticketUrl
            .shouldBeNull()
        val soldOutTicket =
            page("klub-color-revival-12-03-2027").apply {
                select("link[itemprop=availability]").attr("content", "http://schema.org/SoldOut")
            }
        scraper
            .enrich(row("Klub Color Revival", EventType.PARTY), soldOutTicket)
            .shouldNotBeNull()
            .ticketUrl
            .shouldBeNull()
    }

    @Test
    fun `a sold-out night prints no price`() {
        val event = scraper.enrich(row("Eisheilige Nacht 2026", EventType.CONCERT), page("eisheilige-nacht-2026-30-12-2026")).shouldNotBeNull()

        event.pricePresale.shouldBeNull()
        event.description.shouldNotBeNull() shouldStartWith "Seit 2009 beschließen SUBWAY TO SALLY"
    }

    @Test
    fun `a comedian the title alone could not bill is billed with the text's help`() {
        val event = scraper.enrich(row("Michael Mittermeier", EventType.COMEDY), page("michael-mittermeier")).shouldNotBeNull()

        event.artists.map { it.name } shouldBe listOf("Michael Mittermeier")
    }

    @Test
    fun `a page without an Odoo event gives nothing`() {
        scraper.enrich(row("X", EventType.CONCERT), Jsoup.parse("<main></main>")).shouldBeNull()
    }

    @Test
    fun `a div that holds only a break parts the paragraphs, and the bold stays (event 17909)`() {
        val event =
            enriched(
                "WANDA - Open Air",
                EventType.CONCERT,
                null,
                """<div data-oe-version="2.0"><strong>Ausverkauft und nachgelegt.</strong></div><div><br></div>""" +
                    """<div>Wanda sind zurück.</div><div>Quer durch Europa.</div><div><br><br></div><div>Die Nachfrage ist riesig.</div>"""
            )

        event.description shouldBe "**Ausverkauft und nachgelegt.**\n\nWanda sind zurück.\nQuer durch Europa.\n\nDie Nachfrage ist riesig."
    }

    @Test
    fun `the presenter credit and its logos leave the text, and Wunderlich Music's logo credits the promoter (events 17919 and 17817)`() {
        val paragraphs =
            enriched(
                "Knorkator - Open Air",
                EventType.CONCERT,
                null,
                """<p data-oe-version="2.0">Potsdam ist die meiste Stadt der Welt.</p><p><strong>Präsentiert von: </strong></p>""" +
                    """<p><a href="https://www.starfm.de/"><img src="/web/image/1/star.png"></a></p>""" +
                    """<p><a href="https://wunderlich-music.de/"><img src="/web/image/2/wnd-logo.jpg"></a></p>"""
            )
        val divs =
            enriched(
                "Eisheilige Nacht 2026",
                EventType.CONCERT,
                null,
                """<p>Wer fragt, findet die Antwort im Moshpit.<br><br></p><div><strong>Präsentiert von:</strong></div><div><br></div>""" +
                    """<div><a href="https://wunderlich-music.de/"><img src="/web/image/2/wnd-logo.jpg"></a></div>"""
            )

        paragraphs.description shouldBe "Potsdam ist die meiste Stadt der Welt."
        paragraphs.promoters shouldBe listOf("Wunderlich Music")
        paragraphs.promoterWebsites shouldBe mapOf("Wunderlich Music" to "https://wunderlich-music.de/")
        divs.description shouldBe "Wer fragt, findet die Antwort im Moshpit."
        divs.promoters shouldBe listOf("Wunderlich Music")
    }

    @Test
    fun `a media partner's credit leaves the text and credits nobody, also in the middle of it (events 17846 and 17922)`() {
        val radio =
            enriched(
                "Max Goldt liest",
                EventType.READING,
                null,
                """<p>Max Goldt erhielt den Elch.</p><p>Präsentiert von <a href="https://www.radioeins.de/"><strong>radioeins (rbb)</strong></a></p>""" +
                    """<p><a href="https://www.radioeins.de/"><img src="/web/image/3/radioeins.png"></a></p>"""
            )
        val named =
            enriched(
                "HEAVYSAURUS",
                EventType.SHOW,
                null,
                """<div>Die Dinos kommen.</div><div><br></div>""" +
                    """<div><span style="font-size: 11px;">Präsentiert von: Rock Antenne, EMP, Metal Hammer</span></div><div><br></div>""" +
                    """<div>HEAVYSAURUS sind ein echtes Phänomen.</div>"""
            )

        radio.description shouldBe "Max Goldt erhielt den Elch."
        radio.promoters.shouldBeEmpty()
        named.description shouldBe "Die Dinos kommen.\n\nHEAVYSAURUS sind ein echtes Phänomen."
        named.promoters.shouldBeEmpty()
    }

    @Test
    fun `a concert subtitled with its lineup bills each act the text repeats (events 17817, 17940 and 17918)`() {
        fun billed(
            title: String,
            subtitle: String,
            text: String
        ) = enriched(title, EventType.CONCERT, subtitle, "<p>$text</p>").artists.map { it.name to it.role }

        billed(
            "Eisheilige Nacht 2026",
            "SUBWAY TO SALLY, FIDDLER’S GREEN, MANNTRA, SAINT CITY ORCHESTRA",
            "SUBWAY TO SALLY und FIDDLER’S GREEN teilen sich die Spitze, verstärkt durch MANNTRA und SAINT CITY ORCHESTRA."
        ) shouldBe listOf("Subway To Sally", "Fiddler’s Green", "Manntra", "Saint City Orchestra").map { it to ArtistRole.HEADLINER }
        billed(
            "Eisheilige Nacht 2027",
            "Subway To Sally, Mr. Hurley und die Pulveraffen, Haggefugg,\u00a0Habenichtse",
            "Subway To Sally, Mr. Hurley und die Pulveraffen, Haggefugg und Habenichtse ziehen gemeinsam durchs Land."
        ).map { it.first } shouldBe listOf("Subway To Sally", "Mr. Hurley und die Pulveraffen", "Haggefugg", "Habenichtse")
        billed(
            "Fritz Open Air 2027",
            "mit\u00a0Badmómzjay, Vicky,\u00a0Domiziana u.v.m.",
            "Neben Headlinerin BADMÓMZJAY kommen Vicky und Domiziana nach Potsdam."
        ).map { it.first } shouldBe listOf("Badmómzjay", "Vicky", "Domiziana")
    }

    @Test
    fun `a subtitle that is no lineup bills nobody (event 17938)`() {
        fun billed(
            subtitle: String,
            text: String
        ) = enriched("Eisheilige Nacht 2026", EventType.CONCERT, subtitle, "<p>$text</p>").artists

        billed("CLUBTOUR 2027", "Die CLUBTOUR 2027 kommt.").shouldBeEmpty()
        val slogan = "Fernseher aus, Sternschnuppen an! ALEXANDER SCHEER | ANDREAS DRESEN & BAND"
        billed(slogan, slogan).shouldBeEmpty()
        // Every name must be repeated in the text.
        billed("Subway To Sally, Haggefugg", "Subway To Sally spielen.").shouldBeEmpty()
    }

    @Test
    fun `a comedy night subtitled with its programme in quotes bills the title (events 17844, 17889, 17871, 17807 and 17932)`() {
        fun billed(
            title: String,
            subtitle: String
        ) = enriched(title, EventType.COMEDY, subtitle, "<p>Ein Abend voller Pointen.</p>").artists.map { it.name }

        billed("HORST EVERS", "\"So gesehen natürlich lustig\"") shouldBe listOf("Horst Evers")
        billed("Hinnerk Köhn", "\"NOIR\"") shouldBe listOf("Hinnerk Köhn")
        billed("Schwarze Grütze", "„Elegant im Porzellanladen“") shouldBe listOf("Schwarze Grütze")
        billed("Der Physiopath", "„Machen Sie sich bitte frei!“") shouldBe listOf("Der Physiopath")
        // A bracketed note after the quotation is still the programme (event 17932).
        billed("Ahne", "„Bananen sind aus“ (aktuelle Texte, mutige Schlager, Bier)") shouldBe listOf("Ahne")
        // A format's title bills nobody, nor a subtitle that is not wholly a quotation.
        billed("Comedyflash", "\"Die Mixshow\"").shouldBeEmpty()
        billed("QUATSCH COMEDY CLUB", "\"Live\"").shouldBeEmpty()
        billed("Ahne", "Ahne liest „Bananen sind aus“").shouldBeEmpty()
    }
}
