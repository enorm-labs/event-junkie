package de.norm.events.scraper.modus

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.buildArtistsForEventType
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class ModusComedySeriesTest {
    private fun lineup(html: String): List<String> =
        comedySeriesLineup(Jsoup.parseBodyFragment("""<div class="event-description">$html</div>""").selectFirst(".event-description"))
            .map { it.name }

    @Test
    fun `a show recording bills nobody and takes comedy from its description`() {
        // Event 15566: a comedy collective's YouTube show, recorded before an audience.
        val title = "falsch, aber lustig - Aufzeichnung"
        val description = "„falsch, aber lustig“ ist die YouTube Show des Comedy Kollektivs."

        modusEventType(title, description) shouldBe EventType.COMEDY.name
        modusEventType("Quizrunde – Aufzeichnung", "Eine Show über Wissen.") shouldBe EventType.SHOW.name
        modusLineup(title, EventType.COMEDY.name, description = null) shouldBe emptyList()
    }

    @Test
    fun `a try-out whose description names jokes is comedy, billing the comedian and the support line`() {
        // Event 18564.
        val title = "Fred Costea – ZWEI (Try-Out)"
        val html = "<p>Fred Costea – ZWEI (Try-Out)<br>Support: Gaston Stabiszewski<br>Bevor Fred auf Tour geht, testet er die neuen Jokes.</p>"
        val description = Jsoup.parseBodyFragment("""<div class="event-description">$html</div>""").selectFirst(".event-description")
        val eventType = modusEventType(title, description?.text())

        eventType shouldBe EventType.COMEDY.name
        modusEventType("Band X – Neues Album (Try-Out)", "Die Band spielt neue Songs.") shouldBe EventType.CONCERT.name
        modusLineup(title, eventType, description).map { it.name to it.role } shouldBe
            listOf("Fred Costea" to ArtistRole.HEADLINER, "Gaston Stabiszewski" to ArtistRole.SUPPORT)
    }

    @Test
    fun `stops at a line ending in sentence punctuation`() {
        lineup("<p>Host: Anna Bomhard<br>Rebecca Pap<br>Wir sind im Comedy-Modus!<br>Ludwig Benecke</p>") shouldBe
            listOf("Anna Bomhard", "Rebecca Pap")
    }

    @Test
    fun `stops at a label followed by a colon`() {
        lineup("<p>Rebecca Pap</p><p>Modus Comedy heißt: Comedy</p><p>Ludwig Benecke</p>") shouldBe listOf("Rebecca Pap")
    }

    @Test
    fun `stops at a line of more than five words`() {
        lineup("<p>Rebecca Pap<br>Feinster Standup aus der Hauptstadt heute<br>Ludwig Benecke</p>") shouldBe listOf("Rebecca Pap")
    }

    @Test
    fun `keeps a name of up to five words`() {
        lineup("<p>Rebecca Pap<br>Jean Claude van der Berg</p>") shouldBe listOf("Rebecca Pap", "Jean Claude van der Berg")
    }

    @Test
    fun `bills nobody when the description opens with prose`() {
        lineup("<p>Feinster Standup aus der Hauptstadt. Till Reiners</p><p>Rebecca Pap</p>") shouldBe emptyList()
    }

    @Test
    fun `bills a listing tile's night by the acts after its mit`() {
        // A listing tile has no description, so this is the overview's path.
        val title = "Just Signed! | mit Yasola, Victoria West & PARA"

        modusLineup(title, modusEventType(title), description = null) shouldBe
            listOf(
                ScrapedArtist("Yasola", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("Victoria West", ArtistRole.HEADLINER, titleDerived = true),
                ScrapedArtist("PARA", ArtistRole.HEADLINER, titleDerived = true)
            )
    }

    @Test
    fun `bills a duo with its tour as one act, as event 13091`() {
        val title = "viko & penglord Aquarium on tour 2026"

        modusLineup(title, modusEventType(title), description = null).map { it.name } shouldBe listOf("viko & penglord")
    }

    @Test
    fun `bills the band before a region tour with its year, not the members it lists, as event 22285`() {
        val title = "FRONTMEN Germany Tour 2027 - Live in Berlin"
        val description =
            Jsoup
                .parseBodyFragment(
                    """<div class="event-description"><p>Vier Musiker haben sich zusammengefunden.</p>""" +
                        """<p>FRONTMEN sind:<br>Stenli<br>Svilen Noev (Ostava)<br>Ivan Velkov (P.I.F.)<br>Ersin Mustafov (JEREMY?)</p></div>"""
                ).selectFirst(".event-description")

        modusLineup(title, EventType.CONCERT.name, description).map { it.name } shouldBe listOf("FRONTMEN")
    }

    @Test
    fun `splits two acts that are no known duo, tour or not`() {
        val title = "viko & someone Aquarium on tour 2026"

        modusLineup(title, modusEventType(title), description = null).map { it.name } shouldBe listOf("viko", "someone")
    }

    @Test
    fun `bills an act's own backing as the act alone`() {
        val title = "Lacrimosa mit Orchester"

        modusLineup(title, modusEventType(title), description = null).map { it.name } shouldBe listOf("Lacrimosa")
    }

    @Test
    fun `bills the acts behind a series name and a dash, not the series`() {
        val title = "With a Twist - Goldie333, JnnrHndrxx & ORANYA"

        modusLineup(title, modusEventType(title), description = null).map { it.name } shouldBe
            listOf("Goldie333", "JnnrHndrxx", "ORANYA")
    }

    @Test
    fun `a dashed title bills the comedian its description names`() {
        // #7377: the page's copy names the act and the programme apart.
        val html = """<p>In der Mitte von Yorick Thiedes zweitem Programm "Polygon" gibt es eine Pause!</p>"""
        val description = Jsoup.parseBodyFragment("""<div class="event-description">$html</div>""").selectFirst(".event-description")
        val title = "Yorick Thiede - Polygon"
        modusLineup(title, modusEventType(title), description).map { it.name } shouldBe listOf("Yorick Thiede")
    }

    @Test
    fun `a solo programme whose description names a comedian's trade is comedy and bills the comedian`() {
        // #7402: Modus states no category, and these three read as concerts from the title alone.
        val programmes =
            mapOf(
                "Yorick Thiede - Polygon" to
                    "In der Mitte von Yorick Thiedes zweitem Programm \"Polygon\" gibt es eine Pause! " +
                    "Des Weiteren greift der Internet-Nischen-Comedian erneut zu Sätzen.",
                "Andy Strauß - Dosenpfandbetrug" to "Ein pfiffiger Etikettenschwindel mit Andy Strauß. Ist es Comedy? Ist es Kabarett?",
                "Ludwig Benecke" to "Als Ingenieur mit Schweizer Wurzeln hat Ludwig Benecke die sichere Karriere für Comedy aufgegeben."
            )
        programmes.forEach { (title, text) ->
            val description = Jsoup.parseBodyFragment("""<div class="event-description"><p>$text</p></div>""").selectFirst(".event-description")
            val eventType = modusEventType(title, text)
            eventType shouldBe EventType.COMEDY.name
            modusLineup(title, eventType, description).map { it.name } shouldBe listOf(title.substringBefore(" - "))
        }
    }

    @Test
    fun `a concert whose description names no comedian's trade stays a concert`() {
        modusEventType("Too Many Zooz - Audio Lipstick Tour", "Die Brass-House-Band aus New York kommt mit neuem Album.") shouldBe EventType.CONCERT.name
        modusEventType("Off-Season", "A night of house music, with sounds by DJ Someone.") shouldBe EventType.PARTY.name
    }

    @Test
    fun `keeps an act's dash-joined tour or record name as before`() {
        listOf("Yorick Thiede - Polygon", "Andy Strauß - Dosenpfandbetrug", "Spree vom Weizen - Poetry Slam & Stand Up Show").forEach { title ->
            val eventType = modusEventType(title)
            modusLineup(title, eventType, description = null) shouldBe
                buildArtistsForEventType(title, subtitle = null, eventType = eventType, unpackWithFrame = true)
        }
    }

    @Test
    fun `bills nobody on a numbered session whose line-up is secret`() {
        val title = "Corrupted Blood Pit Session 004"

        modusLineup(title, modusEventType(title), description = null) shouldBe emptyList()
    }

    @Test
    fun `a slam night bills its labelled roster, the host first and the DJ without the crew`() {
        // Events 19941 and 19942: the title names the night, the description's roster names the readers.
        val html =
            "<p>Spree vom Weizen ist der frechste Lümmel der Berliner Live-Literatur.</p>" +
                "<p>Host: Julian Heun<br>Residents: Wolf Hogekamp, Ken Yamamoto<br>Gäste: Robert Alan, TBA<br>" +
                "DJ: Ernesto Linares (Calima)</p><p>Einlass 19:00, Beginn 20:00 // Die Veranstaltung ist teilbestuhlt //</p>"
        val description = Jsoup.parseBodyFragment("""<div class="event-description">$html</div>""").selectFirst(".event-description")

        listOf("Spree vom Weizen - Poetry Slam & Stand Up Comedy", "Spree vom Weizen - Poetry Slam & Stand Up Show").forEach { title ->
            modusLineup(title, modusEventType(title, description?.text()), description).map { it.name to it.role } shouldBe
                listOf(
                    "Julian Heun" to ArtistRole.HEADLINER,
                    "Wolf Hogekamp" to ArtistRole.SUPPORT,
                    "Ken Yamamoto" to ArtistRole.SUPPORT,
                    "Robert Alan" to ArtistRole.SUPPORT,
                    "Ernesto Linares" to ArtistRole.DJ
                )
        }
    }

    @Test
    fun `a concert keeps its title act though its description names a DJ`() {
        val description = Jsoup.parseBodyFragment("""<div class="event-description"><p>DJ: Someone Else</p></div>""").selectFirst(".event-description")

        modusLineup("Luna Simao", EventType.CONCERT.name, description).map { it.name } shouldBe listOf("Luna Simao")
    }

    @Test
    fun `bills nobody on a comedy series tile`() {
        modusLineup("Modus Comedy", modusEventType("Modus Comedy"), description = null) shouldBe emptyList()
    }

    @Test
    fun `a page that says sounds by is a DJ night, and a band blurb that names a DJ stays a concert`() {
        modusEventType("Off-Season", "TWENTY SIX FINALE WITH SOUNDS BY\nSPECIAL GUESTS:") shouldBe EventType.PARTY.name
        modusEventType("Too Many Zooz - Audio Lipstick Tour", "Brass house with a DJ set after the show.") shouldBe EventType.CONCERT.name
        modusEventType("Off-Season") shouldBe EventType.CONCERT.name
        modusEventType("Modus Comedy", "sounds by DJ X") shouldBe EventType.COMEDY.name
    }
}
