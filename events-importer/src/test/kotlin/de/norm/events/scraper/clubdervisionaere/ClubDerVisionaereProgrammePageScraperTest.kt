package de.norm.events.scraper.clubdervisionaere

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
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
import java.time.ZoneOffset

/**
 * Three snapshots of the same page are used, because the programme is seasonal and each
 * half of the year exercises different rooms:
 * - **summer** (`clubdervisionaere-programm.html`) — the open-air club (`.cdvRed`) plus
 *   Sonnenraum nights, including the shared-date block whose date cell is empty;
 * - **winter** (`clubdervisionaere-programm-winter.html`) — the boat (`.hoppetosseYellow`)
 *   plus Sonnenraum, with dates that roll over into the next year;
 * - **December 2026** (`clubdervisionaere-programm-2026-12-13.html`) — the boat and Sonnenraum
 *   again, with lineups pasted from Resident Advisor (#6439).
 *
 * Each fixture is read with a clock pinned before its earliest date so the year inferred
 * from the year-less `Wd. D.M.` cells stays deterministic.
 */
class ClubDerVisionaereProgrammePageScraperTest {
    private val sourceUrl = "https://clubdervisionaere.com/programm/"

    // Pinned before the summer snapshot's earliest date (31.7.) …
    private val summerScraper =
        ClubDerVisionaereProgrammePageScraper(Clock.fixed(Instant.parse("2026-07-25T10:00:00Z"), ZoneOffset.UTC))

    // … and before the winter snapshot's earliest date (12.1.), in the *previous* year, so the
    // winter fixture also covers the year rollover the weekday-based inference has to get right.
    private val winterScraper =
        ClubDerVisionaereProgrammePageScraper(Clock.fixed(Instant.parse("2025-12-20T10:00:00Z"), ZoneOffset.UTC))

    private fun summer(room: ClubDerVisionaereRoom) =
        summerScraper.scrape(fixtureDocument("clubdervisionaere/clubdervisionaere-programm.html", sourceUrl), sourceUrl, room)

    private fun winter(room: ClubDerVisionaereRoom) =
        winterScraper.scrape(fixtureDocument("clubdervisionaere/clubdervisionaere-programm-winter.html", sourceUrl), sourceUrl, room)

    // Pinned before the December snapshot's earliest date (12.12.).
    private val decemberScraper =
        ClubDerVisionaereProgrammePageScraper(Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC))

    private fun december(room: ClubDerVisionaereRoom) =
        decemberScraper.scrape(fixtureDocument("clubdervisionaere/clubdervisionaere-programm-2026-12-13.html", sourceUrl), sourceUrl, room)

    private fun synthetic(html: String) = summerScraper.scrape(Jsoup.parse(html.trimIndent(), sourceUrl), sourceUrl, ClubDerVisionaereRoom.CLUB)

    private val clubEvents by lazy { summer(ClubDerVisionaereRoom.CLUB) }
    private val sonnenraumEvents by lazy { summer(ClubDerVisionaereRoom.SONNENRAUM) }

    @Test
    fun `tags the club and the boat Techno, House and only the Sonnenraum's jazz nights Jazz`() {
        clubEvents.map { it.genre }.distinct() shouldBe listOf("Techno, House")
        winter(ClubDerVisionaereRoom.MS_HOPPETOSSE).map { it.genre }.distinct() shouldBe listOf("Techno, House")
        sonnenraumEvents.filter { it.title.contains("Earkestra", ignoreCase = true) }.map { it.genre }.distinct() shouldBe listOf("Jazz")
        sonnenraumEvents.filterNot { Regex("""(?i)\b(?:earkestra|jazz)\b""").containsMatchIn(it.title) }.map { it.genre }.distinct() shouldBe
            listOf(null)
    }

    @Test
    fun `gives a Sonnenraum DJ night no genre (event 20722)`() {
        ClubDerVisionaereRoom.SONNENRAUM.genreFor("New Years Day Afterhour") shouldBe null
        ClubDerVisionaereRoom.SONNENRAUM.genreFor("The Omniversal Earkestra") shouldBe "Jazz"
        ClubDerVisionaereRoom.CLUB.genreFor("New Years Day Afterhour") shouldBe "Techno, House"
    }

    @Test
    fun `splits the one listing into its three rooms by title colour class`() {
        // The summer page carries 20 blocks: 17 club nights and 3 in the Sonnenraum. The boat
        // is the winter location, so it legitimately contributes nothing to a summer import.
        clubEvents shouldHaveSize 17
        sonnenraumEvents shouldHaveSize 3
        summer(ClubDerVisionaereRoom.MS_HOPPETOSSE).shouldBeEmpty()
    }

    @Test
    fun `extracts all fields of a representative club night`() {
        val event = clubEvents.first { it.sourceId == "club_der_visionaere:41724" }

        event.title shouldBe "Wordless"
        // "Fr. 31.7." with no year → 2026 (31 July falls on a Friday nearest the pinned clock).
        event.eventDate shouldBe LocalDate.of(2026, 7, 31)
        // Every listing on this page is a club night; the venue publishes no category.
        event.eventType shouldBe EventType.PARTY.name
        // No per-event pages — the programme page is every event's source URL.
        event.sourceUrl shouldBe sourceUrl
        // The WordPress post id is the stable identity; the room decides the prefix.
        event.sourceId shouldBe "club_der_visionaere:41724"
        // The page publishes none of these: no times, prices, tickets, images or genre.
        event.startTime.shouldBeNull()
        event.doorsTime.shouldBeNull()
        event.imageUrl.shouldBeNull()
        event.ticketUrl.shouldBeNull()
        event.pricePresale.shouldBeNull()

        // "Main:" / "Chill Floor:" headings become the stage of the acts below them; the
        // "live" marker on Lobanov K. bills them as a performer rather than a DJ, and the
        // "// More TBA" placeholder is dropped.
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist(name = "Olya Smok", role = ArtistRole.DJ, stage = "Main"),
                ScrapedArtist(name = "Serenne", role = ArtistRole.DJ, stage = "Main"),
                ScrapedArtist(name = "Timur Basha", role = ArtistRole.DJ, stage = "Main"),
                ScrapedArtist(name = "Yone-Ko", role = ArtistRole.DJ, stage = "Main"),
                ScrapedArtist(name = "Lobanov K.", role = ArtistRole.LIVE, stage = "Chill Floor"),
                ScrapedArtist(name = "Masayuki Tomita", role = ArtistRole.DJ, stage = "Chill Floor")
            )
    }

    @Test
    fun `splits co-billed and back-to-back slots but never at a bracketed member list`() {
        val discoSour = clubEvents.first { it.sourceId == "club_der_visionaere:41775" }
        // "// Yapacc & Pakkadej LIVE" → two live acts; "Los Refrescos (…)" is one act whose bracket names its
        // members, and the "(3)" Resident Advisor disambiguator comes off.
        discoSour.artistNames() shouldContainExactly
            listOf(
                "James Dean Brown",
                "Yapacc",
                "Pakkadej",
                "Los Refrescos",
                "Tau Car",
                "Chica Paula",
                "himeee",
                "Push EBP",
                "Ponura",
                "Dimitrios"
            )

        // "// XDB b2b Onirik" → two DJs; "// Ctrl+Opt & Gwenan" splits at the conjunction
        // only, leaving the "+" inside Ctrl+Opt's own name intact. "Gwenan (Phase Space Live)" is
        // the same Gwenan, so the later billing is dropped.
        val offTheGrid = clubEvents.first { it.sourceId == "club_der_visionaere:41777" }
        offTheGrid.artistNames() shouldContainExactly
            listOf(
                "David Hornung",
                "Gwenan",
                "Karine",
                "Shakolin",
                "Lola Haro",
                "XDB",
                "Onirik",
                "Ctrl+Opt"
            )
        // Onirik plays with XDB; the `&` of Ctrl+Opt and Gwenan joins no pair (#5753).
        offTheGrid.artists.filter { it.b2bWithPrevious }.map { it.name } shouldContainExactly listOf("Onirik")
    }

    @Test
    fun `bills a live-band section as live and drops an act repeated in a later section`() {
        val event = clubEvents.first { it.sourceId == "club_der_visionaere:41800" }

        event.title shouldBe "Remain In Love"
        // "Live Band featuring:" bills its acts as performers, "DJ Sets:" as DJs. Mike Shannon
        // and The Mole appear in both sections — a second entry would collide on the
        // event_artist (event_id, artist_id) unique constraint, so the first billing wins.
        event.artists shouldContainExactly
            listOf(
                ScrapedArtist(name = "Baby Vulture", role = ArtistRole.LIVE),
                ScrapedArtist(name = "Deadbeat", role = ArtistRole.LIVE),
                ScrapedArtist(name = "Hreno", role = ArtistRole.LIVE),
                ScrapedArtist(name = "Mike Shannon", role = ArtistRole.LIVE),
                ScrapedArtist(name = "The Mole", role = ArtistRole.LIVE),
                ScrapedArtist(name = "Tom Trago", role = ArtistRole.LIVE),
                ScrapedArtist(name = "Joli B", role = ArtistRole.LIVE),
                ScrapedArtist(name = "Jonas “Stackhouse” Robinson", role = ArtistRole.DJ),
                ScrapedArtist(name = "Alex", role = ArtistRole.DJ),
                ScrapedArtist(name = "Laetitia Katapult", role = ArtistRole.DJ)
            )
    }

    @Test
    fun `a block with an empty date cell inherits the date of the block above it`() {
        // The Monday Earkestra night shares 3 August with the club's "Dunkle Dummies", so the
        // theme prints the date only on the first of the two and leaves this cell empty.
        val shared = sonnenraumEvents.first { it.sourceId == "sonnenraum:41733" }
        shared.eventDate shouldBe LocalDate.of(2026, 8, 3)
        clubEvents.first { it.sourceId == "club_der_visionaere:41784" }.eventDate shouldBe LocalDate.of(2026, 8, 3)

        // The following week's Earkestra has a date cell of its own and is unaffected.
        sonnenraumEvents.first { it.sourceId == "sonnenraum:41794" }.eventDate shouldBe LocalDate.of(2026, 8, 10)
    }

    @Test
    fun `keeps a live act with its set start but drops the unbooked guest-DJ slot`() {
        val event = sonnenraumEvents.first { it.sourceId == "sonnenraum:41733" }

        // "// The Omniversal Earkestra LIVE from 21:00" → the band, billed live, its set from 21:00
        // on Monday 3 August (#2002). "// Guest DJs from 23:00" names no act at all. The earlier of
        // the two slot times stands in for the night's start, which the listing states no other way (#1687).
        event.artists shouldContainExactly
            listOf(ScrapedArtist(name = "The Omniversal Earkestra", role = ArtistRole.LIVE, setStart = Instant.parse("2026-08-03T19:00:00Z")))
        event.startTime shouldBe LocalTime.of(21, 0)
    }

    @Test
    fun `moves a set before six in the morning to the next day`() {
        val html =
            """
            <div id="programmC"><div id="post-1">
              <div class="headerTxt">Sa. 3.10.</div>
              <div class="programmCContentBox">
                <p class="headerTxt cdvRed">Late</p>
                <p>// Early Act from 23:00</p>
                <p>// Late Act from 2:00</p>
              </div>
            </div></div>
            """.trimIndent()
        val night = summerScraper.scrape(Jsoup.parse(html, sourceUrl), sourceUrl, ClubDerVisionaereRoom.CLUB).single()

        night.artists.map { it.setStart } shouldBe
            listOf(Instant.parse("2026-10-03T21:00:00Z"), Instant.parse("2026-10-04T00:00:00Z"))
    }

    @Test
    fun `parses the winter programme into the boat and the Sonnenraum, rolling the year over`() {
        val boatEvents = winter(ClubDerVisionaereRoom.MS_HOPPETOSSE)
        val winterSonnenraum = winter(ClubDerVisionaereRoom.SONNENRAUM)

        boatEvents shouldHaveSize 4
        winterSonnenraum shouldHaveSize 4
        // The open-air club is closed in winter — no `.cdvRed` night on this snapshot.
        winter(ClubDerVisionaereRoom.CLUB).shouldBeEmpty()

        val chezDoc = boatEvents.first()
        chezDoc.title shouldBe "Chez Doc"
        chezDoc.sourceId shouldBe "ms_hoppetosse:7138"
        // "Fr. 16.1." read from a December clock → January of the following year.
        chezDoc.eventDate shouldBe LocalDate.of(2026, 1, 16)
        chezDoc.artistNames() shouldContainExactly listOf("Massone", "Perro Jimbo", "Tsuruta", "VIKk", "Walrus")

        // The furthest-out night rolls over the year and into February.
        winterSonnenraum.last().eventDate shouldBe LocalDate.of(2026, 2, 28)
        // A lineup that is nothing but "// TBA" yields no artists rather than a placeholder one.
        winterSonnenraum.first { it.sourceId == "sonnenraum:41418" }.artists.shouldBeEmpty()
    }

    @Test
    fun `reads all eight December blocks into six boat and two Sonnenraum nights`() {
        val boat = december(ClubDerVisionaereRoom.MS_HOPPETOSSE)

        boat.map { it.sourceId to it.eventDate } shouldContainExactly
            listOf(
                "ms_hoppetosse:7255" to LocalDate.of(2026, 12, 12),
                "ms_hoppetosse:7258" to LocalDate.of(2026, 12, 13),
                "ms_hoppetosse:7259" to LocalDate.of(2026, 12, 18),
                "ms_hoppetosse:7257" to LocalDate.of(2026, 12, 19),
                "ms_hoppetosse:7260" to LocalDate.of(2026, 12, 24),
                "ms_hoppetosse:7261" to LocalDate.of(2026, 12, 31)
            )
        december(ClubDerVisionaereRoom.SONNENRAUM).map { it.sourceId to it.eventDate } shouldContainExactly
            listOf("sonnenraum:41945" to LocalDate.of(2026, 12, 14), "sonnenraum:41946" to LocalDate.of(2026, 12, 21))
        december(ClubDerVisionaereRoom.CLUB).shouldBeEmpty()
    }

    @Test
    fun `reads a lineup pasted from Resident Advisor below the content box, and nothing of the next block`() {
        val boat = december(ClubDerVisionaereRoom.MS_HOPPETOSSE)

        // The RA wrapper `<div><div><span>` holds every paragraph of this lineup, none sits
        // directly in the content box. "ROOM 1:" is bare text in the span, so no floor is read,
        // and "// + SECRET GUEST" names no act.
        boat.first { it.sourceId == "ms_hoppetosse:7258" }.artistNames() shouldContainExactly
            listOf(
                "Alva Noto",
                "ASIA",
                "Detroit In Effect",
                "DJ Fart in the Club",
                "DJ Stingray 313",
                "Dream Sequence",
                "Helena Hauff",
                "PLO Man",
                "Bell Towers",
                "Benji DF",
                "FFAN",
                "Luca Averna",
                "Richii",
                "Sound Metaphors Djs",
                "Yuzo Iwata"
            )
        boat.first { it.sourceId == "ms_hoppetosse:7259" }.artistNames() shouldContainExactly
            listOf("Vera", "Manfredas", "Adi", "Felipe Valenzuela", "Baldo")
    }

    @Test
    fun `reads a block nested in another as its own night, each with only its own lineup`() {
        val nights =
            synthetic(
                """
                <div id="programmC"><div id="post-1">
                  <div class="headerTxt">Fr. 2.10.</div>
                  <div class="programmCContentBox">
                    <p class="headerTxt cdvRed">Outer</p>
                    <div><span><p>// Outer Act</p></span>
                    <div id="post-2">
                      <div class="headerTxt">Sa. 3.10.</div>
                      <div class="programmCContentBox">
                        <p class="headerTxt cdvRed">Inner</p>
                        <p>// Inner Act</p>
                      </div>
                    </div></div>
                  </div>
                </div></div>
                """
            )

        nights.map { Triple(it.sourceId, it.eventDate, it.artistNames()) } shouldContainExactly
            listOf(
                Triple("club_der_visionaere:1", LocalDate.of(2026, 10, 2), listOf("Outer Act")),
                Triple("club_der_visionaere:2", LocalDate.of(2026, 10, 3), listOf("Inner Act"))
            )
    }

    @Test
    fun `reads a post id that appears twice once, the first time`() {
        val nights =
            synthetic(
                """
                <div id="programmC">
                  <div id="post-1"><div class="headerTxt">Fr. 2.10.</div>
                    <div class="programmCContentBox"><p class="headerTxt cdvRed">First</p><p>// First Act</p></div></div>
                  <div id="post-1"><div class="headerTxt">Fr. 2.10.</div>
                    <div class="programmCContentBox"><p class="headerTxt cdvRed">Copy</p><p>// Copy Act</p></div></div>
                </div>
                """
            )

        nights.map { it.title to it.artistNames() } shouldContainExactly listOf("First" to listOf("First Act"))
    }

    @Test
    fun `keeps a night whose block carries a title and no lineup`() {
        val night =
            synthetic(
                """
                <div id="programmC"><div id="post-1"><div class="headerTxt">Fr. 2.10.</div>
                  <div class="programmCContentBox"><p class="headerTxt cdvRed">Closing</p></div></div></div>
                """
            ).single()

        night.title shouldBe "Closing"
        night.artists.shouldBeEmpty()
    }

    @Test
    fun `returns no events for a page without the programme column`() {
        val emptyDoc = Jsoup.parse("<html><body><p>Baustelle</p></body></html>", sourceUrl)
        ClubDerVisionaereRoom.entries.forEach { room ->
            summerScraper.scrape(emptyDoc, sourceUrl, room).shouldBeEmpty()
        }
    }

    private fun ScrapedEvent.artistNames(): List<String> = artists.map { it.name }

    @Test
    fun `ends a party of several days at the date and time that close its title`() {
        val url = "https://hoppetosse.berlin/program/"
        val event =
            decemberScraper
                .scrape(fixtureDocument("clubdervisionaere/hoppetosse-program-nye-2026.html", url), url, ClubDerVisionaereRoom.MS_HOPPETOSSE)
                .single()

        event.title shouldBe "Wer kommt der kommt … (NYE 1AM – 3RD JAN 12AM)"
        event.sourceId shouldBe "ms_hoppetosse:7261"
        event.eventDate shouldBe LocalDate.of(2026, 12, 31)
        event.endDate shouldBe LocalDate.of(2027, 1, 3)
        event.endTime shouldBe LocalTime.MIDNIGHT
    }

    @Test
    fun `keeps the act billed with a bar between its two words (#7978)`() {
        december(ClubDerVisionaereRoom.MS_HOPPETOSSE).first { it.sourceId == "ms_hoppetosse:7261" }.artistNames() shouldContain "Click | Click"
    }

    @Test
    fun `reads an end only from a date and a 12-hour clock that close the title`() {
        fun endOf(title: String) =
            synthetic(
                """
                <div id="programmC"><div id="post-1"><div class="headerTxt">Fr. 31.7.</div>
                <div class="programmCContentBox"><p class="headerTxt cdvRed">$title</p></div></div></div>
                """
            ).single().let { it.endDate to it.endTime }

        endOf("Weekender – 2nd August 10:30pm") shouldBe (LocalDate.of(2026, 8, 2) to LocalTime.of(22, 30))
        listOf("Wordless", "Night – 3 Rooms 12AM", "Night – 32ND AUG 9AM", "Night – 3RD AUG", "Night – 3RD DEC 9AM", "3RD AUG 9AM").forEach { title ->
            withClue(title) { endOf(title) shouldBe (null to null) }
        }
    }
}
