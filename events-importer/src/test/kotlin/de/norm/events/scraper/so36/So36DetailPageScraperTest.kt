package de.norm.events.scraper.so36

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Unit tests for [So36DetailPageScraper].
 *
 * Parses static detail-page fixtures for a concert and a party and asserts the
 * per-field extraction, including the concert-only artist roster and the
 * price/ticket fields that parties lack.
 */
class So36DetailPageScraperTest {
    private val scraper = So36DetailPageScraper()

    private val concertUrl =
        "https://www.so36.com/produkte/95201-tickets-poison-ruin-so36-berlin-am-09-07-2026"
    private val partyUrl =
        "https://www.so36.com/produkte/97683-tickets-last-night-so36-berlin-am-03-07-2026"

    @Test
    fun `parses all fields of a concert detail page`() {
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-concert.html", concertUrl), concertUrl)
        event.shouldNotBeNull()

        event.title shouldBe "POISON RUIN"
        event.eventType shouldBe EventType.CONCERT.name
        event.subtitle shouldBe "+ GUM + CLAVV"
        event.eventDate shouldBe LocalDate.of(2026, 7, 9)
        event.doorsTime shouldBe LocalTime.of(19, 0)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.pricePresale shouldBe BigDecimal("22.0")
        event.ticketUrl shouldBe "https://www.greyzone-tickets.de/produkte/1271"
        event.imageUrl.shouldNotBeNull()
        event.imageUrl shouldContain "HP_PoisonRuin"
        event.description.shouldNotBeNull()
        event.description shouldContain "Poison Ruin formed in Philadelphia"
        event.status shouldBe EventStatus.SCHEDULED.name
        event.sourceId shouldBe "so36:95201"
        event.soldOut shouldBe false
        event.free shouldBe false
        event.promoters shouldBe listOf("GreyZone Concerts")
    }

    @Test
    fun `reads the format a Konzert page names in its subtitle or title, and bills only the performers it names`() {
        // Upcoming SO36 rows on 2026-09-30, each filed under "Konzert".
        fun typeAndActs(
            title: String,
            subtitle: String
        ): Pair<String?, List<String>> {
            val document = fixtureDocument("so36/so36-detail-concert.html", concertUrl)
            document.selectFirst("h1 [itemprop=name]")!!.text(title)
            document.selectFirst("small.subtitle")!!.text(subtitle)
            val event = scraper.scrape(document, concertUrl)!!
            return event.eventType to event.artists.map { it.name }
        }

        typeAndActs("FEMALE-FRONTED IS NOT A GENRE 5", "Punk- und Hardcore-Festival - Tag 1") shouldBe (EventType.FESTIVAL.name to emptyList())
        typeAndActs("(TH)INK ABOUT THAT", "queere antifaschistische Tattoo Convention") shouldBe (EventType.OTHER.name to emptyList())
        typeAndActs("PANEL: ¡MASH-IT-UP! WE WERE ALWAYS THERE!", "BIPoC and FLINTA* Perspectives on 50 Years of Punk") shouldBe
            (EventType.OTHER.name to emptyList())
        typeAndActs("TALK OHNE GAST", "Qualitätspodcast mit Till Reiners und Moritz Neumeier") shouldBe
            (EventType.SHOW.name to listOf("Till Reiners", "Moritz Neumeier"))
        typeAndActs("Bingo Night", "mit DJ Bingobongo") shouldBe (EventType.SHOW.name to emptyList())
        // Event 13973.
        typeAndActs("ANA LUCÍA", "Soloprogramm") shouldBe (EventType.COMEDY.name to listOf("ANA LUCÍA"))
        typeAndActs("BINGOBONGO", "Live").first shouldBe EventType.CONCERT.name
        // A support line naming a festival band is still a concert.
        typeAndActs("POISON RUIN", "+ Festival Band").first shouldBe EventType.CONCERT.name
    }

    @Test
    fun `reads the presale from the regular category and the box-office price from Abendkasse`() {
        // (TH)INK ABOUT THAT, 27 September 2026: regulär 10,00 €, ermäßigt 6,00 €, Abendkasse 12,00 €.
        fun offer(
            name: String,
            price: String
        ) = """<tr itemprop="offers" itemscope itemtype="http://schema.org/Offer"><td class="title"><span itemprop="name">$name</span></td>""" +
            """<td class="price"><span class="hidden" content="$price" itemprop="price"></span></td></tr>"""

        fun prices(vararg offers: String): Pair<BigDecimal?, BigDecimal?> {
            val document = fixtureDocument("so36/so36-detail-concert.html", concertUrl)
            document.selectFirst("table.variants-listing tbody")!!.html(offers.joinToString(""))
            val event = scraper.scrape(document, concertUrl)!!
            return event.pricePresale to event.priceBoxOffice
        }

        prices(
            offer("(TH)INK ABOUT THAT | regulär", "10.0"),
            offer("(TH)INK ABOUT THAT | ermäßigt", "6.0"),
            offer("(TH)INK ABOUT THAT | Abendkasse", "12.0")
        ) shouldBe (BigDecimal("10.0") to BigDecimal("12.0"))
        // After the presale closed, only the door category was left.
        prices(offer("(TH)INK ABOUT THAT | Abendkasse", "12.0")) shouldBe (null to BigDecimal("12.0"))
        prices(offer("SADSVIT | Ticket", "49.0")) shouldBe (BigDecimal("49.0") to null)
    }

    @Test
    fun `extracts the concert lineup with the title as headliner and plus-prefixed support acts`() {
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-concert.html", concertUrl), concertUrl)
        event.shouldNotBeNull()

        event.artists shouldHaveSize 3
        event.artists[0].name shouldBe "POISON RUIN"
        event.artists[0].role shouldBe ArtistRole.HEADLINER
        event.artists.drop(1).map { it.name } shouldBe listOf("GUM", "CLAVV")
        event.artists.drop(1).all { it.role == ArtistRole.SUPPORT } shouldBe true
    }

    @Test
    fun `reads the acts after a mit billing frame and never the night's name`() {
        // "SADTEMBER mit TAHA, JOHNBOY M.IKARUS" + "+ Arbok 48 + Support": SADTEMBER is the night (#1132).
        val url = "https://www.so36.com/produkte/96647-tickets-sadtember-mit-taha-johnboy-m-ikarus-so36-berlin-am-05-09-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-mit-billing.html", url), url)
        event.shouldNotBeNull()

        event.title shouldBe "SADTEMBER mit TAHA, JOHNBOY M.IKARUS"
        event.artists.map { it.name to it.role } shouldBe
            listOf("TAHA" to ArtistRole.HEADLINER, "JOHNBOY M.IKARUS" to ArtistRole.HEADLINER, "Arbok 48" to ArtistRole.SUPPORT)
    }

    @Test
    fun `bills the performers a show's subtitle names after mit`() {
        // "TALK OHNE GAST", subtitle "Qualitätspodcast mit Till Reiners und Moritz Neumeier", 3 December 2026.
        val url = "https://www.so36.com/produkte/100408-tickets-talk-ohne-gast-so36-berlin-am-03-12-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-show-mit-performers.html", url), url)
        event.shouldNotBeNull()

        event.eventType shouldBe "SHOW"
        event.artists.map { it.name to it.role } shouldBe listOf("Till Reiners" to ArtistRole.HEADLINER, "Moritz Neumeier" to ArtistRole.HEADLINER)
    }

    @Test
    fun `bills the part of a piped title before the pipe`() {
        // "SADSVIT | HYPHEN DASH", 30 September 2026; the ticket line is "SADSVIT | Ticket".
        val url = "https://www.so36.com/produkte/100114-tickets-sadsvit-hyphen-dash-so36-berlin-am-30-09-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-pipe-title.html", url), url)
        event.shouldNotBeNull()

        event.title shouldBe "SADSVIT | HYPHEN DASH"
        event.artists.map { it.name to it.role } shouldBe listOf("SADSVIT" to ArtistRole.HEADLINER)
    }

    @Test
    fun `bills each act of a one-comma title the description names, and only the act of a dashed tagline with a comma`() {
        // Event 15072, "Yellow Sessions Invites: Deniz Tekin & Soft Analog", 21 March 2027 (#5371).
        val bill = "https://www.so36.com/produkte/100654-tickets-deniz-tekin-soft-analog-so36-berlin-am-21-03-2027"
        scraper.scrape(fixtureDocument("so36/so36-detail-comma-bill.html", bill), bill)!!.artists.map { it.name to it.role } shouldBe
            listOf("DENIZ TEKIN" to ArtistRole.HEADLINER, "SOFT ANALOG" to ArtistRole.HEADLINER)

        // The comma sits in the tagline after the dash, which names no act.
        val butlers = "https://www.so36.com/produkte/93678-tickets-the-butlers-40-years-ska-soulpower-so36-berlin-am-12-12-2026"
        scraper.scrape(fixtureDocument("so36/so36-detail-dash-tagline-ampersand.html", butlers), butlers)!!.artists.map { it.name to it.role } shouldBe
            listOf("THE BUTLERS" to ArtistRole.HEADLINER)
        val suli = "https://www.so36.com/produkte/103168-tickets-suli-puschban-ja-genau-so36-berlin-am-28-02-2027"
        scraper.scrape(fixtureDocument("so36/so36-detail-dash-tagline-comma.html", suli), suli)!!.artists.map { it.name to it.role } shouldBe
            listOf("SULI PUSCHBAN" to ArtistRole.HEADLINER)
    }

    @Test
    fun `keeps a one-comma title whole when the description names it whole or misses one of its parts`() {
        fun acts(
            title: String,
            description: String
        ): List<String> {
            val url = "https://www.so36.com/produkte/100654-tickets-deniz-tekin-soft-analog-so36-berlin-am-21-03-2027"
            val document = fixtureDocument("so36/so36-detail-comma-bill.html", url)
            document.selectFirst("h1 [itemprop=name]")!!.text(title)
            document.selectFirst(".product_description")!!.html("<p>$description</p>")
            return scraper.scrape(document, url)!!.artists.map { it.name }
        }

        acts("HEY, NOTHING", "Hey, Nothing kommen mit neuem Album.") shouldBe listOf("HEY, NOTHING")
        acts("DENIZ TEKIN, SOFT ANALOG", "Deniz Tekin spielt ihr neues Album.") shouldBe listOf("DENIZ TEKIN, SOFT ANALOG")
    }

    @Test
    fun `bills the act of a show-dash-act title that the description names alone`() {
        // Event 12027: "HERE WE ARE - BRIGADE LOCO" celebrates "10 years of Brigade Loco", 6 February 2027.
        val url = "https://www.so36.com/produkte/97728-tickets-here-we-are-brigade-loco-so36-berlin-am-06-02-2027"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-show-named-act.html", url), url)
        event.shouldNotBeNull()

        event.title shouldBe "HERE WE ARE - BRIGADE LOCO"
        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "BRIGADE LOCO" to ArtistRole.HEADLINER,
                "CRIM" to ArtistRole.SUPPORT,
                "BULL BRIGADE" to ArtistRole.SUPPORT,
                "AÑUBE" to ArtistRole.SUPPORT,
                "STREETWISE" to ArtistRole.SUPPORT
            )
    }

    @Test
    fun `keeps the act first when the part after the dash is a tour name`() {
        // Event 2909: the description names the tour on its own, and the act only as `Dominum`.
        val url = "https://www.so36.com/produkte/1-tickets-dominium-so36-berlin-am-01-12-2026"
        val document =
            Jsoup.parse(
                """
                <h1><span itemprop="name">DOMINIUM - NIGHT IS CALLING TOUR 2026</span></h1>
                <small class="supertitle">Konzert</small>
                <div class="product_description"><p>Die Night Is Calling Tour 2026 kommt. Dominum spielen.</p></div>
                """.trimIndent(),
                url
            )

        scraper
            .scrape(document, url)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe listOf("DOMINIUM")
    }

    @Test
    fun `bills the act and not the record a dashed tail names, when the description quotes the record`() {
        // Event 16835: billed as `Ky-Mani Marley – Love` and `Energy`.
        fun acts(description: String) =
            scraper
                .scrape(
                    Jsoup.parse(
                        """
                        <h1><span itemprop="name">KY-MANI MARLEY – LOVE AND ENERGY</span><small class="subtitle">Record Release Concert</small></h1>
                        <small class="supertitle">Konzert</small>
                        <div class="product_description"><p>$description</p></div>
                        """.trimIndent(),
                        concertUrl
                    ),
                    concertUrl
                ).shouldNotBeNull()
                .artists
                .map { it.name }

        acts("Ky-Mani Marley kommt. Im Mittelpunkt steht sein Album „Love and Energy\" als Record Release Konzert.") shouldBe
            listOf("KY-MANI MARLEY")
        acts("This night puts his album “Love and Energy” centre stage.") shouldBe listOf("KY-MANI MARLEY")
        // Unquoted, the tail is no work, and the title's conjunction stays a co-bill.
        acts("Ky-Mani Marley kommt mit Love and Energy.") shouldBe listOf("KY-MANI MARLEY – LOVE", "ENERGY")
    }

    @Test
    fun `reads a support line that opens with its label instead of a plus`() {
        // "PÖBEL & GESOCKS" with the subtitle "Support: GRENZER & BIERTOIFEL" (#1903).
        val url = "https://www.so36.com/produkte/99596-tickets-poebel-gesocks-so36-berlin-am-03-10-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-support-label.html", url), url)
        event.shouldNotBeNull()

        event.subtitle shouldBe "Support: GRENZER & BIERTOIFEL"
        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "PÖBEL & GESOCKS" to ArtistRole.HEADLINER,
                "GRENZER" to ArtistRole.SUPPORT,
                "BIERTOIFEL" to ArtistRole.SUPPORT
            )
    }

    @Test
    fun `reads the support act from the description when the subtitle is a feat line`() {
        // Subtitle "feat. Birte Volta mit Special-Guests"; the description bolds "Support: MDK", then the name (#2865).
        val url = "https://www.so36.com/produkte/91753-tickets-kai-funky-von-ton-steine-scherben-so36-berlin-am-11-12-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-feat-description-support.html", url), url)
        event.shouldNotBeNull()

        event.subtitle shouldBe "feat. Birte Volta mit Special-Guests"
        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "Kai & Funky von TON STEINE SCHERBEN" to ArtistRole.HEADLINER,
                "Mekanik Destrüktiw Komandöh" to ArtistRole.SUPPORT
            )
    }

    @Test
    fun `keeps the support label's own name when the next bold line does not spell it out`() {
        val document =
            Jsoup.parse(
                """
                <div class="product_description">
                  <p><strong>Support: MDK</strong></p>
                  <p><strong>Tour 2026</strong></p>
                </div>
                """.trimIndent()
            )

        descriptionSupport(document) shouldBe listOf("MDK")
    }

    @Test
    fun `bills no support from the description when its label names nobody`() {
        val document = Jsoup.parse("""<div class="product_description"><p><b>Support: TBA</b></p></div>""")

        descriptionSupport(document) shouldBe emptyList()
    }

    @Test
    fun `keeps a band with an ampersand in its name whole and splits a co-billed title`() {
        // The concert titles with "&" on the listing on 2026-10-03 (#2414).
        fun headliners(title: String): List<String> {
            val document = fixtureDocument("so36/so36-detail-concert.html", concertUrl)
            document.selectFirst("h1 [itemprop=name]")!!.text(title)
            return scraper
                .scrape(document, concertUrl)!!
                .artists
                .filter { it.role == ArtistRole.HEADLINER }
                .map { it.name }
        }

        headliners("PÖBEL & GESOCKS") shouldBe listOf("PÖBEL & GESOCKS")
        headliners("TITO & TARANTULA") shouldBe listOf("TITO & TARANTULA")
        headliners("BOOZE & GLORY") shouldBe listOf("BOOZE & GLORY")
        headliners("Kai & Funky von TON STEINE SCHERBEN") shouldBe listOf("Kai & Funky von TON STEINE SCHERBEN")
        headliners("MASTER BOOT RECORD & FULCI") shouldBe listOf("MASTER BOOT RECORD", "FULCI")
    }

    @Test
    fun `reads a support line that opens with an ampersand as support acts`() {
        // "NASTY" with the subtitle "& CRAWLSPACE & PINTGLASS & GHETTO JUSTICE" (#1928).
        val url = "https://www.so36.com/produkte/96899-tickets-nasty-so36-berlin-am-12-11-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-ampersand.html", url), url)
        event.shouldNotBeNull()

        event.subtitle shouldBe "& CRAWLSPACE & PINTGLASS & GHETTO JUSTICE"
        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "NASTY" to ArtistRole.HEADLINER,
                "CRAWLSPACE" to ArtistRole.SUPPORT,
                "PINTGLASS" to ArtistRole.SUPPORT,
                "GHETTO JUSTICE" to ArtistRole.SUPPORT
            )
    }

    @Test
    fun `parses a party detail page without a lineup, price or ticket link`() {
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-party.html", partyUrl), partyUrl)
        event.shouldNotBeNull()

        event.title shouldBe "LAST NIGHT"
        event.eventType shouldBe EventType.PARTY.name
        // A party subtitle is a descriptive tagline, not a "+ …" support line.
        event.subtitle shouldBe "Die Indie-Pop Party"
        event.artists shouldHaveSize 0
        event.pricePresale shouldBe null
        event.ticketUrl shouldBe null
        event.doorsTime shouldBe LocalTime.of(22, 0)
        event.startTime shouldBe LocalTime.of(22, 0)
        event.sourceId shouldBe "so36:97683"
        // A house night credits "SO36", the venue itself, which is no promoter.
        event.promoters shouldHaveSize 0
    }

    // HOT & SEXY AFTER THIRTY on 2026-11-26 (event 15452): emoji labels instead of a `Line up:` line, the DJs on the next line.
    @Test
    fun `bills a party's live act and the DJs behind the decks`() {
        val url = "https://www.so36.com/produkte/103951-tickets-hot-sexy-after-thirty-so36-berlin-am-09-01-2027"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-stage-and-decks.html", url), url).shouldNotBeNull()

        event.eventType shouldBe EventType.PARTY.name
        event.artists.map { it.name to it.role } shouldBe
            listOf(
                "DIE GABYS" to ArtistRole.HEADLINER,
                "Anat" to ArtistRole.DJ,
                "Vanessa" to ArtistRole.DJ,
                "Rike Rainbow" to ArtistRole.DJ
            )
    }

    // ROLLER DISCO on 2026-11-12 (event 13792): "+++++ English version see below +++++", then a `+++` rule before the English half.
    @Test
    fun `cuts a pointed bilingual page at its rule and bills the party's Line up line`() {
        val url = "https://www.so36.com/produkte/103299-tickets-roller-disco-so36-berlin-am-21-12-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-bilingual-rule.html", url), url).shouldNotBeNull()

        event.eventType shouldBe EventType.PARTY.name
        event.artists.map { it.name to it.role } shouldBe listOf("Rollers HiFi" to ArtistRole.DJ)
        val german = event.description.shouldNotBeNull()
        val english = event.descriptionAlt.shouldNotBeNull()
        german shouldStartWith "ROLLER DISCO!\n\nEinlass ab 18:00\nRoller Dance Lessons ab 20:30"
        // Event 16834: each `<p>` stays a paragraph in both halves.
        german shouldContain "Line up: Rollers HiFi\n\nAbendkasse"
        german shouldContain "KÖNNEN KINDER & JUGENDLICHE AUCH LÄNGER BLEIBEN."
        german shouldNotContain "doors open"
        german shouldNotContain "+++"
        german shouldNotContain "English version"
        english shouldStartWith "ROLLER SKATE DISCO!\ndoors open 6:00pm"
        english shouldContain "line up: Rollers HiFi\n\nbox office"
        english shouldContain "ACCOMPANIED BY A GUARDIAN."
        english shouldNotContain "Einlass"
    }

    @Test
    fun `bills a festival's bold, origin-tagged acts and not its name or presenters`() {
        val url = "https://www.so36.com/produkte/92099-tickets-canarias-calling-festival-so36-berlin-am-08-10-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-festival-lineup.html", url), url).shouldNotBeNull()

        event.eventType shouldBe EventType.FESTIVAL.name
        event.artists.map { it.name to it.role } shouldBe
            listOf("PLANLOS X", "DEATH BY HORSE", "BÍFIDOS", "ENRALE", "DURCHFALL").map { it to ArtistRole.HEADLINER }
    }

    @Test
    fun `bills each night of a two-day festival only its own day's acts`() {
        val day1 = "https://www.so36.com/produkte/93090-tickets-female-fronted-is-not-a-genre-5-so36-berlin-am-22-10-2026"
        val day2 = "https://www.so36.com/produkte/90007-tickets-female-fronted-is-not-a-genre-5-so36-berlin-am-23-10-2026"

        // Day 1's subtitle says `Tag 1`; day 2's says nothing, so its rank among the run's dates decides.
        scraper
            .scrape(fixtureDocument("so36/so36-detail-festival-day1.html", day1), day1)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe
            listOf("THE IRON ROSES", "KILL HER FIRST", "NEVER OBEY AGAIN", "WICK BAMBIX")
        scraper
            .scrape(fixtureDocument("so36/so36-detail-festival-day2.html", day2), day2)
            .shouldNotBeNull()
            .artists
            .map { it.name } shouldBe
            listOf("MARCH", "WREX", "LUTHER", "WÜT", "THE RACCOONZ")
    }

    @Test
    fun `bills a festival night's acts from a TAG N MIT subtitle and not the festival's name`() {
        val url = "https://www.so36.com/produkte/102037-tickets-grossstadtwahnsinn-2026-tag-2-so36-berlin-am-07-11-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-festival-day-lineup.html", url), url).shouldNotBeNull()

        event.title shouldBe "GROSSSTADTWAHNSINN 2026 | TAG 2"
        event.eventType shouldBe EventType.FESTIVAL.name
        // The venue cut `MIKE AND THE…` short, so that act is dropped.
        event.artists.map { it.name to it.role } shouldBe
            listOf("ULTIMO ASALTO", "VIOLENT TIMES", "TELEKOMA", "UNDERDOGZ", "GEWOHNHEITSTRINKER").map { it to ArtistRole.HEADLINER }
    }

    @Test
    fun `types a bingo night as a show and bills no act for it`() {
        val url = "https://www.so36.com/produkte/100089-tickets-kiezbingo-so36-berlin-am-13-10-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-bingo.html", url), url).shouldNotBeNull()

        event.title shouldBe "KIEZBINGO"
        // The subtitle `Präsentiert von Inge Borg & Gisela Sommer` is the night's credit, not a subtitle (#3319).
        event.subtitle shouldBe null
        event.promoters shouldBe listOf("Inge Borg & Gisela Sommer")
        event.eventType shouldBe EventType.SHOW.name
        event.artists shouldBe emptyList()
    }

    @Test
    fun `bills nobody when a festival's day cannot be told or its bold text names no origin`() {
        fun roster(html: String) = descriptionRoster(Jsoup.parse("""<div class="product_description">$html</div>"""), day = null)

        roster(
            "<p><u>Live - Day 1:</u></p><p><strong>A</strong> (X)</p><p><strong>B</strong> (Y)</p>" +
                "<p><u>Live - Day 2:</u></p><p><strong>C</strong> (X)</p><p><strong>D</strong> (Y)</p>"
        ) shouldBe emptyList()
        roster("<p>The current line-up features <strong>Jake Burns</strong> and <strong>Ali McMordie</strong>.</p>") shouldBe emptyList()
        roster("<p><strong>A</strong> (X)</p><p><strong>B (Y)</strong></p>") shouldBe listOf("A", "B")
    }

    @Test
    fun `reads the free-admission notice as a free night`() {
        // The ticket tab shows "Eintritt frei / Admission free!" where a price category would be (#1686).
        val url = "https://www.so36.com/produkte/92090-tickets-dav-jura-slam-so36-berlin-am-17-11-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-free.html", url), url)
        event.shouldNotBeNull()

        event.title shouldBe "DAV JURA SLAM"
        event.free shouldBe true
        event.pricePresale shouldBe null
        event.promoters shouldBe listOf("Deutscher Anwaltverein")
    }

    @Test
    fun `reads the Anbieter-Veranstalter field as the promoter`() {
        val url = "https://www.so36.com/produkte/99637-tickets-superstars-der-demokratie-so36-berlin-am-20-09-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-promoter.html", url), url)
        event.shouldNotBeNull()

        event.title shouldBe "SUPERSTARS DER DEMOKRATIE"
        event.promoters shouldBe listOf("Die PARTEI")
    }

    @Test
    fun `reads a credit subtitle as the promoter of a night filed under the venue`() {
        val url = "https://www.so36.com/produkte/94296-tickets-fliehende-stuerme-der-fluch-totenwald-elektrokohle-so36-berlin-am-23-01-2027"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-credit-subtitle.html", url), url).shouldNotBeNull()

        event.promoters shouldBe listOf("Subculture Fight Stories")
        event.subtitle shouldBe null
    }

    @Test
    fun `reads the promoter from a description that opens with a presents credit`() {
        val festival = "https://www.so36.com/produkte/91592-tickets-grossstadtwahnsinn-2026-festivalticket-so36-berlin-am-06-11-2026"
        val codefendants = "https://www.so36.com/produkte/95203-tickets-codefendants-so36-berlin-am-28-10-2026"
        val dayTwo = "https://www.so36.com/produkte/102037-tickets-grossstadtwahnsinn-2026-tag-2-so36-berlin-am-07-11-2026"
        val poebel = "https://www.so36.com/produkte/99596-tickets-poebel-gesocks-so36-berlin-am-03-10-2026"

        scraper.scrape(fixtureDocument("so36/so36-detail-credit-presents.html", festival), festival).shouldNotBeNull().promoters shouldBe
            listOf("Subculture Fight Stories")
        scraper.scrape(fixtureDocument("so36/so36-detail-credit-tourbooking.html", codefendants), codefendants).shouldNotBeNull().promoters shouldBe
            listOf("Destiny Tourbooking")
        scraper.scrape(fixtureDocument("so36/so36-detail-festival-day-lineup.html", dayTwo), dayTwo).shouldNotBeNull().promoters shouldBe
            listOf("Subculture Fight Stories")
        // `Subculture Fight Stories presents:`, with a colon.
        scraper.scrape(fixtureDocument("so36/so36-detail-support-label.html", poebel), poebel).shouldNotBeNull().promoters shouldBe
            listOf("Subculture Fight Stories")
    }

    @Test
    fun `reads a Tourveranstalter line and not the Praesentatoren line above it`() {
        // `Präsentatoren: Headline Concerts und Lonsdale` names a clothing sponsor too.
        val url = "https://www.so36.com/produkte/96974-tickets-the-busters-so36-berlin-am-04-03-2027"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-credit-tourveranstalter.html", url), url).shouldNotBeNull()

        event.promoters shouldBe listOf("Headline Concerts")
    }

    @Test
    fun `splits a Presented by line into its promoters and drops the venue`() {
        // `Presented by Sonido Muchacho, Entre Trópicos & SO36.`
        val url = "https://www.so36.com/produkte/101164-tickets-depresion-sonora-so36-berlin-am-31-01-2027"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-credit-presented-by.html", url), url).shouldNotBeNull()

        event.promoters shouldBe listOf("Sonido Muchacho", "Entre Trópicos")
        event.subtitle shouldBe "Vacaciones por Europa"
    }

    @Test
    fun `reads no promoter from a sponsor roll, a media list or a credit to the venue alone`() {
        val day1 = "https://www.so36.com/produkte/93090-tickets-female-fronted-is-not-a-genre-5-so36-berlin-am-22-10-2026"
        // `SO36, CORETEX, IRIEDAILY, TRUE REBEL, DIFFUS, OX-Fanzine, faemm & KROD Records präsentieren`
        scraper.scrape(fixtureDocument("so36/so36-detail-festival-day1.html", day1), day1).shouldNotBeNull().promoters shouldHaveSize 0

        fun houseNight(
            subtitle: String,
            description: String
        ) = scraper
            .scrape(
                Jsoup.parse(
                    """
                    <html><body>
                      <small class="supertitle">Konzert</small>
                      <h1><span itemprop="name">HEADLINER</span><small class="subtitle">$subtitle</small></h1>
                      <div class="product_description">$description</div>
                      <div class="product_merchant"><b><a href="/veranstalter/so36">SO36</a></b></div>
                    </body></html>
                    """.trimIndent(),
                    concertUrl
                ),
                concertUrl
            ).shouldNotBeNull()

        houseNight("Tour 2027", "<p>Text.</p><p>präsentiert von OX, VISIONS, DIFFUS &amp; livegigs.de</p>").promoters shouldHaveSize 0
        houseNight("Tour 2027", "<p>SO36 presents</p>").promoters shouldHaveSize 0
        houseNight("Präsentiert von SO36", "<p>Text.</p>").let {
            it.promoters shouldHaveSize 0
            it.subtitle shouldBe "Präsentiert von SO36"
        }
        // A sentence that only contains the verb is no credit.
        houseNight("Tour 2027", "<p>Die Lesedüne ist Berlins größte Lesebühne. Immer am zweiten Montag präsentieren sie Humor.</p>")
            .promoters shouldHaveSize 0
    }

    @Test
    fun `keeps a promoter merchant over a credit on the page`() {
        val page =
            Jsoup.parse(
                """
                <html><body>
                  <h1><span itemprop="name">HEADLINER</span><small class="subtitle">Präsentiert von Someone Else</small></h1>
                  <div class="product_description"><p>Other Booking presents</p></div>
                  <div class="product_merchant"><b>Trinity Music</b></div>
                </body></html>
                """.trimIndent(),
                concertUrl
            )
        val event = scraper.scrape(page, concertUrl).shouldNotBeNull()

        event.promoters shouldBe listOf("Trinity Music")
        event.subtitle shouldBe "Präsentiert von Someone Else"
    }

    @Test
    fun `drops a merchant that is a billed act, and keeps the act`() {
        fun concert(
            subtitle: String,
            merchant: String
        ) = scraper
            .scrape(
                Jsoup.parse(
                    """
                    <html><body>
                      <small class="supertitle">Konzert</small>
                      <h1><span itemprop="name">The String Archestra</span><small class="subtitle">$subtitle</small></h1>
                      <div class="product_merchant"><b>$merchant</b></div>
                    </body></html>
                    """.trimIndent(),
                    concertUrl
                ),
                concertUrl
            ).shouldNotBeNull()

        // `Anbieter/Veranstalter: The String Archestra`, the band that plays (#4043).
        concert("Tour 2026", "The  STRING Archestra").let {
            it.promoters shouldHaveSize 0
            it.artists.map { a -> a.name } shouldBe listOf("The String Archestra")
        }
        concert("+ Support: Long Opening Band Name With Many Words", "Long Opening Band Name With Many Words").let {
            it.promoters shouldHaveSize 0
            it.artists.map { a -> a.name } shouldBe listOf("The String Archestra", "Long Opening Band Name With Many Words")
        }
        // A merchant that only shares words with the act stays.
        concert("Tour 2026", "The String Archestra Booking").promoters shouldBe listOf("The String Archestra Booking")
    }

    @Test
    fun `strips role labels and splits multi-act support lines, dropping label-only chunks`() {
        fun concertWithSubtitle(subtitle: String) =
            Jsoup.parse(
                """
                <html><body>
                  <small class="supertitle">Konzert</small>
                  <h1><span itemprop="name">HEADLINER</span><small class="subtitle">$subtitle</small></h1>
                </body></html>
                """.trimIndent(),
                concertUrl
            )

        fun supports(subtitle: String) =
            scraper
                .scrape(concertWithSubtitle(subtitle), concertUrl)!!
                .artists
                .filter { it.role == ArtistRole.SUPPORT }
                .map { it.name }

        // Labels are stripped, not captured as part of the name.
        supports("+ Special Guest: FUCK") shouldBe listOf("FUCK")
        supports("+ Support: cosmic joke & bad beat") shouldBe listOf("cosmic joke", "bad beat")
        // "und"/"and" split per boundary: the leading act separates, but a backing-band
        // tail ("& The Sun Band") stays attached rather than becoming its own artist.
        supports("+ Earth Tongue und Scott Hepple & The Sun Band") shouldBe
            listOf("Earth Tongue", "Scott Hepple & The Sun Band")
        // A bare label with no act name is dropped entirely rather than becoming an artist.
        supports("+ div. Supports") shouldBe emptyList()
        supports("+ Support") shouldBe emptyList()
        // An event-segment label (aftershow slot) is not a performer and is dropped.
        supports("+ ACID AFTERSHOW") shouldBe emptyList()
        // An aftershow chunk bills its DJ, without the lead-in (event 16531).
        scraper
            .scrape(concertWithSubtitle("+ Special Guests: Tense, Dear Omen + Aftershow mit DJ Teenage Depression"), concertUrl)!!
            .artists
            .map { it.name to it.role } shouldBe
            listOf(
                "HEADLINER" to ArtistRole.HEADLINER,
                "Tense" to ArtistRole.SUPPORT,
                "Dear Omen" to ArtistRole.SUPPORT,
                "DJ Teenage Depression" to ArtistRole.DJ
            )
        // A subtitle that opens with a support label is a support line without its "+" (#1903).
        supports("Support: DEMOB HAPPY") shouldBe listOf("DEMOB HAPPY")
        supports("Special Guest: The Flatliners") shouldBe listOf("The Flatliners")
        supports("Special Guests: THE NIGHT FLIGHT ORCHESTRA & EDGE OF PARADISE") shouldBe
            listOf("THE NIGHT FLIGHT ORCHESTRA", "EDGE OF PARADISE")
        // A leading "&" joins the acts to the headliner like "+" (#1928).
        supports("& Pool Girl") shouldBe listOf("Pool Girl")
        supports("& Special Guest: The Flatliners") shouldBe listOf("The Flatliners")
        // A tagline carries no labelled opener, so it bills nobody — an "&" inside it included.
        supports("Europa Tour 2026") shouldBe emptyList()
        supports("Präsentiert von Inge Borg & Gisela Sommer") shouldBe emptyList()
        supports("With Special Guest & Support") shouldBe emptyList()
        supports("feat. Birte Volta mit Special-Guests") shouldBe emptyList()
    }

    @Test
    fun `bills the act of a numbered world tour without the tour`() {
        // Event 16693.
        val html =
            """
            <html><body>
              <small class="supertitle">Konzert</small>
              <h1><span itemprop="name">1VERSE 2nd WORLD TOUR</span><small class="subtitle">UNCHARTED TERRITORIES</small></h1>
            </body></html>
            """.trimIndent()

        scraper.scrape(Jsoup.parse(html, concertUrl), concertUrl)!!.artists.map { it.name } shouldBe listOf("1VERSE")
    }

    @Test
    fun `returns null when the page has no event title`() {
        val html = "<html><body><div>Not a product page</div></body></html>"
        scraper.scrape(Jsoup.parse(html, concertUrl), concertUrl) shouldBe null
    }

    @Test
    fun `keeps the cheapest of several tiers, names every tier, and links its own shop page`() {
        val url = "https://www.so36.com/produkte/100165-tickets-15-years-of-mash-up-so36-berlin-am-02-10-2026"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-tiers.html", url), url).shouldNotBeNull()

        event.pricePresale shouldBe BigDecimal("24.5")
        event.priceNote shouldBe "Ticket social 24,50 € / Ticket regular 29,50 € / Ticket support 34,50 €"
        event.ticketUrl shouldBe url
    }

    // The whole text is one paragraph, English first; the pointer says only that German follows (#330).
    @Test
    fun `cuts a description in both languages where the German half begins`() {
        val url = "https://www.so36.com/tickets/x"
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-tiers.html", url), url).shouldNotBeNull()

        val english = event.description.shouldNotBeNull()
        english shouldStartWith "A queer-feminist double anniversary with panel, live concerts and DJs"
        english shouldNotContain "Deutsche Version"
        english shouldNotContain "Doppeljubiläum"
        event.descriptionAlt.shouldNotBeNull() shouldStartWith "Queer-feministisches Doppeljubiläum mit Panel"
    }

    @Test
    fun `stores a one-language description with no second language`() {
        val event = scraper.scrape(fixtureDocument("so36/so36-detail-concert.html", concertUrl), concertUrl).shouldNotBeNull()

        event.descriptionAlt.shouldBeNull()
    }

    @Test
    fun `bills a festival ticket's acts from the list under a Bands label`() {
        // Event 2885: the two-day ticket's page, with no bold names and no day label.
        val url = "https://www.so36.com/produkte/91592-tickets-grossstadtwahnsinn-2026-festivalticket-so36-berlin-am-06-11-2026"
        val page =
            Jsoup.parse(
                """<html><body><small class="supertitle">Konzert</small><h1><span itemprop="name">GROSSSTADTWAHNSINN 2026 - FESTIVALTICKET</span></h1>
                <small class="subtitle">+ Warm Up im Franken</small>
                <div class="product_description"><p>Start SO36: 18:00 Uhr</p><p><br></p><p>Bands:</p>
                <p>UNDERDOGZ</p><p>SOIFASS</p><p>NONCHALANT&nbsp;</p></div></body></html>""",
                url
            )

        val event = scraper.scrape(page, url).shouldNotBeNull()

        event.eventType shouldBe EventType.FESTIVAL.name
        event.artists.map { it.name } shouldBe listOf("UNDERDOGZ", "SOIFASS", "NONCHALANT")
    }
}
