package de.norm.events.scraper.urbanspree

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.buildArtistsForEventType
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

/** Unit tests for the title/category mapping shared by the two Urban Spree scrapers. */
class UrbanSpreeFieldMappingTest {
    // --- splitUrbanSpreeBilling ---

    @Test
    fun `isUrbanSpreeWorkshop drops the Workshops category and a title that opens with Workshop`() {
        isUrbanSpreeWorkshop("Workshops", "Risograph Basics") shouldBe true
        isUrbanSpreeWorkshop("Events", "WORKSHOP by Key Clef - Mental Continuum") shouldBe true
        isUrbanSpreeWorkshop("Concerts", "The Workshop Band") shouldBe false
        isUrbanSpreeWorkshop(null, "Workshoppe") shouldBe false
    }

    @Test
    fun `splitUrbanSpreeBilling peels a piped support-billing note off the headline`() {
        val (headline, note) = splitUrbanSpreeBilling("WISBORG Phantomschmerz Tour - BERLIN | Special Guest: The Fright")

        headline shouldBe "WISBORG Phantomschmerz Tour - BERLIN"
        note shouldBe "| Special Guest: The Fright"
    }

    @Test
    fun `splitUrbanSpreeBilling accepts the other support markers and separators`() {
        splitUrbanSpreeBilling("Band X - Support: Opener Act").first shouldBe "Band X"
        splitUrbanSpreeBilling("Band X | Supports: A + B").second shouldBe "| Supports: A + B"
        splitUrbanSpreeBilling("Band X Opener: Someone").first shouldBe "Band X"
    }

    @Test
    fun `splitUrbanSpreeBilling leaves a piped venue tail to the tail stripper`() {
        // No colon after a support marker, so this is not a billing note.
        val (headline, note) = splitUrbanSpreeBilling("JUD | Urban Spree Berlin")

        headline shouldBe "JUD | Urban Spree Berlin"
        note.shouldBeNull()
    }

    @Test
    fun `splitUrbanSpreeBilling keeps a title that is nothing but a billing note`() {
        val (headline, note) = splitUrbanSpreeBilling("Special Guest: The Fright")

        headline shouldBe "Special Guest: The Fright"
        note.shouldBeNull()
    }

    // --- cleanUrbanSpreeTitle ---

    @Test
    fun `cleanUrbanSpreeTitle strips chained venue and city tails`() {
        cleanUrbanSpreeTitle("Coilguns - Berlin - Urban Spree") shouldBe "Coilguns"
        cleanUrbanSpreeTitle("TWIN NOIR + HINFORT - URBAN SPREE, BERLIN") shouldBe "TWIN NOIR + HINFORT"
        cleanUrbanSpreeTitle("JUD | Urban Spree Berlin") shouldBe "JUD"
        cleanUrbanSpreeTitle("MAYFLOWER MADAME + BLKE - Berlin Show @Urban Spree") shouldBe "MAYFLOWER MADAME + BLKE"
        cleanUrbanSpreeTitle("New Candys (IT Fuzz Club) live at Urban Spree Berlin") shouldBe "New Candys (IT Fuzz Club)"
        cleanUrbanSpreeTitle("LES SHIRLEY - BERLIN, 15.09.2026") shouldBe "LES SHIRLEY"
        cleanUrbanSpreeTitle("GIRLWOMAN Urban Spree, Berlin") shouldBe "GIRLWOMAN"
    }

    // #3214 — a bullet opens the venue tail too, and the guest slot before it bills nobody.
    @Test
    fun `a bullet venue tail goes and its guest slot bills nobody`() {
        val title = cleanUrbanSpreeTitle("UNS + GÄSTE BERLIN • URBAN SPREE")
        title shouldBe "UNS + GÄSTE BERLIN"
        buildArtistsForEventType(title, subtitle = null, eventType = EventType.CONCERT.name).map { it.name } shouldBe listOf("UNS")
        cleanUrbanSpreeTitle("Coilguns • Berlin • Urban Spree") shouldBe "Coilguns"
    }

    @Test
    fun `a bullet co-bill keeps both acts`() {
        // A place must follow the bullet, so the co-bill of #1818 is no tail.
        val title = cleanUrbanSpreeTitle("New Candys (IT, Fuzz Club) • BLKE (DE, Tonzonen)")
        title shouldBe "New Candys (IT, Fuzz Club) • BLKE (DE, Tonzonen)"
        buildArtistsForEventType(title, subtitle = null, eventType = EventType.CONCERT.name).map { it.name } shouldBe listOf("New Candys", "BLKE")
    }

    @Test
    fun `cleanUrbanSpreeTitle keeps an act whose own name ends in a place word`() {
        // Only a delimiter opens a tail, so the band survives — with or without a venue tail.
        cleanUrbanSpreeTitle("Isolation Berlin") shouldBe "Isolation Berlin"
        cleanUrbanSpreeTitle("Isolation Berlin | Urban Spree Berlin") shouldBe "Isolation Berlin"
    }

    @Test
    fun `cleanUrbanSpreeTitle strips the leading status marker`() {
        cleanUrbanSpreeTitle("CANCELLED - SOM - Berlin - Urban Spree") shouldBe "SOM"
    }

    @Test
    fun `cleanUrbanSpreeTitle leaves an undecorated title alone`() {
        cleanUrbanSpreeTitle("FLUXO INVITES EBONY") shouldBe "FLUXO INVITES EBONY"
        cleanUrbanSpreeTitle("THIS ETERNAL DECAY ( Dark Wave IT) + NIGHT NAIL (Dark Wave US/DE)") shouldBe
            "THIS ETERNAL DECAY ( Dark Wave IT) + NIGHT NAIL (Dark Wave US/DE)"
    }

    // --- urbanSpreeActName (#3704) ---

    @Test
    fun `urbanSpreeActName cuts a show name after a dash`() {
        urbanSpreeActName("Winona Riders - El Sueño de Dominar el Planeta se Renueva") shouldBe "Winona Riders"
    }

    @Test
    fun `urbanSpreeActName cuts a Live Berlin tail`() {
        urbanSpreeActName("DIAMONDSONYMYDICK LIVE BERLIN") shouldBe "DIAMONDSONYMYDICK"
        urbanSpreeActName("Band X Live in Berlin") shouldBe "Band X"
    }

    @Test
    fun `urbanSpreeActName keeps an act that only looks like a show billing`() {
        // A shouted head, a short tail, a lowercase word over three letters, a place in the name, or nothing before the tail.
        urbanSpreeActName("DZ - DEATHRAY") shouldBe "DZ - DEATHRAY"
        urbanSpreeActName("Sinem - Hatun") shouldBe "Sinem - Hatun"
        urbanSpreeActName("Winona Riders - El Sueño with the Planeta") shouldBe "Winona Riders - El Sueño with the Planeta"
        urbanSpreeActName("Isolation Berlin") shouldBe "Isolation Berlin"
        urbanSpreeActName("Live Berlin") shouldBe "Live Berlin"
    }

    @Test
    fun `urbanSpreeActName cuts a quoted record's Releaseshow`() {
        urbanSpreeActName("Friberty “Friberty I”-Releaseshow") shouldBe "Friberty"
        urbanSpreeActName("FRIBERTY “FRIBERTY I”-Releaseshow") shouldBe "FRIBERTY"
    }

    @Test
    fun `urbanSpreeActName keeps a quoted word that opens no Releaseshow`() {
        urbanSpreeActName("Lee “Scratch” Perry") shouldBe "Lee “Scratch” Perry"
        urbanSpreeActName("Friberty") shouldBe "Friberty"
    }

    @Test
    fun `urbanSpreeActName cuts a release occasion after a dash (#6626)`() {
        urbanSpreeActName("PRIMATERRA - Album Release Celebration") shouldBe "PRIMATERRA"
        urbanSpreeActName("Band X – Record Release Party") shouldBe "Band X"
        urbanSpreeActName("BAND X - EP-Release") shouldBe "BAND X"
        urbanSpreeActName("BAND X - Release Party") shouldBe "BAND X"
    }

    @Test
    fun `urbanSpreeActName keeps a Release that is no occasion`() {
        // No record word and no Party after Release, or no dash before the occasion.
        urbanSpreeActName("DZ - RELEASE") shouldBe "DZ - RELEASE"
        urbanSpreeActName("Release - Album Release Celebration") shouldBe "Release"
        urbanSpreeActName("Album Release Celebration") shouldBe "Album Release Celebration"
    }

    // --- urbanSpreeStatus ---

    @Test
    fun `a SOLD OUT lead marks the show sold out and leaves the act`() {
        // Production stored `Sold Out - Otha` as the act, on sale (#1841).
        cleanUrbanSpreeTitle("SOLD OUT - Otha") shouldBe "Otha"
        urbanSpreeSoldOut("SOLD OUT - Otha") shouldBe true
        urbanSpreeStatus("SOLD OUT - Otha") shouldBe EventStatus.SCHEDULED.name
        urbanSpreeSoldOut("CANCELLED - SOM") shouldBe false
        urbanSpreeSoldOut("Otha") shouldBe false
    }

    @Test
    fun `urbanSpreeStatus reads the leading status marker`() {
        urbanSpreeStatus("CANCELLED - SOM - Berlin - Urban Spree") shouldBe EventStatus.CANCELLED.name
        urbanSpreeStatus("ABGESAGT - Band") shouldBe EventStatus.CANCELLED.name
        urbanSpreeStatus("MÚR - Berlin") shouldBe EventStatus.SCHEDULED.name
    }

    @Test
    fun `urbanSpreeStatus ignores a status word that is not a leading marker`() {
        urbanSpreeStatus("The Cancelled Plans") shouldBe EventStatus.SCHEDULED.name
    }

    // --- normalizeAssetUrl ---

    @Test
    fun `normalizeAssetUrl percent-encodes spaces in a media filename`() {
        normalizeAssetUrl("https://www.urbanspree.com/assets/FLUXO invites EBONY.jpeg") shouldBe
            "https://www.urbanspree.com/assets/FLUXO%20invites%20EBONY.jpeg"
        normalizeAssetUrl("https://www.urbanspree.com/assets/plain.jpg") shouldBe "https://www.urbanspree.com/assets/plain.jpg"
        normalizeAssetUrl(null).shouldBeNull()
        normalizeAssetUrl("  ").shouldBeNull()
    }

    // --- urbanSpreeHeaderStart and urbanSpreeDjSets (#1904) ---

    private val klubnacht =
        "URBAN SPREE KLUBNACHT 25.09.26 21:00 — LATE One night, two spaces. The night starts outside in the Urban Spree " +
            "Garden at 21:00 with Albert Kraft, before moving inside to the Klub from 00:00 with Key Clef and Daraio. " +
            "GARDEN — 21:00 → 00:30 Albert Kraft — DJ set KLUB — FROM 00:00 Key Clef — DJ set Daraio — DJ set " +
            "ALBERT KRAFT Berlin-based DJ and producer"

    @Test
    fun `urbanSpreeHeaderStart reads the opening stamp for the night's own date`() {
        urbanSpreeHeaderStart(klubnacht, LocalDate.of(2026, 9, 25)) shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `urbanSpreeHeaderStart ignores a stamp for another date`() {
        urbanSpreeHeaderStart(klubnacht, LocalDate.of(2026, 9, 26)).shouldBeNull()
    }

    @Test
    fun `urbanSpreeHeaderStart finds nothing in prose without a stamp`() {
        urbanSpreeHeaderStart("Doors open at 23:59 — come early!", LocalDate.of(2026, 10, 24)).shouldBeNull()
        urbanSpreeHeaderStart(null, LocalDate.of(2026, 10, 24)).shouldBeNull()
    }

    // --- urbanSpreeDoorsAndStart (#2787) ---

    private val seven = LocalTime.of(19, 0)
    private val eight = LocalTime.of(20, 0)

    @Test
    fun `urbanSpreeDoorsAndStart reads a clock-first pair whose doors match the hero`() {
        urbanSpreeDoorsAndStart("CLUB 20 TOUR 2026 19.00 Doors 20:00 Start Norwegian rave-pop artist Otha", seven) shouldBe (seven to eight)
    }

    @Test
    fun `urbanSpreeDoorsAndStart reads a label-first pair in English and German`() {
        urbanSpreeDoorsAndStart("Banda Entopica 28.11.2026 - Urban Spree Doors: 20:00 | Start: 21:00 Tickets: soon", eight) shouldBe
            (eight to LocalTime.of(21, 0))
        urbanSpreeDoorsAndStart("Coilguns Einlass: 19:00 Beginn: 20:00", seven) shouldBe (seven to eight)
        urbanSpreeDoorsAndStart("NO CIGAR ┇ 7. November 2026 ┇ Urban Spree ┋ Einlass 19h ┋ Beginn 20h", seven) shouldBe (seven to eight)
        val tribute =
            "Tribute To Nothing 20 yrs. of „How Many Times Did We Live“ Special Guest: Leaves 23.10.2026, Berlin, Urban Spree " +
                "Einlass: 19:00 Beginn: 20:00"
        urbanSpreeDoorsAndStart(tribute, seven) shouldBe (seven to eight)
        urbanSpreeDoorsAndStart("Unpeople Einlass: 19:30 Uhr | Beginn: 20:30 Uhr", LocalTime.of(19, 30)) shouldBe
            (LocalTime.of(19, 30) to LocalTime.of(20, 30))
    }

    @Test
    fun `urbanSpreeDoorsAndStart ignores a pair whose doors differ from the hero`() {
        urbanSpreeDoorsAndStart("Doors: 20:00 | Start: 21:00", seven).shouldBeNull()
        urbanSpreeDoorsAndStart("19.00 Doors 20:00 Start", null).shouldBeNull()
    }

    @Test
    fun `urbanSpreeDoorsAndStart ignores a start that is not after the doors`() {
        urbanSpreeDoorsAndStart("Doors: 23:00 | Start: 00:30", LocalTime.of(23, 0)).shouldBeNull()
        urbanSpreeDoorsAndStart("Doors: 20:00 | Start: 20:00", eight).shouldBeNull()
    }

    @Test
    fun `urbanSpreeDoorsAndStart ignores a doors line without a start`() {
        urbanSpreeDoorsAndStart("Doors: 20H", eight).shouldBeNull()
        urbanSpreeDoorsAndStart("Einlass 19h", seven).shouldBeNull()
        urbanSpreeDoorsAndStart(null, seven).shouldBeNull()
    }

    @Test
    fun `urbanSpreeDoorsAndStart looks only at the description's opening`() {
        val blurb =
            "A long biography of the band that runs on and on about tours and records and labels and festivals. " +
                "It goes on about the albums, the members, the hometown and the van that broke down on the motorway. " +
                "Their last show here: Doors: 20:00 | Start: 21:00"
        urbanSpreeDoorsAndStart(blurb, eight).shouldBeNull()
    }

    @Test
    fun `urbanSpreeDjSets reads each running-order entry once, in order`() {
        urbanSpreeDjSets(klubnacht) shouldContainExactly listOf("Albert Kraft", "Key Clef", "Daraio")
    }

    // #3704 — each DJ heads a bio, and nothing but the closing line separates the shouted names from the prose.
    private val klubnachtWithBios =
        "URBAN SPREE KLUBNACHT One night of deep house and dub textures. ALBERT KRAFT — DJ SET Originally from Mexico and " +
            "raised in Ecuador, Albert Kraft is a DJ and producer drawn to experimental sounds. MARIO MANARA (MNR) — DJ SET " +
            "Mario Manara, also known as MNR, is an Italian DJ with releases on Mojuba Records. ◼︎ 23.10.26 ⏱ 00:00 — LATE " +
            "◼︎ KLUB — from 00:00 Albert Kraft Mario Manara (MNR) 📍 Urban Spree Revaler Str. 99, Berlin"

    @Test
    fun `urbanSpreeDjSets reads the shouted name above each bio, never the bio`() {
        urbanSpreeDjSets(klubnachtWithBios) shouldContainExactly listOf("Albert Kraft", "Mario Manara (MNR)")
    }

    @Test
    fun `urbanSpreeDjSets keeps a shouted name the description spells nowhere else`() {
        urbanSpreeDjSets("A night of dub. KIM — DJ SET Kim plays records.") shouldContainExactly listOf("Kim")
        urbanSpreeDjSets("A night of dub. KYRA — DJ SET A set of records.") shouldContainExactly listOf("KYRA")
    }

    @Test
    fun `urbanSpreeDjSets reads no mixed-case sentence before a DJ set`() {
        urbanSpreeDjSets("A long night. The resident closes it — DJ set until late.").shouldBeEmpty()
    }

    @Test
    fun `urbanSpreeDjSets finds nothing in prose that only mentions a DJ set`() {
        urbanSpreeDjSets("The night closes with a DJ set by the band's drummer.").shouldBeEmpty()
    }

    // --- isUrbanSpreeKlubnacht and urbanSpreeBracketDjs (#3382) ---

    @Test
    fun `isUrbanSpreeKlubnacht matches the word in any case`() {
        isUrbanSpreeKlubnacht("Urban Spree KLUBNACHT 005") shouldBe true
        isUrbanSpreeKlubnacht("Human Tree x Urban Spree Klubnacht") shouldBe true
        isUrbanSpreeKlubnacht("Coilguns - Berlin - Urban Spree") shouldBe false
    }

    @Test
    fun `urbanSpreeBracketDjs splits a Klubnacht bracket on commas and ampersands`() {
        urbanSpreeBracketDjs("Urban Spree KLUBNACHT (Kim, Kyra)") shouldContainExactly listOf("Kim", "Kyra")
        urbanSpreeBracketDjs("Urban Spree Klubnacht (Albert Kraft, Key Clef & Daraio)") shouldContainExactly
            listOf("Albert Kraft", "Key Clef", "Daraio")
        urbanSpreeBracketDjs("Urban Spree KLUBNACHT (Kim)") shouldContainExactly listOf("Kim")
    }

    @Test
    fun `urbanSpreeBracketDjs reads nothing from a title that is no Klubnacht or has no trailing bracket`() {
        urbanSpreeBracketDjs("This Eternal Decay (Dark Wave IT) & Night Nail (Dark wave US/DE)").shouldBeEmpty()
        urbanSpreeBracketDjs("Urban Spree KLUBNACHT 005").shouldBeEmpty()
        urbanSpreeBracketDjs("Urban Spree KLUBNACHT (Kim, Kyra) Part 2").shouldBeEmpty()
    }

    @Test
    fun `urbanSpreeBracketDjs drops a bracket item that names nobody`() {
        urbanSpreeBracketDjs("Urban Spree KLUBNACHT (Kim, TBA)") shouldContainExactly listOf("Kim")
    }

    // --- urbanSpreeFeaturedActs (#2350) ---

    @Test
    fun `urbanSpreeFeaturedActs reads a Featuring sentence's list up to the clause after it`() {
        urbanSpreeFeaturedActs(
            "Human Tree takes over Urban Spree for a special Klubnacht. Featuring Bam Bam’s Boogie, Delta Division and N Ska, " +
                "the programme unfolds as a continuous musical journey."
        ) shouldContainExactly listOf("Bam Bam’s Boogie", "Delta Division", "N Ska")
    }

    @Test
    fun `urbanSpreeFeaturedActs reads a list that ends the sentence`() {
        urbanSpreeFeaturedActs("Featuring Architect and Daniel Myer.") shouldContainExactly listOf("Architect", "Daniel Myer")
    }

    @Test
    fun `urbanSpreeFeaturedActs ignores featuring in the middle of a sentence`() {
        // Alice Gift's biography on the Flame Parade page.
        urbanSpreeFeaturedActs("He played on a compilation featuring artists such as The KVB and Twin Tribes.").shouldBeEmpty()
    }

    @Test
    fun `urbanSpreeFeaturedActs rejects a list with an item that is prose`() {
        urbanSpreeFeaturedActs("Featuring 2 Berlin-based cutting-edge bands, exploring between funk and electro.").shouldBeEmpty()
        urbanSpreeFeaturedActs("Featuring Architect and a rare live set by someone special.").shouldBeEmpty()
        urbanSpreeFeaturedActs(null).shouldBeEmpty()
    }
}
