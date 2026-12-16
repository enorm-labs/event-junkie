package de.norm.events.scraper.privatclub

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Unit tests for [PrivatclubOverviewPageScraper].
 *
 * Uses a static HTML fixture that mirrors the real Privatclub WordPress
 * page structure for deterministic, offline-safe testing.
 */
class PrivatclubOverviewPageScraperTest {
    private val scraper = PrivatclubOverviewPageScraper()
    private val baseUrl = "https://privatclub-berlin.de/"
    private val overviewHtml = "privatclub/privatclub-overview.html"

    @Test
    fun `scrape extracts all events from fixture`() {
        val document = fixtureDocument(overviewHtml, baseUrl)
        val events = scraper.scrape(document, baseUrl)

        events shouldHaveSize 7
    }

    @Nested
    inner class ConcertParsing {
        @Test
        fun `parses concert with full data`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val concert = events.first { it.title == "Sean Rowe" }

            concert.eventDate shouldBe LocalDate.of(2026, 5, 16)
            concert.doorsTime shouldBe LocalTime.of(19, 0)
            concert.startTime shouldBe LocalTime.of(20, 0)
            concert.eventType shouldBe "CONCERT"
            concert.genre shouldBe "Folk, Indie"
            concert.sourceUrl shouldBe "https://privatclub-berlin.de/event/sean-rowe-2/"
            concert.sourceId shouldBe "privatclub:sean-rowe-2"
            concert.ticketUrl shouldBe "https://www.koka36.de/event_site.php?event=170892"
            concert.imageUrl shouldBe "https://privatclub-berlin.de/wp-content/uploads/2025/10/sean-rowe.jpeg"
            concert.soldOut shouldBe false
            concert.status shouldBe "SCHEDULED"
            concert.description shouldContain "American singer-songwriter"
            concert.description shouldContain "five full-length albums"
            concert.description shouldContain "\n\n" // a gap between the paragraphs (event 13939)
        }

        @Test
        fun `parses concert with support act in subtitle`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val concert = events.first { it.title == "Sandra Hesch" }

            concert.subtitle shouldBe "Liebling(s)tour 2026 | Support: Luana"
            concert.eventDate shouldBe LocalDate.of(2026, 5, 28)
            concert.doorsTime shouldBe LocalTime.of(18, 30)
            concert.startTime shouldBe LocalTime.of(19, 30)
            concert.ticketUrl shouldBe "https://www.eventim.de/sandra-hesch-berlin"
            concert.artists shouldContainExactly
                listOf(
                    ScrapedArtist(name = "Sandra Hesch", role = ArtistRole.HEADLINER, titleDerived = true),
                    ScrapedArtist(name = "Luana", role = ArtistRole.SUPPORT)
                )
        }

        @Test
        fun `extracts title as headliner from concert without support line`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val concert = events.first { it.title == "Sean Rowe" }

            // CONCERT type confirms the title is the headliner, even with no "Support:" line
            concert.artists shouldContainExactly listOf(ScrapedArtist(name = "Sean Rowe", role = ArtistRole.HEADLINER, titleDerived = true))
        }
    }

    @Nested
    inner class PartyParsing {
        @Test
        fun `parses party event with genre and complex pricing`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val party = events.first { it.title == "This Charming Man" }

            party.eventDate shouldBe LocalDate.of(2026, 5, 16)
            party.startTime shouldBe LocalTime.of(23, 0)
            party.eventType shouldBe "PARTY"
            party.genre shouldBe "Indie Pop"
            party.subtitle shouldBe "Indie Classics from the Past till Now mit DJ Spencer"
            party.sourceId shouldBe "privatclub:this-charming-man-2-3"
            party.soldOut shouldBe false
            party.status shouldBe "SCHEDULED"
            // An entry-time door stores its lowest tier and names both in the note (#4582)
            party.priceBoxOffice shouldBe BigDecimal("4")
            party.priceNote shouldBe "4€ - ab 24h 6€"
        }

        @Test
        fun `a party bills the DJ its subtitle names after mit`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val party = events.first { it.title == "This Charming Man" }

            party.artists.map { it.name to it.role } shouldBe listOf("DJ Spencer" to ArtistRole.DJ)
        }
    }

    @Nested
    inner class SongSlamParsing {
        /** The card as the venue publishes it, trimmed to the fields the scraper reads. */
        private val songSlamHtml =
            """
            <div class="event_wrapper skewed">
                <a href="https://privatclub-berlin.de/event/songslam-kreuzberg-2/" class="event_header">
                    <div class="typ typdesktop">Singer-Songwriter</div>
                    <span class="datum_part1">Fr. 6.</span> <span class="datum_part2">November</span>
                    <div class="zeile_typ"><div class="event_typ">Songslam</div></div>
                    <span class="titel">Songslam Kreuzberg</span>
                    <span class="untertitel">Der Singer-/ Songwriter*innen-Wettstreit zwischen Schlesi und Görli</span>
                </a>
            </div>
            """.trimIndent()

        @Test
        fun `types the song slam as a concert that names no act`() {
            val event = scraper.scrape(Jsoup.parse(songSlamHtml, baseUrl), baseUrl).single()

            event.eventType shouldBe "CONCERT"
            event.artists.shouldBeEmpty()
        }
    }

    @Nested
    inner class PartyDjsAndContests {
        private fun card(
            type: String,
            title: String,
            content: String = "",
            subtitle: String = ""
        ) = """
            <div class="event_wrapper skewed">
                <a href="https://privatclub-berlin.de/event/x/" class="event_header">
                    <span class="datum_part1">Fr. 19.</span> <span class="datum_part2">Februar</span>
                    <div class="zeile_typ"><div class="event_typ">$type</div></div>
                    <span class="titel">$title</span>
                    <span class="untertitel">$subtitle</span>
                </a>
                <div class="event_detail"><div class="zeile content">$content</div></div>
            </div>
            """.trimIndent()

        @Test
        fun `bills the DJs of a party's DJ paragraph without their brackets`() {
            // Event 12512 and its sister nights.
            val html =
                card(
                    "Party",
                    "Dance Dance Revolution",
                    "<p>Musikwünsche könnt ihr gerne posten oder am Abend persönlich bei den DJs.</p>" +
                        "<p>DJs:<br />\n&#8211; Palme (Factory)<br />\n&#8211; Rebel L (Resident-DJ)</p>"
                )
            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name to it.role } shouldBe listOf("Palme" to ArtistRole.DJ, "Rebel L" to ArtistRole.DJ)
        }

        @Test
        fun `bills nobody at a party with no DJ paragraph`() {
            val event = scraper.scrape(Jsoup.parse(card("Party", "Soul Explosion", "<p>Dj King Dynamite begann 1998.</p>"), baseUrl), baseUrl).single()

            event.artists.shouldBeEmpty()
        }

        @ParameterizedTest
        @CsvSource(
            delimiter = '|',
            value = [
                // Event 10927.
                "Every Day Is Like Sunday? Die Indie-Frühparty am Sonntag mit DJ Spencer vom Karrera Klub! | DJ Spencer | Karrera Klub",
                "DJ King Dynamite | DJ King Dynamite | ''",
                "DJ NADJ | DJ NADJ | ''",
                "die Indieparty mit eavo im Privatclub | eavo | ''",
                "New Wave & Postpunk mit Eavo | Eavo | ''",
                "Disco All Night | '' | ''",
                "Berlins originale Latin Cumbia Party | '' | ''",
                "Ein Abend mit den schönsten Hits der Achtziger und Neunziger | '' | ''"
            ]
        )
        fun `bills the DJ a party's subtitle names, and its collective as the promoter`(
            subtitle: String,
            dj: String,
            promoter: String
        ) {
            val event = scraper.scrape(Jsoup.parse(card("Party", "Every Day Is Like Sunday?", subtitle = subtitle), baseUrl), baseUrl).single()

            event.artists.map { it.name to it.role } shouldBe listOfNotNull(dj.ifEmpty { null }?.let { it to ArtistRole.DJ })
            event.promoters shouldBe listOfNotNull(promoter.ifEmpty { null })
        }

        @Test
        fun `labels every DJ of a shared label, and credits the agency a party is named after (event 15303)`() {
            val html = card("Party", "Karrera Klub", subtitle = "Indie Disko mit den DJs Christian & Spencer")

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name to it.role } shouldBe listOf("DJ Christian" to ArtistRole.DJ, "DJ Spencer" to ArtistRole.DJ)
            event.promoters shouldBe listOf("Karrera Klub")
        }

        @Test
        fun `bills the DJs a party's subtitle names after w-slash (event 18817)`() {
            val html = card("Party", "Yugoslavia Is Calling", subtitle = "w/ Shankee Po & Lekka")

            val event = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

            event.artists.map { it.name to it.role } shouldBe listOf("Shankee Po" to ArtistRole.DJ, "Lekka" to ArtistRole.DJ)
        }

        @Test
        fun `prefers the DJ paragraph over the subtitle`() {
            val html =
                card(
                    "Party",
                    "Dance Dance Revolution",
                    "<p>DJs:<br />\n&#8211; Palme (Factory)</p>",
                    subtitle = "mit DJ Spencer vom Karrera Klub"
                )

            scraper
                .scrape(Jsoup.parse(html, baseUrl), baseUrl)
                .single()
                .artists
                .map { it.name } shouldBe listOf("Palme")
        }

        @Test
        fun `splits the opener the description names off the title's last ampersand (event 16942)`() {
            val prose = "<p>Howe Gelb ist wieder unterwegs! Mit dabei: The DeSoto Caucus als eigenständiger Opening Act.</p>"
            val event = scraper.scrape(Jsoup.parse(card("Konzert", "GIANT SAND &#038; THE DESOTO CAUCUS", prose), baseUrl), baseUrl).single()

            event.artists.map { it.name.lowercase() to it.role } shouldBe
                listOf("giant sand" to ArtistRole.HEADLINER, "the desoto caucus" to ArtistRole.SUPPORT)
            // Without that sentence a `& Die` tail is the backing band.
            scraper
                .scrape(Jsoup.parse(card("Konzert", "Bernd Begemann &amp; Die Befreiung", "<p>Die Befreiung spielt mit.</p>"), baseUrl), baseUrl)
                .single()
                .artists
                .map { it.name } shouldBe listOf("Bernd Begemann & Die Befreiung")
        }

        @Test
        fun `bills no act at an Emergenza contest night`() {
            // Event 12511: the title was billed as the act.
            val event = scraper.scrape(Jsoup.parse(card("Konzert", "EMERGENZA BERLIN"), baseUrl), baseUrl).single()

            event.eventType shouldBe "CONCERT"
            event.artists.shouldBeEmpty()
        }
    }

    @Nested
    inner class SelfPromotingAct {
        /** Event 15068, trimmed to the fields the scraper reads: the band is its own `Örtlicher Veranstalter`. */
        private fun card(
            title: String,
            promoter: String,
            type: String = "Konzert"
        ) = """
            <div class="event_wrapper skewed">
                <a href="https://privatclub-berlin.de/event/mary-and-the-sharks/" class="event_header">
                    <span class="datum_part1">Mo. 8.</span> <span class="datum_part2">März</span>
                    <div class="zeile_typ"><div class="event_typ">$type</div></div>
                    <span class="titel">$title</span>
                </a>
                <div class="event_detail">
                    <div class="zeile content">
                        <p>Eine Band aus Berlin.</p>
                        <div class="veranstaltertext tk-proxima-nova">
                            Örtlicher Veranstalter: $promoter
                        </div>
                    </div>
                </div>
            </div>
            """.trimIndent()

        private fun scrape(html: String) = scraper.scrape(Jsoup.parse(html, baseUrl), baseUrl).single()

        @Test
        fun `bills a band named as its own promoter and credits no promoter`() {
            val event = scrape(card("Mary And The Sharks", "Mary And The Sharks"))

            event.artists shouldContainExactly
                listOf(ScrapedArtist(name = "Mary And The Sharks", role = ArtistRole.HEADLINER, titleDerived = true))
            event.promoters.shouldBeEmpty()
        }

        @Test
        fun `compares the names by slug, so a linked name in other case still matches`() {
            val event = scrape(card("Mary And The Sharks", """<a href="https://example.de/">MARY AND THE SHARKS</a>"""))

            event.promoters.shouldBeEmpty()
        }

        @Test
        fun `keeps a promoter whose name differs from the act`() {
            val event = scrape(card("Mary And The Sharks", "Mojo Mojo Records"))

            event.artists.map { it.name } shouldContainExactly listOf("Mary And The Sharks")
            event.promoters shouldContainExactly listOf("Mojo Mojo Records")
        }

        @Test
        fun `keeps a promoter whose name is only part of the act's`() {
            val event = scrape(card("Mary And The Sharks", "Mary"))

            event.promoters shouldContainExactly listOf("Mary")
        }

        @Test
        fun `keeps the promoter of a party whose title names the night, not an act`() {
            val event = scrape(card("Soul Explosion", "Soul Explosion", type = "Party"))

            event.artists.shouldBeEmpty()
            event.promoters shouldContainExactly listOf("Soul Explosion")
        }
    }

    @Nested
    inner class StatusHandling {
        @Test
        fun `detects sold out status`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val event = events.first { it.title == "Rita Dakota" }

            event.soldOut shouldBe true
            event.status shouldBe "SCHEDULED"
        }

        @Test
        fun `detects rescheduled status`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val event = events.first { it.title == "TELENOVA" }

            event.status shouldBe "POSTPONED"
            event.soldOut shouldBe false
            event.subtitle shouldBe "The Warning Tour"
        }

        @Test
        fun `detects cancelled status`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val event = events.first { it.title == "Velvet Wasted" }

            event.status shouldBe "CANCELLED"
            event.soldOut shouldBe false
        }
    }

    @Nested
    inner class PriceParsing {
        @Test
        fun `parses AK price as box office price`() {
            val document = fixtureDocument(overviewHtml, baseUrl)
            val events = scraper.scrape(document, baseUrl)
            val event = events.first { it.title == "Sandra Hesch" }

            event.priceBoxOffice shouldBe BigDecimal("35")
        }

        @Test
        fun `keeps the lowest of three presale tiers and names every tier in the note`() {
            val event = scraper.scrape(fixtureDocument(overviewHtml, baseUrl), baseUrl).first { it.title == "Sonya Shats" }

            event.pricePresale shouldBe BigDecimal("25")
            event.priceBoxOffice shouldBe null
            event.priceNote shouldBe "Early Bird 25€ / Standard 30€ / Last Call 35€"
        }

        @Test
        fun `keeps the door note beside the presale tiers`() {
            val tiered =
                """
                <div class="event_wrapper skewed">
                    <a class="event_header" href="/event/tiered/">
                        <span class="titel">Tiered</span>
                        <span class="datum_part1">Sa. 16.</span>
                        <span class="datum_part2">Mai</span>
                    </a>
                    <div class="event_detail">
                        <div class="linkbar">
                            <div class="flex_wrapper ticketlinks">
                                <div class="flex"><div class="tickets_vkk">Tickets: Emäßigtes Ticket 10€ / Standard Ticket 15,30€</div></div>
                            </div>
                        </div>
                        <div class="tickets_ak">AK: 11€ / 17€</div>
                    </div>
                </div>
                """.trimIndent()

            val event = scraper.scrape(Jsoup.parse(tiered, baseUrl), baseUrl).single()

            event.pricePresale shouldBe BigDecimal("10")
            event.priceNote shouldBe "AK: 11€ / 17€; Tickets: Emäßigtes Ticket 10€ / Standard Ticket 15,30€"
        }

        @Test
        fun `stores the lowest entry-time tier of a door as box office and keeps the note`() {
            // karrera-klub-2-2 on 2026-11-07 (#4582).
            val event = doorOnly("Eintritt: 4 € / ab 24h 6 €")

            event.priceBoxOffice shouldBe BigDecimal("4")
            event.pricePresale shouldBe null
            event.priceNote shouldBe "4 € / ab 24h 6 €"
        }

        @Test
        fun `reads an entry time given in Uhr`() {
            doorOnly("Eintritt: 8€ / ab 1:00 Uhr 10€").priceBoxOffice shouldBe BigDecimal("8")
        }

        @Test
        fun `keeps a single door price without a note`() {
            val event = doorOnly("AK: 35€")

            event.priceBoxOffice shouldBe BigDecimal("35")
            event.priceNote shouldBe null
        }

        @Test
        fun `stores no price for a free door`() {
            val event = doorOnly("Eintritt frei | DJ Spende!")

            event.priceBoxOffice shouldBe null
            event.priceNote shouldBe "Eintritt frei | DJ Spende!"
        }

        @Test
        fun `stores no box office for a door tiered by guest rather than by time`() {
            // The lowest of a concession, standard and supporter door is the concession, not the price.
            val event = doorOnly("AK: 11€ / 17€ / 22€")

            event.priceBoxOffice shouldBe null
            event.priceNote shouldBe "11€ / 17€ / 22€"
        }

        @Test
        fun `stores no box office for one amount behind an entry time`() {
            // What the door costs before 24h is not published.
            val event = doorOnly("Eintritt: ab 24h 6€")

            event.priceBoxOffice shouldBe null
            event.priceNote shouldBe "ab 24h 6€"
        }

        private fun doorOnly(akText: String) =
            scraper
                .scrape(
                    Jsoup.parse(
                        """
                        <div class="event_wrapper skewed">
                            <a class="event_header" href="/event/door/">
                                <span class="titel">Door</span>
                                <span class="datum_part1">Sa. 16.</span>
                                <span class="datum_part2">Mai</span>
                            </a>
                            <div class="event_detail"><div class="tickets_ak">$akText</div></div>
                        </div>
                        """.trimIndent(),
                        baseUrl
                    ),
                    baseUrl
                ).single()

        @Test
        fun `leaves a single presale price without a note`() {
            val event = scraper.scrape(fixtureDocument(overviewHtml, baseUrl), baseUrl).first { it.title == "Sandra Hesch" }

            event.priceNote shouldBe null
        }
    }

    @Nested
    inner class ImageParsing {
        @Test
        fun `percent-encodes a Cyrillic poster file name from JSON-LD`() {
            val event = scraper.scrape(fixtureDocument(overviewHtml, baseUrl), baseUrl).first { it.title == "Sonya Shats" }

            event.imageUrl shouldBe
                "https://privatclub-berlin.de/wp-content/uploads/2026/08/%D0%BF%D0%BE%D1%81%D1%82_%D0%B1%D0%B5%D1%80%D0%BB%D0%B8%D0%BD-1960x2450.png"
        }
    }

    @Nested
    inner class DateYearRollover {
        @Test
        fun `parseDateFromHtml assigns next year when month-day is in the past`() {
            // Clock fixed to December 15, 2026 — a "Januar" date should resolve to January 2027
            val december2026 =
                Clock.fixed(
                    ZonedDateTime.of(2026, 12, 15, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant(),
                    ZoneId.systemDefault()
                )
            val rolloverScraper = PrivatclubOverviewPageScraper(clock = december2026)

            // Minimal HTML with no JSON-LD sibling, forcing the HTML date fallback.
            // The date "Fr. 10." + "Januar" is in the past relative to Dec 15, 2026,
            // so parseDateFromHtml should roll it forward to 2027-01-10.
            val minimalHtml =
                """
                <div class="event_wrapper skewed">
                    <a class="event_header" href="/event/test-rollover/">
                        <span class="titel">Rollover Test</span>
                        <span class="datum_part1">Fr. 10.</span>
                        <span class="datum_part2">Januar</span>
                        <span class="event_typ">Konzert</span>
                    </a>
                </div>
                """.trimIndent()

            val document = Jsoup.parse(minimalHtml, baseUrl)
            val events = rolloverScraper.scrape(document, baseUrl)

            events shouldHaveSize 1
            events.first().eventDate shouldBe LocalDate.of(2027, 1, 10)
        }

        @Test
        fun `parseDateFromHtml keeps current year when month-day is in the future`() {
            // Clock fixed to March 1, 2026 — a "Mai" date should stay in 2026
            val march2026 =
                Clock.fixed(
                    ZonedDateTime.of(2026, 3, 1, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant(),
                    ZoneId.systemDefault()
                )
            val futureScraper = PrivatclubOverviewPageScraper(clock = march2026)

            val minimalHtml =
                """
                <div class="event_wrapper skewed">
                    <a class="event_header" href="/event/test-future/">
                        <span class="titel">Future Test</span>
                        <span class="datum_part1">Sa. 16.</span>
                        <span class="datum_part2">Mai</span>
                        <span class="event_typ">Konzert</span>
                    </a>
                </div>
                """.trimIndent()

            val document = Jsoup.parse(minimalHtml, baseUrl)
            val events = futureScraper.scrape(document, baseUrl)

            events shouldHaveSize 1
            events.first().eventDate shouldBe LocalDate.of(2026, 5, 16)
        }
    }

    @Test
    fun `returns empty list for empty page`() {
        val emptyHtml = "<html><body><section class='programm'></section></body></html>"
        val document = Jsoup.parse(emptyHtml, baseUrl)
        val events = scraper.scrape(document, baseUrl)

        events shouldHaveSize 0
    }
}
