package de.norm.events.scraper.labsaal

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.forChildrenPhrase
import de.norm.events.scraper.isForChildren
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [LabsaalCalendarScraper], against a saved copy of the real `/?mec-ical-feed=1` feed. */
class LabsaalCalendarScraperTest {
    private val scraper = LabsaalCalendarScraper()

    private val events: List<ScrapedEvent> by lazy { scraper.scrape(fixtureText("labsaal/labsaal-feed.ics")) }

    private fun event(slug: String) = events.single { it.sourceId == "labsaal:$slug" }

    @Test
    fun `scrape keeps the programme and drops the groups, courses, workshops and trips`() {
        events shouldHaveSize 22
        events.none { it.title.startsWith("Treffen der") || "Kurs" in it.title } shouldBe true
        events.none { "Workshop" in it.title && "TanzT" !in it.title } shouldBe true
        events.none { "Delitzsch" in it.title } shouldBe true
        events.minOf { it.eventDate } shouldBe LocalDate.of(2026, 10, 17)
        events.maxOf { it.eventDate } shouldBe LocalDate.of(2027, 2, 14)
    }

    @Test
    fun `scrape maps a night with its prose doors time, ticket link and poster`() {
        val event = event("silvester-im-labsaal-4")

        event.title shouldBe "Silvester im LabSaal"
        event.eventType shouldBe "PARTY"
        event.eventDate shouldBe LocalDate.of(2026, 12, 31)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.endDate.shouldBeNull()
        event.endTime.shouldBeNull()
        event.sourceUrl shouldBe "https://labsaal.de/events/silvester-im-labsaal-4/"
        event.ticketUrl shouldBe "https://labsaal.leoticket.de/50b5d3d6-a14a-4520-ac63-79ba49521bfc"
        event.imageUrl shouldBe "https://labsaal.de/wp-content/uploads/2026/04/Silvester-26.jpeg"
        event.description.shouldNotBeNull() shouldContain "DJ Mayaniko"
        event.description.shouldNotBeNull() shouldNotContain "https://"
        event.artists.shouldBeEmpty()
    }

    @Test
    fun `scrape reads the printed wall-clock time, not an offset-shifted one`() {
        val event = event("245")

        event.startTime shouldBe LocalTime.of(17, 0)
        event.eventType shouldBe "SHOW"
    }

    @Test
    fun `scrape keeps a dance night that offers a workshop before it`() {
        val event = event("swinging-tanzt-und-swing-workshop")

        event.eventType shouldBe "PARTY"
        event.doorsTime shouldBe LocalTime.of(18, 30)
        event.startTime shouldBe LocalTime.of(19, 0)
    }

    @Test
    fun `scrape types each night from the title, then the description, then a music cue`() {
        event("eugene-ionesco-die-nashoerner-labsaal-theater").eventType shouldBe "SHOW"
        event("neuseeland-gods-own-country-das-schoenste-ende-der-welt-315").eventType shouldBe "READING"
        event("prince-party-lasst-uns-die-legende-feiern").eventType shouldBe "PARTY"
        event("112").eventType shouldBe "CONCERT"
        event("648").eventType shouldBe "CONCERT"
        event("luebarser-weihnachtsmarkt-2025").eventType shouldBe "OTHER"
        event("luebarser-weihnachtsmarkt-2025").typeIsFallback shouldBe false
    }

    @Test
    fun `scrape decodes entities and collapses doubled spaces in a title`() {
        event("maire-breatnach-thomas-loefke-celtic-fiddle-harp-and-song").title shouldBe
            "Máire Breatnach & Thomas Loefke – Celtic Fiddle, Harp and Song"
        event("eugene-ionesco-die-nashoerner-labsaal-theater").title shouldBe "Eugène Ionesco: „Die Nashörner“ – LabSaal Theater"
    }

    @Test
    fun `scrape marks a night free when the prose says so`() {
        val event = event("kooperation-mit-der-musikschule-reinickendorf-32")

        event.free shouldBe true
        event.eventType shouldBe "CONCERT"
        event.startTime shouldBe LocalTime.of(19, 0)
        event("silvester-im-labsaal-4").free shouldBe false
    }

    @Test
    fun `isProgramme needs the programme category and no workshop or course before an und`() {
        val programme = listOf("Alle Kalendereinträge", "Alle Veranstaltungen")

        LabsaalCalendarScraper.isProgramme("Swinging TanzT und Swing-Workshop", programme) shouldBe true
        LabsaalCalendarScraper.isProgramme("VOLKSTANZ Workshop mit ANTOINE SENGERS", programme) shouldBe false
        LabsaalCalendarScraper.isProgramme("Tanzkurs im LabSaal", programme) shouldBe false
        LabsaalCalendarScraper.isProgramme("QIGONG Kurs 1", programme) shouldBe false
        // Event 12520: the title lost the word the slug keeps.
        LabsaalCalendarScraper.isProgramme("Kindertanzen im LabSaal", programme, "kindertanzen-im-labsaal-workshop-in-den-herbsferien-468") shouldBe false
        LabsaalCalendarScraper.isProgramme("Swinging TanzT und Swing-Workshop", programme, "swinging-tanzt-und-swing-workshop") shouldBe true
        LabsaalCalendarScraper.isProgramme("Popsong Singers", listOf("Alle Gruppen Termine", "Popsong Singers")) shouldBe false
    }

    @Test
    fun `scrape types a Lesebühne's year review a reading from its description, and bills it (#5722)`() {
        val calendar =
            "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nDTSTART;TZID=Europe/Berlin:20270109T200000\r\n" +
                "SUMMARY:BRAUSEBOYS: AUF NIMMERWIEDERSEHEN 2026\r\nURL:https://labsaal.de/events/brauseboys/\r\n" +
                "DESCRIPTION:Seit zwei Jahrzehnten blicken die Brauseboys auf das Jahr zurück\\, das sie in ihren " +
                "wöchentlichen Leseshows kommentiert haben.\r\nCATEGORIES:Alle Veranstaltungen\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

        val event = scraper.scrape(calendar).single()

        event.eventType shouldBe "READING"
        event.artists.map { it.name } shouldBe listOf("Brauseboys")
    }

    @Test
    fun `scrape marks a Theater für Kinder show for-children and leaves the market and the concerts unmarked`() {
        val calendar =
            "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nDTSTART;TZID=Europe/Berlin:20261114T140000\r\n" +
                "SUMMARY:Theater für Kinder: Die Zeitdiebe\r\nURL:https://labsaal.de/events/theater-fuer-kinder-die-zeitdiebe/\r\n" +
                "DESCRIPTION:Veranstaltung des Kindermusiktheater Berlin e.V. in Zusammenarbeit mit dem LabSaal.\\nSa\\, 14.11. 14:00 " +
                "(45 Minuten)\\n4-9 Jahre\r\nCATEGORIES:Alle Veranstaltungen\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

        val show = scraper.scrape(calendar).single()

        show.eventType shouldBe "SHOW"
        show.forChildrenPhrase shouldBe "für Kinder"
        event("luebarser-weihnachtsmarkt-2025").isForChildren shouldBe false
        event("112").isForChildren shouldBe false
        events.none { it.isForChildren } shouldBe true
    }

    @Test
    fun `scrape skips an entry without a URL and returns nothing for an empty calendar`() {
        val calendar =
            "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nDTSTART;TZID=Europe/Berlin:20261101T190000\r\nSUMMARY:Ohne Link\r\n" +
                "CATEGORIES:Alle Veranstaltungen\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

        scraper.scrape(calendar).shouldBeEmpty()
        scraper.scrape("BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n").shouldBeEmpty()
    }

    @Test
    fun `scrape types a run the description invites to see an exhibition (event 15282)`() {
        fun typeOf(description: String) =
            scraper
                .scrape(
                    "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nDTSTART;TZID=Europe/Berlin:20261205T080000\r\n" +
                        "SUMMARY:Weniger ist mehr – minimalistische Fotografie in s/w\r\nURL:https://labsaal.de/events/843-550/\r\n" +
                        "DESCRIPTION:$description\r\nCATEGORIES:Alle Veranstaltungen\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
                ).single()
                .eventType

        typeOf("Wir laden euch ein\\, die Ausstellung entweder zu den Öffnungszeiten oder während einer Veranstaltung anzusehen.") shouldBe "EXHIBITION"
        typeOf("Der Abend erinnert an die Ausstellung des letzten Jahres.") shouldBe "OTHER"
    }

    @Test
    fun `reads an exhibition from a description that says what the exhibition shows`() {
        // Event 15886.
        night("Jubiläums-FNK – die 20. in vierzig Jahren", "Die juryfreie Ausstellung zeigt mehr als 100 Bilder.").eventType shouldBe "EXHIBITION"
        night("Kiezbilder", "Die Ausstellung zeigt Fotografien aus dem Kiez.").eventType shouldBe "EXHIBITION"
    }

    private fun night(
        title: String,
        description: String = "Konzert"
    ): ScrapedEvent =
        scraper
            .scrape(
                listOf(
                    "BEGIN:VCALENDAR",
                    "BEGIN:VEVENT",
                    "DTSTART;TZID=Europe/Berlin:20270430T210000",
                    "SUMMARY:$title",
                    "DESCRIPTION:$description",
                    "URL:https://labsaal.de/events/a-night/",
                    "CATEGORIES:Alle Veranstaltungen",
                    "END:VEVENT",
                    "END:VCALENDAR"
                ).joinToString("\r\n")
            ).single()

    private fun acts(title: String) = night(title).artists.map { it.name }

    @Test
    fun `bills a concert title's act after mit, before erstmals im LabSaal or after a dash (events 15337, 15338 and 15710)`() {
        acts("Tanz in den Mai mit BLACKMAIL Berlin") shouldBe listOf("BLACKMAIL Berlin")
        acts("Bigband Kameleon erstmals im LabSaal") shouldBe listOf("Bigband Kameleon")
        acts("Herbstkonzert mit dem Shanty Chor Reinickendorf") shouldBe listOf("Shanty Chor Reinickendorf")
        acts("Kooperation mit der Musikschule Reinickendorf").shouldBeEmpty()
        // Event 15710: the band after the dash; lowercase words after one are prose.
        acts("Von Kishinev nach New York – Wedding Klezmer") shouldBe listOf("Wedding Klezmer")
        acts("Pigor singt – Benedikt Eichhorn muss begleiten").shouldBeEmpty()
    }

    @Test
    fun `bills the part before a dash when the description calls it an ensemble (event 20053)`() {
        val title = "Pippo Miller – Jazz, Brasilianische Musik, Kunstlied – eine Veranstaltung im LabSaal LAB"
        night(title, "Das Berliner Duo Pippo Miller verbindet Elemente des Jazz.").artists.map { it.name } shouldBe listOf("Pippo Miller")
        night(title, "Elemente des Jazz und der brasilianischen Musik.").artists.shouldBeEmpty()
    }

    @Test
    fun `types an opera as a show and bills nobody, and leaves a Kooperation a concert (events 17141 to 17143)`() {
        val opera =
            night(
                "Opernklasse der Musikschule Reinickendorf im Labsaal Lübars: Die Fee Urgèle von Ignaz Pleyel",
                "In der heiteren Märchenoper singt die Klasse."
            )

        opera.eventType shouldBe "SHOW"
        opera.artists.shouldBeEmpty()
        night("Kooperation mit der Musikschule Reinickendorf").eventType shouldBe "CONCERT"
    }

    @Test
    fun `types a disco as a party and bills nobody (event 15339)`() {
        val disco = night("Dorfdisco im LabSaal", "Am Plattentellern sorgt ein DJ für beste Stimmung und erfüllt eure Musikwünsche.")

        disco.eventType shouldBe "PARTY"
        disco.artists.shouldBeEmpty()
    }
}
