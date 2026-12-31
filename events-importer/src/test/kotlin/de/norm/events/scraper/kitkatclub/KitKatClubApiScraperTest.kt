package de.norm.events.scraper.kitkatclub

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.LocalTime

class KitKatClubApiScraperTest {
    private val pageUrl = "https://kitkatclub.org/Community/Eventkalender/Events.html"
    private val scraper = KitKatClubApiScraper()

    private val events by lazy { scraper.scrape(fixtureText("kitkatclub/kitkatclub-events.json"), pageUrl) }

    private fun night(id: Int) = events.single { it.sourceId == "kitkatclub:$id" }

    /** One night of the API, as JSON; a `null` field is left out. */
    private fun entry(
        title: String = "Psycho",
        date: String? = "2026-12-10",
        lineup: String? = null
    ): String =
        listOf("id" to "7", "date" to date, "title" to title, "start" to "22:00", "end" to "06:00", "lineup" to lineup)
            .filter { it.second != null }
            .joinToString(",", "{", "}") { (key, value) -> "\"$key\":${quoted(value!!)}" }

    private fun quoted(text: String) =
        "\"" +
            text
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "\\r")
                .replace("\n", "\\n") + "\""

    private fun scrapeOne(entry: String): ScrapedEvent = scraper.scrape("""{"events":[$entry]}""", pageUrl).single()

    @Test
    fun `reads one party per entry with the API id as its identity`() {
        events shouldHaveSize 39
        events.map { it.sourceId }.toSet() shouldHaveSize 39
        events.all { it.eventType == "PARTY" } shouldBe true
        events.first().sourceId shouldBe "kitkatclub:30"
        events.first().sourceUrl shouldBe "$pageUrl#kalender-2026-12"
        night(59).sourceUrl shouldBe "$pageUrl#kalender-2027-01"
    }

    @Test
    fun `keeps two nights on one date apart`() {
        events.filter { it.eventDate == LocalDate.of(2026, 12, 12) }.map { it.title } shouldContainExactly
            listOf("Tango Bizarre", "CarneBall Bizarre-KitKatClubnacht")
        night(395).startTime shouldBe LocalTime.of(19, 0)
    }

    @Test
    fun `ends a night after midnight on the next day and a day rave on its own`() {
        night(30).endDate shouldBe LocalDate.of(2026, 12, 3)
        night(30).endTime shouldBe LocalTime.of(6, 0)
        night(395).endDate shouldBe LocalDate.of(2026, 12, 13)
        night(35).startTime shouldBe LocalTime.of(8, 0)
        night(35).endDate shouldBe LocalDate.of(2026, 12, 6)
        night(35).endTime shouldBe LocalTime.of(18, 0)
    }

    @Test
    fun `reads a night without times or text`() {
        val night = scrapeOne("""{"id":65,"date":"2027-01-08","title":"Red Light Tisco","series":"Red Light Tisco","lineup":null}""")

        night.title shouldBe "Red Light Tisco"
        night.startTime.shouldBeNull()
        night.endDate.shouldBeNull()
        night.endTime.shouldBeNull()
        night.description.shouldBeNull()
        night.genre.shouldBeNull()
        night.artists.shouldBeEmpty()
    }

    @Test
    fun `reads a live concert title as a concert by its act`() {
        // Event 17682: `GRAUSAME TÖCHTER - Live Concert` with no line-up was a party with nobody billed.
        val concert = scrapeOne(entry(title = "GRAUSAME TÖCHTER - Live Concert"))

        concert.eventType shouldBe "CONCERT"
        concert.artists.map { it.name to it.role } shouldContainExactly listOf("GRAUSAME TÖCHTER" to ArtistRole.HEADLINER)
        scrapeOne(entry(title = "Live Concert Bizarre")).eventType shouldBe "PARTY"
    }

    @Test
    fun `reads a list of acts, one per line, with the ticket link and the motto`() {
        val monday = night(36)

        monday.artists.map { it.name } shouldContainExactly listOf("Diego Montiel", "Xminder", "Frankie Flowerz", "Ricardo Rodriguez")
        monday.artists.all { it.role == ArtistRole.DJ && it.stage == null } shouldBe true
        monday.ticketUrl shouldBe "https://de.ra.co/events/2561834"
        monday.description!! shouldStartWith "Every Monday we strive to bring you the best music Berlin can offer"
        monday.description shouldNotContain "https://de.ra.co"
        monday.description shouldNotContain "\r"
        monday.description shouldEndWith "Dresscode: We have a slightly relaxed Dresscode on Mondays. " +
            "Colourful, Fantasy Costumes, Kinky Sportwear, Smart Casual, Black Tops, Black/Colourful TShirts/Shirts, Mesh TShirts - it is your choice. " +
            "No longsleeve pullovers, please."
    }

    @Test
    fun `reads a bulleted list of acts and the genres of each floor`() {
        val piepShow = night(46)

        piepShow.artists shouldHaveSize 14
        piepShow.artists.map { it.name }.take(4) shouldContainExactly listOf("Juan del Chambo", "Yves Meyer", "Núria", "Me.rseis")
        piepShow.genre shouldBe "Techno, Hard Techno, Hard Trance/Bounce, Schranz, Industrial, Trance & Bounce, Pop, House & Disco"
    }

    @Test
    fun `reads only the labelled sentences of a line-up written as prose`() {
        val saturday = night(33)

        // The prose ("Ebenfalls bereits ab 20 Uhr separate Veranstaltung im Basement: Stolz und Demut") bills nobody.
        saturday.artists.map { it.stage }.distinct() shouldContainExactly listOf("Mainfloor", "Prisma Floor")
        saturday.artists.first().name shouldBe "Unerhört"
        saturday.artists.none { "Stolz" in it.name || "Bachata" in it.name || "Quartet" in it.name } shouldBe true
        saturday.genre.shouldBeNull()
        saturday.ticketUrl.shouldBeNull()
    }

    @Test
    fun `reads the weekend warm-up in either language as doors before the party`() {
        night(33).doorsTime shouldBe LocalTime.of(20, 0)
        night(33).startTime shouldBe LocalTime.of(22, 0)
        night(32).doorsTime shouldBe LocalTime.of(20, 0)
        night(32).startTime shouldBe LocalTime.of(22, 0)
        night(30).doorsTime.shouldBeNull()
        night(30).startTime shouldBe LocalTime.of(22, 0)
        night(395).doorsTime.shouldBeNull()
    }

    @Test
    fun `bills nobody for a line-up still to be announced`() {
        night(58).artists.shouldBeEmpty()
        night(31).artists.map { it.name } shouldContainExactly listOf("SASKiA SASSE", "Antya")
    }

    @Test
    fun `maps a line-up split across rooms, one room per line`() {
        val night =
            scrapeOne(
                entry(
                    lineup =
                        "Main: Karim Alkhayat, Maniaclina.\r\nDragon: Bonnie Ford, Burnhard.\r\n" +
                            "4. Raum feat. JUNGLI ARTCAR: Bunny Swamp b2b Nibiru, Digitalsteak\r\nSalon Rouge: Mei (live)"
                )
            )

        night.artists.map { it.stage to it.name } shouldContainExactly
            listOf(
                "Main" to "Karim Alkhayat",
                "Main" to "Maniaclina",
                "Dragon" to "Bonnie Ford",
                "Dragon" to "Burnhard",
                "4. Raum" to "Bunny Swamp",
                "4. Raum" to "Nibiru",
                "4. Raum" to "Digitalsteak",
                "Salon Rouge" to "Mei"
            )
        night.artists.filter { it.b2bWithPrevious }.map { it.name } shouldContainExactly listOf("Nibiru")
    }

    // #7066: event 16368 billed `Ricardo Rodriguez all nite long`; the API on 2026-12-21.
    @Test
    fun `takes the all-night note off the last act of a line`() {
        scrapeOne(entry(lineup = "Robert Owens\r\n\r\nFrankie Flowerz & Ricardo Rodriguez all nite long")).artists.map { it.name } shouldContainExactly
            listOf("Robert Owens", "Frankie Flowerz", "Ricardo Rodriguez")
    }

    // #7295: the CarneBall on 2026-12-26 billed `im Basement` and `mit Kodah`; the API on 2026-12-24.
    @Test
    fun `ends a room's sentence at an open list`() {
        val night =
            scrapeOne(
                entry(
                    lineup =
                        "Decks ab 22 Uhr: Elixier, Wolle XDP, Jam El Mar, Fran-Cee, Marvel Gold u.a.. " +
                            "Disco Bizarre im 4. Raum, im Basement, mit Kodah, Maltitz und Danni Morali. " +
                            "Salon Rouge (ab 2 Uhr) im 5. Raum, im Basement. " +
                            "Prisma Floor: Bachata Workshop (19-24 Uhr), Nair und NasNan."
                )
            )

        night.artists.map { it.stage to it.name } shouldContainExactly
            listOf(
                null to "Elixier",
                null to "Wolle XDP",
                null to "Jam El Mar",
                null to "Fran-Cee",
                null to "Marvel Gold",
                "Prisma Floor" to "Nair",
                "Prisma Floor" to "NasNan"
            )
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Main: Kacy, Listorio u.a. Dragon: Ron Squirt",
            "Main: Kacy, Listorio u. a.. Dragon: Ron Squirt",
            "Main: Kacy, Listorio usw. Dragon: Ron Squirt"
        ]
    )
    fun `takes the open-list mark off a room's last act`(lineup: String) {
        scrapeOne(entry(lineup = lineup)).artists.map { it.stage to it.name } shouldContainExactly
            listOf("Main" to "Kacy", "Main" to "Listorio", "Dragon" to "Ron Squirt")
    }

    // #6456: Four Play (event 59) billed nobody in its afterhour; the API on 2026-12-13.
    @Test
    fun `reads a room label with a clock in it`() {
        val night =
            scrapeOne(
                entry(lineup = "DJs: Kacy, Listorio. Prisma Bar - Afterhour from [9:00]: Ron Squirt, Alina Matini, Kalimanda")
            )

        night.artists.map { it.stage to it.name } shouldContainExactly
            listOf(
                null to "Kacy",
                null to "Listorio",
                "Prisma Bar - Afterhour" to "Ron Squirt",
                "Prisma Bar - Afterhour" to "Alina Matini",
                "Prisma Bar - Afterhour" to "Kalimanda"
            )
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Pool from 9:00: Ron Squirt | Pool",
            "Pool (9:00): Ron Squirt | Pool",
            "Pool ab [9:00]: Ron Squirt | Pool",
            "Garden – Chill Out: Ron Squirt | Garden – Chill Out",
            "Dragon ab 22 Uhr: Ron Squirt | Dragon"
        ]
    )
    fun `takes the clock off a room label`(
        lineup: String,
        room: String
    ) {
        scrapeOne(entry(lineup = "Main: Kacy. $lineup")).artists.map { it.stage to it.name } shouldContainExactly
            listOf("Main" to "Kacy", room to "Ron Squirt")
    }

    @Test
    fun `drops the sentence of a label with four words besides a dash`() {
        scrapeOne(entry(lineup = "Main: Kacy. Pool Bar - Late Night Lounge: Ron Squirt")).artists.map { it.name } shouldContainExactly
            listOf("Kacy")
    }

    // Event 394 billed the artists `Boudica I Gegen Floor`, `Skin Floor`, `Dragon Floor` and `Separé Floor`; the API on 2026-12-06.
    @Test
    fun `reads a floor heading as the room of the acts under it`() {
        val night =
            scrapeOne(
                entry(
                    lineup =
                        "w/: BOUDICA LONDON & SKIN MADRID\r\n\r\n▪ BOUDICA I GEGEN FLOOR\r\n▫ BearoOo \r\n▫ Metaraph b2b Samantha Togni \r\n▫ OCD \r\n\r\n" +
                            "▪ SKIN FLOOR\r\n▫ DJ TURBO \r\n▫ Marcus L \r\n\r\n▪ DRAGON FLOOR\r\n▫ ADAM MUNNINGS \r\n\r\n▪ SEPARÉ FLOOR \r\n▫ Gloria Viagra"
                )
            )

        night.artists.map { it.stage to it.name } shouldContainExactly
            listOf(
                "Boudica I Gegen Floor" to "BearoOo",
                "Boudica I Gegen Floor" to "Metaraph",
                "Boudica I Gegen Floor" to "Samantha Togni",
                "Boudica I Gegen Floor" to "OCD",
                "Skin Floor" to "DJ TURBO",
                "Skin Floor" to "Marcus L",
                "Dragon Floor" to "ADAM MUNNINGS",
                "Separé Floor" to "Gloria Viagra"
            )
        night.artists.filter { it.b2bWithPrevious }.map { it.name } shouldContainExactly listOf("Samantha Togni")
        night.promoters shouldContainExactly listOf("BOUDICA LONDON", "SKIN MADRID")
    }

    // #6440: Four Play billed its 13 shows, stations and workshops as DJs; the API on 2026-12-13. #6456: its afterhour billed nobody.
    @Test
    fun `bills only the DJs of a night whose other rooms list shows`() {
        val fourPlay = night(59)
        val afterhour = listOf("Ron Squirt", "Alina Matini", "Kalimanda")

        fourPlay.artists.map { it.name } shouldContainExactly
            listOf(
                "vom Feisten",
                "Karim Alkhayat",
                "DJ Artin",
                "MEEMA",
                "Jaycap",
                "Momentum",
                "Annie O",
                "Multifuse",
                "DJ Trust.The.Girl",
                "Fixie Fate",
                "Kacy",
                "Paula Hilton",
                "Listorio",
                "Enzio Etchaberri",
                "Sven Weisemann",
                "Kinky String"
            ) + afterhour
        fourPlay.artists.filter { it.name in afterhour }.all { it.stage == "Prisma Bar - Afterhour" } shouldBe true
        fourPlay.artists.filterNot { it.name in afterhour }.all { it.stage == null } shouldBe true
        fourPlay.artists.all { it.role == ArtistRole.DJ } shouldBe true
    }

    @Test
    fun `skips the lines under a programme floor heading`() {
        val night =
            scrapeOne(
                entry(
                    lineup =
                        "▪ DJS\r\n▫ Kacy\r\n▪ PERFORMANCES\r\n▫ Burlesque Show\r\n▫ Aerial Hoop\r\n▪ Interactive Stations\r\n▫ Kinky Booth\r\n" +
                            "▪ Workshop at 8pm\r\n▫ What Turns You On\r\n▪ PERFORMANCE FLOOR\r\n▫ Annie O"
                )
            )

        night.artists.map { it.stage to it.name } shouldContainExactly listOf(null to "Kacy", "Performance Floor" to "Annie O")
    }

    // #7813: event 16385 billed the awareness team alone; the API on 2026-12-31.
    @Test
    fun `reads the floors of a line-up with triangle headings`() {
        val tisco = night(65)

        tisco.artists.map { it.stage to it.name } shouldContainExactly
            listOf(
                "Main" to "Alex Friday",
                "Main" to "BOBAZ",
                "Main" to "CatMint",
                "Main" to "FINYA",
                "Dragon" to "CLEO",
                "Dragon" to "Lucia Lu",
                "Dragon" to "RAGE",
                "Séparée" to "DOLTER",
                "Séparée" to "La Dolce Vici",
                "Séparée" to "High Protocol",
                "Séparée" to "StimoLant",
                "Séparée" to "Roter Baron",
                "Prisma Bar" to "FILLE DE JWA",
                "Prisma Bar" to "KVKN",
                "Prisma Bar" to "SIBAST"
            )
        tisco.artists.filter { it.b2bWithPrevious }.map { it.name } shouldContainExactly listOf("La Dolce Vici", "StimoLant", "Roter Baron")
        tisco.artists.all { it.role == ArtistRole.DJ } shouldBe true
        tisco.doorsTime shouldBe LocalTime.of(20, 0)
        tisco.endDate shouldBe LocalDate.of(2027, 1, 9)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "◢◤ MAIN;Kacy;◢ Awareness: Section 8 Berlin | Main",
            "◢◤ MAIN;Kacy;◢◤ AWARENESS TEAM;Section 8 Berlin | Main",
            "◢ MAIN: Kacy;◢ Awareness: Section 8 Berlin | Main",
            "◢◤ MAIN FEAT. A Crew With a Very Long Name:;Kacy | Main",
            "◢◤ DJS;Kacy |",
            "◢◤;Kacy |",
            "Main: Kacy. Awareness Team: Section 8 Berlin | Main",
            "Kacy;Awareness: Section 8 Berlin |"
        ]
    )
    fun `bills the acts beside an awareness team, and no team`(
        lineup: String,
        floor: String?
    ) {
        scrapeOne(entry(lineup = lineup.replace(";", "\r\n"))).artists.map { it.stage to it.name } shouldContainExactly listOf(floor to "Kacy")
    }

    @Test
    fun `drops a programme room label in any case and keeps a floor named with the word`() {
        val night =
            scrapeOne(
                entry(
                    lineup =
                        "Main: Kacy. PERFORMANCES: Burlesque Show. Workshops ab 20 Uhr: Kinky Booth. " +
                            "Performance Floor: Paula Hilton. Workshop Lounge: Jaycap"
                )
            )

        night.artists.map { it.stage to it.name } shouldContainExactly
            listOf("Main" to "Kacy", "Performance Floor" to "Paula Hilton", "Workshop Lounge" to "Jaycap")
    }

    @Test
    fun `keeps a host billed under a floor as an act`() {
        val night =
            scrapeOne(entry(lineup = "w/: Gegen, Mother Of Pearl\r\n▪ MAIN FLOOR\r\n▫ Mother Of Pearl\r\n▫ Reitze\r\n▪ DRAGON FLOOR\r\n▫ Ezekiel"))

        night.artists.map { it.stage to it.name } shouldContainExactly
            listOf("Main Floor" to "Mother Of Pearl", "Main Floor" to "Reitze", "Dragon Floor" to "Ezekiel")
        night.promoters shouldContainExactly listOf("Gegen")
    }

    @Test
    fun `bills the acts of a w-colon line without floors`() {
        val night = scrapeOne(entry(lineup = "w/: Reitze & Ezekiel"))

        night.artists.map { it.name } shouldContainExactly listOf("Reitze", "Ezekiel")
        night.promoters.shouldBeEmpty()
    }

    // `Floorplan` is Robert Hood's act: a name with `floor` in it is billed, and only a marked line is a heading.
    @Test
    fun `bills an act named for a floor on a line of its own`() {
        scrapeOne(entry(lineup = "Floorplan\r\nSkin Floor\r\nGloria Viagra")).artists.map { it.name } shouldContainExactly
            listOf("Floorplan", "Skin Floor", "Gloria Viagra")
    }

    @Test
    fun `keeps a long title whole`() {
        val title = "Nacktfleisch - Queer Naked Party for All Genders (Monday is Public Holiday) with Guests from Near and Far and a Very Long Name"

        scrapeOne(entry(title = title)).title shouldBe title
    }

    @ParameterizedTest
    @CsvSource(
        "Psycho, SCHEDULED",
        "ABGESAGT: Psycho, CANCELLED",
        "Verschoben: Psycho, POSTPONED",
        "Venue Änderung: Psycho, RELOCATED"
    )
    fun `leaves the status to the title`(
        title: String,
        status: EventStatus
    ) {
        val stored = scrapeOne(entry(title = title)).toEventEntity(venueId = 1, venueSlug = "kitkatclub", eventSourceId = 1)

        stored.status shouldBe status.name
    }

    @Test
    fun `skips an entry without a date`() {
        scraper.scrape("""{"events":[${entry(date = null)},${entry(date = "tba")}]}""", pageUrl).shouldBeEmpty()
    }

    @Test
    fun `reads an empty calendar as no nights`() {
        scraper.scrape("""{"from":"2026-12-01","events":[]}""", pageUrl).shouldBeEmpty()
    }

    @Test
    fun `fails on the error page the site answers with 200`() {
        val errorPage = """<h2 align="center"><br><br>Sorry - ein Fehler ist aufgetreten :-(</h2>"""

        shouldThrow<IllegalStateException> { scraper.scrape(errorPage, pageUrl) }.message!! shouldContain "Sorry - ein Fehler"
    }

    @Test
    fun `fails on JSON without an events array`() {
        shouldThrow<IllegalStateException> { scraper.scrape("""{"error":"range"}""", pageUrl) }
        shouldThrow<IllegalStateException> { scraper.scrape("""{"events":{}}""", pageUrl) }
    }

    @Test
    fun `credits the crew a title names`() {
        // #5080
        night(39).promoters shouldContainExactly listOf("The Mystic Rose")
    }
}
