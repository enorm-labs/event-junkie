package de.norm.events.scraper.studioiiii

import de.norm.events.artist.canonicalArtistName
import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.importing.strippedArtists
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for [StudioIiiiOverviewPageScraper], against a saved copy of the real homepage. */
class StudioIiiiOverviewPageScraperTest {
    private val clock = Clock.fixed(Instant.parse("2026-10-17T10:00:00Z"), BERLIN)
    private val scraper = StudioIiiiOverviewPageScraper(clock)
    private val baseUrl = "https://studioiiii.de/"

    private val events: List<ScrapedEvent> by lazy { scraper.scrape(fixtureDocument("studioiiii/studioiiii-overview.html", baseUrl), baseUrl) }

    private fun night(title: String) = events.single { it.title == title }

    private fun djs(title: String) = night(title).artists.map { it.name }

    private fun cover(
        heading: String,
        title: String = "NIGHT",
        descr: String = "DJ ONE / DJ TWO"
    ): String =
        """
        <div class="t-cover"><div class="t-cover__carrier" data-content-cover-bg="https://static.tildacdn.net/x/flyer.png"></div>
        <div class="t001__wrapper"><div class="t001__uptitle">$heading</div>
        <div class="t001__title"><div>$title</div></div><div class="t001__descr"><div>$descr</div></div></div></div>
        """.trimIndent()

    private fun scrapeOne(html: String) = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

    @Test
    fun `scrape reads every cover block of the programme`() {
        events shouldHaveSize 6
        events.map { it.eventDate } shouldContainExactly
            listOf("2026-10-16", "2026-10-17", "2026-10-17", "2026-10-23", "2026-10-24", "2026-10-31").map(LocalDate::parse)
    }

    @Test
    fun `scrape maps a club night with its two title lines, image and every DJ`() {
        val event = night("EROTIC DISCOUNT CLUB – PORSCHELANE")

        event.eventType shouldBe "PARTY"
        event.typeIsFallback shouldBe false
        event.startTime shouldBe LocalTime.MIDNIGHT
        event.imageUrl shouldBe "https://static.tildacdn.net/tild3637-3866-4634-b835-323461386362/noroot.png"
        event.sourceUrl shouldBe baseUrl
        event.sourceId shouldBe "studio_iiii:2026-10-16-erotic-discount-club"
        event.description.shouldBeNull()
        event.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.DJ)
        djs("EROTIC DISCOUNT CLUB – PORSCHELANE") shouldContainExactly
            listOf("MISS BASHFUL", "DBBD", "PLAYBEYBUNNY", "NYENNEA", "PORSCHELANE", "BABYNYMPH", "ARSEN")
    }

    @Test
    fun `a night of installation credits only is an exhibition with an end time`() {
        val event = night("HIDDEN PROCESSES")

        event.eventType shouldBe "EXHIBITION"
        event.startTime shouldBe LocalTime.of(20, 0)
        event.endDate shouldBe LocalDate.of(2026, 10, 17)
        event.endTime shouldBe LocalTime.of(22, 0)
        event.artists.shouldBeEmpty()
        event.description shouldBe
            "MEDIA ART INSTALLATIONS BY ORNELLA FIERES, KENNEDY + SWAN, ROBERT SEIDEL\nCURATED BY MARCUS BOXLER & PEGGY SCHOENEGGE WITH MKV."
    }

    @Test
    fun `two nights on one date keep separate identities`() {
        night("BOYS NOIZE").sourceId shouldBe "studio_iiii:2026-10-17-boys-noize"
        night("HIDDEN PROCESSES").sourceId shouldBe "studio_iiii:2026-10-17-hidden-processes"
    }

    @Test
    fun `a ticket notice is the description and a more-tba tail bills nobody`() {
        night("BOYS NOIZE").description shouldBe "TICKETS AT THE DOOR."
        djs("BOYS NOIZE") shouldContainExactly listOf("BOYS NOIZE", "ADAME DJ", "MEG10", "TINKERHELL", "TAUBE")
    }

    @Test
    fun `a comma list broken across lines is one line-up beside its installation credit`() {
        night("EXZESS").description shouldBe "VISUAL INSTALLATION BY JOS TAPPE"
        djs("EXZESS") shouldContainExactly listOf("RAPHA GARCES", "C3MSTA", "KEANU", "ROBIN CARBO", "LEWIS")
    }

    @Test
    fun `a title line ending in a dash joins the next and a room tail is the act's stage`() {
        val event = night("STUDIO NIGHT – CARL BERGÉ INVITES")

        event.sourceId shouldBe "studio_iiii:2026-10-24-studio-night"
        event.artists.single { it.name == "YOUNG LYCHEE" }.stage shouldBe "Clubroom"
        djs("STUDIO NIGHT – CARL BERGÉ INVITES") shouldContainExactly listOf("TAI LOKUN", "CHIOMA", "CARL BERGÉ", "FBI", "YOUNG LYCHEE")
    }

    @Test
    fun `a save-the-date without weekday or line-up is a fallback party`() {
        val event = night("STUDIO HALLOWEEN")

        event.eventDate shouldBe LocalDate.of(2026, 10, 31)
        event.startTime shouldBe LocalTime.of(22, 0)
        event.eventType shouldBe "PARTY"
        event.typeIsFallback shouldBe true
        event.description.shouldBeNull()
        event.artists.shouldBeEmpty()
    }

    private fun lineup(vararg lines: String) = scrapeOne(cover("FRI 23 OCTOBER 9PM", descr = lines.joinToString("<br>"))).artists.map { it.name }

    @Test
    fun `an editor note left in the line-up bills nobody`() {
        lineup("DJ ONE", "Clarify the DJ set lineupUse consistent DJ capitalization") shouldContainExactly listOf("DJ ONE")
    }

    @Test
    fun `a sentence pasted onto a capitals name is cut off`() {
        // Event 18603.
        lineup("EXPERIMENTAL UNDERGROUND BASS SOUNDS WITH SPRITEEYEZ, LEAU, MEDUSSAR B2B NANATRANQUILLOThis Thursday, we open our doors ") shouldContainExactly
            listOf("SPRITEEYEZ", "LEAU", "MEDUSSAR B2B NANATRANQUILLO")
    }

    @Test
    fun `an unnamed special act bills nobody and a dashed room label names the room`() {
        // Event 18604.
        val event = scrapeOne(cover("THUR 31 DECEMBER 10PM", descr = "KEV KOKO + SPECIAL LIVE ACT<br>DJ KILLING, CAINE<br>CLUBROOM - NATALIA ESCOBAR"))

        event.artists.map { it.name to it.stage } shouldContainExactly
            listOf("KEV KOKO" to null, "DJ KILLING" to null, "CAINE" to null, "NATALIA ESCOBAR" to "Clubroom")
    }

    @Test
    fun `an invite-only night is private and skipped`() {
        // Event 18602.
        val html =
            cover("THUR 17 DECEMBER 10PM", title = "GOODBYE PARTY<br>SPECIAL INVITE ONLY. GOODBYE PARTY WITH MISS BASHFUL", descr = " ") +
                cover("SAT 19 DECEMBER 10PM")

        scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).map { it.title } shouldContainExactly listOf("NIGHT")
    }

    @Test
    fun `a bracketed line with an end stop bills the acts inside it`() {
        lineup("(Anna Mccarthy FEAT. Philip Errico & Michael TAPPER).") shouldContainExactly
            listOf("Anna Mccarthy", "Philip Errico", "Michael TAPPER")
    }

    @Test
    fun `a dj-set credit in prose bills the names after by and stays in the description`() {
        val line = "FILM SCREENING WITH A, FOLLOWED BY A PERFORMANCE BY B AND DJ SETS BY DOUNIA AND MATHIS AND DJ SALIVA."
        val event = scrapeOne(cover("THUR 5 NOVEMBER 8PM", title = "MOLT", descr = "$line<br>Clarify the DJ set lineupUse consistent DJ capitalization"))

        event.artists.map { it.name } shouldContainExactly listOf("DOUNIA", "MATHIS", "DJ SALIVA")
        event.artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.DJ)
        event.description shouldBe line
    }

    @Test
    fun `a night with an installation credit and dj sets is a party, not an exhibition`() {
        val event =
            scrapeOne(
                cover(
                    "FRI 6 NOVEMBER 9PM",
                    title = "ART JAM",
                    descr = "WITH AN IMMERSIVE INSTALLATION BY SARAH ILLENBERGER AND DJ SETS BY KAPOTE, CLEEEO, STUMP VALLEY AND RUBBERMAIDXXX"
                )
            )

        event.artists.map { it.name } shouldContainExactly listOf("KAPOTE", "CLEEEO", "STUMP VALLEY", "RUBBERMAIDXXX")
        event.eventType shouldBe "PARTY"
    }

    private fun credited(vararg lines: String) = scrapeOne(cover("FRI 23 OCTOBER 9PM", descr = lines.joinToString("<br>")))

    @Test
    fun `installation and curator credits bill nobody and keep a night an exhibition`() {
        val event = credited("DIGITAL INSTALLATION BY VISUAL NOTES", "CURATED BY ANNA & BEN", "MUSIC CURATED BY CLARA")

        event.artists.shouldBeEmpty()
        event.eventType shouldBe "EXHIBITION"
    }

    @Test
    fun `a set list ends at its sentence or at the next credit`() {
        credited("DJ SETS BY LUCIA LU & RAGE. SPECIAL GUESTS: MADAME X.").artists.map { it.name } shouldContainExactly listOf("LUCIA LU", "RAGE")
        credited("DJ SETS BY OLAF, DISCOTOPIAN, AN INSTALLATION BY ALISA").artists.map { it.name } shouldContainExactly listOf("OLAF", "DISCOTOPIAN")
        credited("DJ SETS BY OLAF AND A LIGHT SHOW BY ALISA").artists.map { it.name } shouldContainExactly listOf("OLAF")
    }

    @Test
    fun `the november page bills the performances credits and a line that goes on with and`() {
        val clock = Clock.fixed(Instant.parse("2026-11-18T10:00:00Z"), BERLIN)
        val page = StudioIiiiOverviewPageScraper(clock).scrape(fixtureDocument("studioiiii/studioiiii-overview-2026-11-18.html", baseUrl), baseUrl)

        fun acts(title: String) = page.single { it.title == title }.artists.map { it.name to it.role }

        acts("STUDIO NIGHT – SALIMATA INVITES") shouldContainExactly
            listOf("MIKE STARR", "SALIMATA", "UNITY", "DAISY WEWEH", "CLEO", "LUCIA LU").map { it to ArtistRole.DJ }
        acts("WASTED SUMMER").take(3) shouldContainExactly
            listOf("LELOSA" to ArtistRole.LIVE, "G LA SOSITA" to ArtistRole.LIVE, "ELIESG" to ArtistRole.DJ)
        acts("WASTED SUMMER").last() shouldBe ("JALE" to ArtistRole.DJ)
        acts("WASTED SUMMER") shouldHaveSize 13
    }

    @Test
    fun `performances credits bill by role, and a performance by one act stays a credit`() {
        credited("LIVE PERFORMANCE BY ANA. DJ PERFORMANCES WITH BEN & CARA.").artists.map { it.name to it.role } shouldContainExactly
            listOf("ANA" to ArtistRole.LIVE, "BEN" to ArtistRole.DJ, "CARA" to ArtistRole.DJ)
        credited("A PERFORMANCE BY ANA, AN INSTALLATION BY BEN").artists.shouldBeEmpty()
        credited("DJ SET WITH FRIENDS BY ANA").artists.shouldBeEmpty()
    }

    @Test
    fun `a line that opens with and or an ampersand goes on with the line before it`() {
        credited("WITH DJ SETS BY CLEO", "AND LUCIA LU").artists.map { it.name } shouldContainExactly listOf("CLEO", "LUCIA LU")
        credited("ANA, BEN", "& CARA").artists.map { it.name } shouldContainExactly listOf("ANA", "BEN", "CARA")
        credited("DJ SETS BY ANA", "AND MORE").artists.map { it.name } shouldContainExactly listOf("ANA")
        credited("ANDY, BEN").artists.map { it.name } shouldContainExactly listOf("ANDY", "BEN")
    }

    @Test
    fun `lowercase, music and live-set credits bill their acts and a more tail bills nobody`() {
        val event = credited("dj set by Ana & more", "MUSIC BY BEN", "LIVE SETS BY CARA AND DANI AND MORE")

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("Ana" to ArtistRole.DJ, "BEN" to ArtistRole.DJ, "CARA" to ArtistRole.LIVE, "DANI" to ArtistRole.LIVE)
    }

    @Test
    fun `an invited act and the acts joined on the decks bill as djs and make the night a party`() {
        val line = "JOINED BY JJYUN KIM AND NICOLAS M ON THE DECKS, WITH VISUAL INSTALLATIONS BY STUDIO HARDKOR AND LUSIA KOR."
        val event = scrapeOne(cover("SAT 7 NOVEMBER 9PM", title = "STUDIO NIGHT<br>INVITES JAXX TMS", descr = line))

        event.title shouldBe "STUDIO NIGHT – INVITES JAXX TMS"
        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("JAXX TMS" to ArtistRole.DJ, "JJYUN KIM" to ArtistRole.DJ, "NICOLAS M" to ArtistRole.DJ)
        event.eventType shouldBe "PARTY"
        event.description shouldBe line
    }

    @Test
    fun `joined by without on the decks stays a credit that bills nobody`() {
        val event = credited("JOINED BY STUDIO HARDKOR WITH VISUAL INSTALLATIONS.")

        event.artists.shouldBeEmpty()
        event.eventType shouldBe "EXHIBITION"
    }

    @Test
    fun `lowercase cues bill too, and an act invited and joined bills once`() {
        val event = scrapeOne(cover("SAT 7 NOVEMBER 9PM", title = "Studio Night<br>invites Jaxx TMS", descr = "joined by JAXX TMS & Ana on the decks."))

        event.artists.map { it.name } shouldContainExactly listOf("Jaxx TMS", "Ana")
    }

    @Test
    fun `an act invited and credited under another spacing bills once`() {
        // Event 17069: the title invites LE TIZI, the credit line spells LETIZI.
        val event =
            scrapeOne(
                cover("SAT 12 DECEMBER 9PM", title = "STUDIO NIGHT<br>INVITES LE TIZI", descr = "DJ SETS BY LETIZI B2B OLIVER BARDUHN, GOME")
            )

        event.artists.map { it.name } shouldContainExactly listOf("LE TIZI B2B OLIVER BARDUHN", "GOME")
    }

    @Test
    fun `invites inside a title line or a credit line bills nobody new`() {
        scrapeOne(cover("SAT 7 NOVEMBER 9PM", title = "STUDIO INVITES JAXX", descr = "CURATED BY ANA, WHO INVITES BEN")).artists.shouldBeEmpty()
    }

    @Test
    fun `feat without its stop is part of a name`() {
        lineup("Little Feat Revival", "ANA feat. BEN") shouldContainExactly listOf("Little Feat Revival", "ANA", "BEN")
    }

    @Test
    fun `an act named with and bills as two, the accepted limitation`() {
        credited("DJ SETS BY SUN AND MOON").artists.map { it.name } shouldContainExactly listOf("SUN", "MOON")
    }

    @Test
    fun `an act keeps its own bracket, an abbreviation stop and a joined name`() {
        lineup("SOLO", "SICKBOYRARI (BLACK KRAY)", "Harry Connick Jr.", "DJ SoundCloud b2b McCarthy", "BabyNymph.") shouldContainExactly
            listOf("SOLO", "SICKBOYRARI (BLACK KRAY)", "Harry Connick Jr.", "DJ SoundCloud b2b McCarthy", "BabyNymph")
    }

    @Test
    fun `a line-up label bills nobody and the first act keeps its name`() {
        val lostinit = "LINE UP: DJ IDLESTEDT, GATO, HUMANANGST, YYD1GITAL, SERANE, ABUGLITSCH<br>SAINTCHRISTBABY"
        scrapeOne(cover("fri 13 NOVEMBER 10PM", title = "LOSTINIT", descr = lostinit)).artists.map { canonicalArtistName(it.name) } shouldContainExactly
            listOf("DJ Idlestedt", "Gato", "Humanangst", "YYD1GITAL", "Serane", "Abuglitsch", "Saintchristbaby")
    }

    @Test
    fun `a performance tail is no part of the act's name`() {
        val vakuum = "LINE UP: OLAFUR MOWA (PERFORMANCE)<br>SOFTMATTER, BLEAC B2B AMELIE KAHL, MARIA MAGDALENA, MAPPINE B2B COQ DE LA MAISON "
        val event = scrapeOne(cover("thur 12 NOVEMBER 7PM", title = "VAKUUM MAGAZINE", descr = vakuum))

        strippedArtists(event).map { canonicalArtistName(it.name) } shouldContainExactly
            listOf("Olafur Mowa", "Softmatter", "Bleac", "Amelie Kahl", "Maria Magdalena", "Mappine", "Coq De LA Maison")
        event.description.shouldBeNull()
    }

    @Test
    fun `any spelling of the label comes off, on its own line too, and a name that only opens with it stays`() {
        lineup("Line-Up: ANA", "lineup : BEN") shouldContainExactly listOf("ANA", "BEN")
        lineup("LINE UP:", "ANA, BEN") shouldContainExactly listOf("ANA", "BEN")
        lineup("LINE UP SOUNDSYSTEM", "ANA (PERFORMANCE) GROUP") shouldContainExactly listOf("LINE UP SOUNDSYSTEM", "ANA (PERFORMANCE) GROUP")
    }

    @Test
    fun `a dashed line-up label comes off and a presented party series bills nobody (event 22310)`() {
        val clock = Clock.fixed(Instant.parse("2026-12-31T10:00:00Z"), BERLIN)
        val page = StudioIiiiOverviewPageScraper(clock).scrape(fixtureDocument("studioiiii/studioiiii-overview-2026-12-31.html", baseUrl), baseUrl)

        page.single { it.title.startsWith("TOY TONICS ART JAM") }.artists.map { it.name } shouldContainExactly listOf("KAPOTE", "A.TARI")
    }

    @Test
    fun `the label comes off before either dash, and a hyphenated name that opens with it stays`() {
        lineup("LINEUP – ANA", "Line-Up - BEN") shouldContainExactly listOf("ANA", "BEN")
        lineup("LINEUP -", "ANA, BEN") shouldContainExactly listOf("ANA", "BEN")
        lineup("LINEUP-KOLLEKTIV") shouldContainExactly listOf("LINEUP-KOLLEKTIV")
    }

    @Test
    fun `a presented series ends at the next comma or line, and a name that only opens with presents stays`() {
        lineup("ANA, CREW PRESENTS NIGHT & DAY, BEN", "Crew presents Night", "CARA") shouldContainExactly listOf("ANA", "BEN", "CARA")
        lineup("PRESENTS SOUNDSYSTEM") shouldContainExactly listOf("PRESENTS SOUNDSYSTEM")
    }

    @Test
    fun `prose before the djs bills nobody, a room label bills the acts after it, and a live tail is a live set`() {
        val line =
            "FAMILY, FRIENDS, FREAKS AND FANS - COME ALONG AND CELEBRATE OUR BIRTHDAY WITH US AND DJS CHICO BLANCO, PERRA INMUNDA, " +
                "DJ KILLING, CLUB LIZZY (LIVE) &amp; TOK TOK VS. SOFFY O. CLUBROOM: PENCASONICS"
        val event = scrapeOne(cover("SAT 14 NOVEMBER 10PM", title = "STUDIO 1111<br>BIRTHDAY SMASH", descr = line))

        event.artists.map { Triple(it.name, it.role, it.stage) } shouldContainExactly
            listOf(
                Triple("CHICO BLANCO", ArtistRole.DJ, null),
                Triple("PERRA INMUNDA", ArtistRole.DJ, null),
                Triple("DJ KILLING", ArtistRole.DJ, null),
                Triple("CLUB LIZZY", ArtistRole.LIVE, null),
                Triple("TOK TOK VS. SOFFY O.", ArtistRole.DJ, null),
                Triple("PENCASONICS", ArtistRole.DJ, "Clubroom")
            )
        event.eventType shouldBe "PARTY"
    }

    @Test
    fun `a djs or with that opens a name or follows a separator stays part of the act`() {
        lineup("DJS FROM MARS", "ANA, BEN, CARL, DJS FROM MARS", "TOK TOK WITH SOFFY O") shouldContainExactly
            listOf("DJS FROM MARS", "ANA", "BEN", "CARL", "TOK TOK WITH SOFFY O")
    }

    @Test
    fun `a room label at the start of a line puts every act after it in that room`() {
        val event = scrapeOne(cover("FRI 23 OCTOBER 9PM", descr = "ANA, BEN<br>CLUBROOM: CARA, DANI (MAINROOM)"))

        event.artists.map { it.name to it.stage } shouldContainExactly
            listOf("ANA" to null, "BEN" to null, "CARA" to "Clubroom", "DANI" to "Mainroom")
    }

    @Test
    fun `the year comes from the weekday across new year`() {
        scrapeOne(cover("FRI 1 JANUARY 11PM")).eventDate shouldBe LocalDate.of(2027, 1, 1)
    }

    @Test
    fun `a range that crosses midnight ends the next day`() {
        val event = scrapeOne(cover("SAT 24 OCT 11-6AM"))

        event.startTime shouldBe LocalTime.of(23, 0)
        event.endDate shouldBe LocalDate.of(2026, 10, 25)
        event.endTime shouldBe LocalTime.of(6, 0)
    }

    @Test
    fun `a cover without a readable date or title is skipped`() {
        scraper.scrape(Jsoup.parse(cover("COMING SOON") + cover("SAT 24 OKTOBER 9PM") + cover("SAT 24 OCT", title = ""), baseUrl), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `a page without cover blocks yields nothing`() {
        scraper.scrape(Jsoup.parse("<html><body><p>Closed</p></body></html>", baseUrl), baseUrl).shouldBeEmpty()
    }

    @Test
    fun `a sentence that introduces the night and its heading bill nobody (event 15299)`() {
        val sentence =
            "FOR THIS EDITION, WE INVITE PROF. DR. HENRICH, ONE OF CHARITÉ’S LEADING EXPERTS IN CHILDBIRTH AND PREGNANCY, TO EXPLORE THE " +
                "SCIENCE OF BIRTH AND HUMAN DEVELOPMENT, WHAT WE INHERIT FROM OUR PARENTS, AND JUST HOW MUCH OF IT WE CAN BLAME ON THEM. " +
                "THE GOOD, THE BAD AND EVERYTHING IN BETWEEN."

        val event = scrapeOne(cover("THUR 26 NOVEMBER 8PM", title = "ARCHIVE ABEL", descr = "BLAME YOUR PARENTS<br>$sentence"))

        event.artists.shouldBeEmpty()
        event.description shouldBe "BLAME YOUR PARENTS\n$sentence"
    }

    @Test
    fun `an act beside a sentence stays billed`() {
        val event = scrapeOne(cover("FRI 23 OCTOBER 9PM", descr = "ANA, BEN<br>WE OPEN THE GARDEN AGAIN UNTIL THE SUN IS BACK<br>CARA"))

        event.artists.map { it.name } shouldContainExactly listOf("ANA", "BEN", "CARA")
    }

    @Test
    fun `a hyphenated DJ-SETS credit bills its names (event 15300)`() {
        val event =
            scrapeOne(
                cover("FRI 27 NOVEMBER 10PM-11AM", descr = "ELECTRONIC HOUSE MUSIC DJ-SETS BY KEV KOKO, DJ EIVISSA, LEONA JACEWSKA & GIULIA GUTTERER, FRÆDO")
            )

        event.artists.map { it.name to it.role } shouldContainExactly
            listOf("KEV KOKO", "DJ EIVISSA", "LEONA JACEWSKA", "GIULIA GUTTERER", "FRÆDO").map { it to ArtistRole.DJ }
    }

    @Test
    fun `a set credit goes on after a line break and stops at the next credit (event 15301)`() {
        val descr =
            "SPECIAL BRAZILIAN NIGHT WITH FILM SCREENING BY TERROR MANDELÃO, PERFORMANCE BY DIANNA JACKSAN MANZAMUSSA, DANCE CLASS WITH " +
                "MALLO SANTO AND DJ-SETS BY SAZE,<br>XD ERICA, BIEU S2, & VV$. VISUALS BY KLEITON BASSI"

        scrapeOne(cover("SAT 28 NOVEMBER 9.30PM", descr = descr)).artists.map { it.name } shouldContainExactly listOf("SAZE", "XD ERICA", "BIEU S2", "VV$")
    }

    @Test
    fun `a film screening's presenter line and its directed-by credit bill nobody and are the description (event 16286)`() {
        val descr = "GMBH PRESENTS „HARD COPY“ FILM SCREENING<br>DIRECTED BY<br>ROSHAN BAYESTEH STARRING LAMIN LEROY GIBBA"
        val event = scrapeOne(cover("THUR 3 DECEMBER 8PM", title = "GMBH BAR NIGHT", descr = descr))

        event.artists.shouldBeEmpty()
        event.description shouldBe "GMBH PRESENTS „HARD COPY“ FILM SCREENING\nDIRECTED BY ROSHAN BAYESTEH STARRING LAMIN LEROY GIBBA"
    }

    @Test
    fun `a credit broken after by keeps its acts`() {
        credited("WITH DJ SETS BY", "ANA, BEN").artists.map { it.name } shouldContainExactly listOf("ANA", "BEN")
        credited("CURATED BY", "ANA").artists.shouldBeEmpty()
    }

    @Test
    fun `a segment label, a special act, an empty line-up label and a nybrid tail bill nobody (event 15730)`() {
        val descr = "JINGLE DANCE: SEBI &amp; SPECIAL ACT<br>LINEUP:<br>NYENNEA (NYBRID)<br>PORSCHELANE (HYBRID)<br>BABYNYMPH (HYBRID)<br>PLAYBEYBUNNY"
        val event = scrapeOne(cover("FRI 18 DECEMBER 10PM", title = "STUDIO CHRISTMAS PARTY", descr = descr))

        strippedArtists(event).map { canonicalArtistName(it.name) } shouldContainExactly
            listOf("Sebi", "Nyennea", "Porschelane", "Babynymph", "Playbeybunny")
        event.description.shouldBeNull()
    }

    @Test
    fun `a label of four words or a room label is no segment label, and a segment's hours bill nobody`() {
        lineup("ONE TWO THREE FOUR: ANA") shouldContainExactly listOf("ONE TWO THREE FOUR: ANA")
        lineup("SPECIAL GUESTS: ANA", "BEN") shouldContainExactly listOf("ANA", "BEN")
        lineup("POP UP: 7-10PM", "CLUB NIGHT: 10PM - LATE", "LINE UP:OLI XL, MRWIZE") shouldContainExactly listOf("OLI XL", "MRWIZE")
        scrapeOne(cover("FRI 23 OCTOBER 9PM", descr = "ANA<br>CLUBROOM: BEN")).artists.map { it.name to it.stage } shouldContainExactly
            listOf("ANA" to null, "BEN" to "Clubroom")
    }
}
