package de.norm.events.scraper.gedaechtniskirche

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventFeature
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class GedaechtniskircheCalendarScraperTest {
    private val url = "https://www.gedaechtniskirche-berlin.de/programm/veranstaltungsueberblick/online-kalender"
    private val events = GedaechtniskircheCalendarScraper().scrape(fixtureDocument("gedaechtniskirche/gedaechtniskirche-kalender.html", url), url)

    @Test
    fun `keeps only the pop, BlueChurch and experimental nights of the parish calendar`() {
        events.map { it.sourceId } shouldBe
            listOf(
                "gedaechtniskirche:43114116",
                "gedaechtniskirche:41253216",
                "gedaechtniskirche:53261705",
                "gedaechtniskirche:69785145",
                "gedaechtniskirche:42534809"
            )
    }

    @Test
    fun `reads a guest pop night in full`() {
        val felix = events.first()
        felix.title shouldBe "Felix Räuber | Wie klingt Weihnachten"
        felix.eventType shouldBe EventType.CONCERT.name
        felix.eventDate shouldBe LocalDate.of(2026, 12, 18)
        felix.startTime shouldBe LocalTime.of(20, 0)
        felix.sourceUrl shouldBe
            "https://www.gedaechtniskirche-berlin.de/programm/veranstaltungsueberblick/veranstaltung/43114116?cHash=656de7b9edab47d71bbd76796c278053"
        felix.artists shouldBe listOf(ScrapedArtist(name = "Felix Räuber", role = ArtistRole.HEADLINER))
        felix.genre.shouldBeNull()
        felix.priceNote.shouldBeNull()
        felix.features.shouldBeEmpty()
    }

    @Test
    fun `keeps a BlueChurch service as a concert with no act`() {
        val blueChurch = events.single { it.sourceId == "gedaechtniskirche:41253216" }
        blueChurch.eventType shouldBe EventType.CONCERT.name
        blueChurch.startTime shouldBe LocalTime.of(18, 0)
        blueChurch.artists.shouldBeEmpty()
    }

    @Test
    fun `drops ChurchDesk's copy mark and reads a CTM night's guests`() {
        val second = events.single { it.sourceId == "gedaechtniskirche:69785145" }
        second.title shouldBe "CTM Festival | Kali Malone presents \"Burning Song\" feat. Lucy Railton und Stephen O'Malley"
        second.genre shouldBe "Experimental"
        second.artists shouldBe
            listOf(
                ScrapedArtist(name = "Kali Malone", role = ArtistRole.HEADLINER),
                ScrapedArtist(name = "Lucy Railton", role = ArtistRole.GUEST),
                ScrapedArtist(name = "Stephen O'Malley", role = ArtistRole.GUEST)
            )
        events.single { it.sourceId == "gedaechtniskirche:42534809" }.artists.map { it.name } shouldBe listOf("Bára Gísladóttir")
    }

    @Test
    fun `credits the CTM Festival as promoter of its nights, and no promoter elsewhere`() {
        val ctmNights = listOf("gedaechtniskirche:53261705", "gedaechtniskirche:69785145", "gedaechtniskirche:42534809")
        events.filter { it.sourceId in ctmNights }.map { it.promoters } shouldBe List(ctmNights.size) { listOf("CTM Festival") }
        events.filterNot { it.sourceId in ctmNights }.flatMap { it.promoters }.shouldBeEmpty()
    }

    @Test
    fun `drops services, talks, the organ series, choirs, orchestras and the canon`() {
        listOf(
            "Gottesdienst mit Abendmahl und Taufe am 4. Advent",
            "Dreaming of a Queer Christmas I Christvesper",
            "Christnacht I \"Ich steh an deiner Krippen hier\"",
            "Fürbittandacht",
            "Musik und Wort zum Jahreswechsel I \"Fürchte dich nicht, denn ich bin mit dir\"",
            "\"Wir klagen den Kommunismus an\" I Kapellengespräch EXTRA",
            "\"Leben inmitten von Leben\" I Gedenken an Albert Schweitzer",
            "„Verleih‘ uns Frieden“ Gedenk- und Friedenskonzert zum Volkstrauertag",
            "Kirche geschlossen!",
            // An opening-hours notice in the calendar (event 21216).
            "Kirche erst ab 12 Uhr geöffnet!",
            "Kirchencafé",
            "Gemeindeausflug im Paul-Gerhardt-Jahr nach Lübben/Spreewald",
            "Orgelmusik mit Orgelführung",
            "Internationaler Orgelsommer #7 Gunnar Idenstam (Schweden)",
            "Orgelvesper",
            "Christian Steyer & Der Berliner Solistenchor entdecken Alte Weihnachtslieder neu",
            "Johannes Brahms: Ein deutsches Requiem, op. 45 mit dem Bach-Chor",
            "Oranienburger Konzertorchester | \"Nordlichter\"",
            "Benefizkonzert des AdventHealth Orchestra (Orlando/Florida, USA)",
            "Klangvolle Serenaden: Ein Konzertabend mit dem Orchester der Neuen Philharmonie",
            "Silvester-Festkonzert 2026 - Mozart und Haydn in der Gedächtniskirche | Concerto Brandenburg",
            "J. S. Bach: MATTHÄUS-PASSION 3D-immersive - Ensemble Memoria, Sebastian Heindl",
            "Kinderchorkonzert zum Advent"
        ).filterNot(::isOutOfScope).shouldBeEmpty()
    }

    @Test
    fun `keeps InSpirit, BlueChurch, gospel and the experimental nights at the organ`() {
        listOf(
            "InSpirit - Jazz am Sonntagabend: „Gleich einer Symphonie in Grün“",
            "InSpirit - Jazz am Sonntagabend: Organ trio infernal",
            "CTM Festival Sarah Davachi - Konzert für Solo Orgel und Ensemble",
            "Organ Anatomy - Neue Musik für Orgel und Elektronik",
            "Harlem Gospel Choir",
            "BlueChurch I Jazz, Pop und Gospel im Gottesdienst",
            "BlueChurch-Gottesdienst mit Einführung von Gloria Gogröf als Pop-Beauftragte der EKBO",
            "Felix Räuber | Wie klingt Weihnachten"
        ).filter(::isOutOfScope).shouldBeEmpty()
    }

    @Test
    fun `reads the act after the InSpirit series name, not the programme name`() {
        performers("InSpirit - Jazz am Sonntagabend: “Lovesongs” Gloria Blau & Band").map { it.name } shouldBe listOf("Gloria Blau")
        performers("InSpirit - Jazz am Sonntagabend: Nica's Dream Big Band").map { it.name } shouldBe listOf("Nica's Dream Big Band")
        performers("InSpirit - Jazz am Sonntagabend: Birgitta Flick & friends").map { it.name } shouldBe listOf("Birgitta Flick")
        performers("InSpirit - Jazz am Sonntagabend: „Gleich einer Symphonie in Grün“").shouldBeEmpty()
        performers("CTM Festival Sarah Davachi - Konzert für Solo Orgel und Ensemble").map { it.name } shouldBe listOf("Sarah Davachi")
        performers("Organ Anatomy - Neue Musik für Orgel und Elektronik").shouldBeEmpty()
    }

    @Test
    fun `marks a children's concert`() {
        val html =
            """
            <div class="kwgk__event-wrapper"><a href="/programm/veranstaltungsueberblick/veranstaltung/1?cHash=a">
            <div class="event-detail"><h3><span class="title">Rockkonzert für Kinder | Die Rabauken</span></h3>
            <p>Samstag, 06.03.2027 15:00 Uhr<br>Kaiser-Wilhelm-Gedächtnis-Kirche<br>Eintritt frei</p></div></a></div>
            """.trimIndent()
        val event = GedaechtniskircheCalendarScraper().scrape(org.jsoup.Jsoup.parse(html, url), url).single()
        event.features.single().feature shouldBe EventFeature.FOR_CHILDREN
        event.free shouldBe true
        event.priceNote shouldBe "Eintritt frei"
    }
}
