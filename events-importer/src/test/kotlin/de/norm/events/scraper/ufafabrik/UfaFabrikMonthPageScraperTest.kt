package de.norm.events.scraper.ufafabrik

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.isForChildren
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class UfaFabrikMonthPageScraperTest {
    private val baseUrl = "https://ufafabrik.de/spielplan.html"

    private fun month(name: String) = UfaFabrikMonthPageScraper().scrape(fixtureDocument("ufafabrik/$name", baseUrl))

    private val october = month("ufafabrik-spielplan.html")

    @Test
    fun `reads every show of the month and marks the children's shows`() {
        october shouldHaveSize 35
        october.filterNot { it.isForChildren } shouldHaveSize 30
        month("ufafabrik-program-202611.html").filterNot { it.isForChildren } shouldHaveSize 29
        october.filter { it.isForChildren }.map { it.title }.shouldContainAll("TurTurTheater", "Figurentheater Ute Kahmann", "Verheldet", "Volle Lotte")
    }

    @Test
    fun `skips the market its subtitle names, which EVENT_SCOPE keeps out (events 17139, 17140)`() {
        month("ufafabrik-program-202612.html").filter { it.title == "Winterzauber unterm Zelt" }.shouldBeEmpty()
    }

    @Test
    fun `parses a concert row in full`() {
        val event = october.single { it.sourceId == "ufa_fabrik:40154-2026-10-01-2000" }
        event.title shouldBe "ELSA"
        event.eventType shouldBe EventType.CONCERT.name
        event.genre.shouldBeNull()
        event.eventDate shouldBe LocalDate.of(2026, 10, 1)
        event.startTime shouldBe LocalTime.of(20, 0)
        event.room shouldBe "Varieté Salon"
        event.sourceUrl shouldBe "https://ufafabrik.de/veranstaltung/40154/elsa"
        event.ticketUrl shouldBe "https://ufafabrik.de/node/40154/booking"
        event.pricePresale shouldBe BigDecimal("20.00")
        event.priceBoxOffice shouldBe BigDecimal("20.00")
        event.artists.map { it.name } shouldBe listOf("ELSA")
        event.imageUrl.orEmpty().startsWith("https://ufafabrik.de/sites/default/files/") shouldBe true
    }

    @Test
    fun `a run keeps one row per date and time`() {
        october.filter { it.sourceUrl.endsWith("/39664/kamisi-die-80er-jahre-comedy-show") }.map { it.sourceId } shouldBe
            listOf("ufa_fabrik:39664-2026-10-09-2000", "ufa_fabrik:39664-2026-10-10-2000")
    }

    @Test
    fun `reads presale and box office where the house labels them, and the banners`() {
        val krumbiegel = october.single { it.title == "Sebastian Krumbiegel" }
        krumbiegel.pricePresale shouldBe BigDecimal("22.00")
        krumbiegel.priceBoxOffice shouldBe BigDecimal("27.00")
        krumbiegel.status shouldBe EventStatus.CANCELLED.name
        krumbiegel.ticketUrl.shouldBeNull()
        october.single { it.title == "Ahmet Bozkuş" }.pricePresale.shouldBeNull()
    }

    private fun billing(
        title: String,
        eventType: EventType = EventType.CONCERT
    ) = ufaFabrikArtists(title, null, eventType.name).map { it.name to it.role }

    @Test
    fun `splits a mit billing into its acts and bills the partner and a special guest as support`() {
        billing("Nils Kercher mit Kira Kaipainen (FIN) & Special Guest Oumar Barou Kouyate (Mali)") shouldBe
            listOf("Nils Kercher" to ArtistRole.HEADLINER, "Kira Kaipainen" to ArtistRole.SUPPORT, "Oumar Barou Kouyate" to ArtistRole.SUPPORT)
        billing("Ulla Meinecke mit Reinmar Henschke") shouldBe listOf("Ulla Meinecke" to ArtistRole.HEADLINER, "Reinmar Henschke" to ArtistRole.SUPPORT)
        billing("David Anthony Rose & Manouche '26 – special guest: Dotschy Reinhardt") shouldBe
            listOf("David Anthony Rose" to ArtistRole.HEADLINER, "Manouche '26" to ArtistRole.HEADLINER, "Dotschy Reinhardt" to ArtistRole.SUPPORT)
        billing("Nils Kercher Trio mit Special Guest Oumar Barou Kouyaté (Mali)") shouldBe
            listOf("Nils Kercher Trio" to ArtistRole.HEADLINER, "Oumar Barou Kouyaté" to ArtistRole.SUPPORT)
    }

    @Test
    fun `keeps a backing band whole`() {
        billing("Ellen Esser & Band") shouldBe listOf("Ellen Esser" to ArtistRole.HEADLINER)
        billing("Lacrimosa mit Orchester") shouldBe listOf("Lacrimosa" to ArtistRole.HEADLINER)
        billing("Jakob Heymann mit seiner Band") shouldBe listOf("Jakob Heymann mit seiner Band" to ArtistRole.HEADLINER)
        billing("Ein Abend mit Ulla Meinecke") shouldBe listOf("Ulla Meinecke" to ArtistRole.HEADLINER)
    }

    @Test
    fun `reads the billing of the month's concerts`() {
        october.single { it.title.startsWith("Ulla Meinecke") }.artists.map { it.name to it.role } shouldBe
            listOf("Ulla Meinecke" to ArtistRole.HEADLINER, "Reinmar Henschke" to ArtistRole.SUPPORT)
        october.single { it.title.startsWith("Nils Kercher") }.artists.map { it.name to it.role } shouldBe
            listOf("Nils Kercher Trio" to ArtistRole.HEADLINER, "Oumar Barou Kouyaté" to ArtistRole.SUPPORT)
    }

    @Test
    fun `reads the acts of a named night off its special guest subtitle, and bills nobody at a karaoke night`() {
        val december = month("ufafabrik-program-202612.html")
        december.single { it.title == "Balkan Christmas Night" }.artists.map { it.name to it.role } shouldBe
            listOf("Jovanović Trio" to ArtistRole.HEADLINER, "Oana Cǎtǎlina Chiţu" to ArtistRole.SUPPORT)
        (october + december).filter { it.title == "Berliner Ukulele Sing & Strum" }.let { nights ->
            nights shouldHaveSize 2
            nights.flatMap { it.artists }.shouldBeEmpty()
        }
    }

    @Test
    fun `bills nobody from a title that names a show`() {
        // Event 10726: the a-cappella group's Christmas show was billed as the act "Gretchens Christmas Party".
        billing("Gretchens Christmas Party - Fällt aus!").shouldBeEmpty()
        billing("Die große Swing Revue").shouldBeEmpty()
    }

    @Test
    fun `bills nobody from a series title, in any spelling and with its cancelled tail`() {
        // Events 5247 and 5251: the page body names the acts of each edition.
        billing("Samba Made in Berlin").shouldBeEmpty()
        billing("Samba Made in Berlin - Fällt aus!").shouldBeEmpty()
        billing("SAMBA MADE IN BERLIN").shouldBeEmpty()
        billing("Samba Made in Berlin 2027").shouldBeEmpty()
        billing("Samba Made in Berlin", EventType.SHOW).shouldBeEmpty()
        ufaFabrikArtists("Samba Made in Berlin", "Edition 2026", EventType.CONCERT.name, "Konzert").shouldBeEmpty()
    }

    @Test
    fun `bills nobody on the series' two rows of the month page`() {
        val nights = month("ufafabrik-program-202611.html").filter { it.title == "Samba Made in Berlin" }
        nights.map { it.eventDate.dayOfMonth } shouldBe listOf(6, 7)
        nights.flatMap { it.artists }.shouldBeEmpty()
    }

    @Test
    fun `the series entry leaves an act that ends in Berlin or opens the same way`() {
        billing("Isolation Berlin") shouldBe listOf("Isolation Berlin" to ArtistRole.HEADLINER)
        billing("Samba Made in Heaven") shouldBe listOf("Samba Made in Heaven" to ArtistRole.HEADLINER)
    }

    @Test
    fun `bills nobody from the title of a show about someone`() {
        // Events 12457 and 12458: the title split into "Nina", "Zwischen Himmel" and "Punk *Premiere".
        ufaFabrikArtists(
            "NINA - Zwischen Himmel und Punk *Premiere*",
            "Ein musikalischer Abend über das Leben der unvergleichlichen Nina Hagen",
            EventType.CONCERT.name,
            "Musik"
        ).shouldBeEmpty()
    }

    @Test
    fun `bills nobody from the title of a sing-along`() {
        // Event 10730: "Schalala" is the show's name; the three hosts are named only in the blurb.
        ufaFabrikArtists("Schalala - Das Mitsingding", null, EventType.SHOW.name, "Mitsing-Abend").shouldBeEmpty()
        // The show page's second read passes no label.
        ufaFabrikArtists("Schalala - Das Mitsingding", null, EventType.SHOW.name, description = "Schalala die Weihnachts-Mitsing-Show").shouldBeEmpty()
        month("ufafabrik-program-202612.html").first { it.title == "Schalala - Das Mitsingding" }.artists.shouldBeEmpty()
    }

    @Test
    fun `leaves a mit in a show that is not a concert to the shared rules`() {
        ufaFabrikArtists("Bridge Markland mit Faust", null, EventType.SHOW.name) shouldBe
            de.norm.events.scraper
                .buildArtistsForEventType("Bridge Markland mit Faust", null, EventType.SHOW.name)
    }

    @Test
    fun `keeps the label as the genre only where it names a style, and types the row by it either way`() {
        val november = month("ufafabrik-program-202611.html")

        fun row(title: String) = (october + november).first { it.title == title }

        row("Bridge Markland: faust in the box").let {
            it.genre.shouldBeNull()
            it.eventType shouldBe EventType.SHOW.name
        }
        row("Schalala - Das Mitsingding").let {
            it.genre.shouldBeNull()
            it.eventType shouldBe EventType.CONCERT.name
        }
        row("Magic Monday Leipzig").genre.shouldBeNull()
        row("Ellen Esser & Band").let {
            it.genre.shouldBeNull()
            it.eventType shouldBe EventType.CONCERT.name
        }
        row("Herbstkonzert des Berliner JugendJazzOrchester").let {
            it.genre shouldBe "Jazz Orchester"
            it.eventType shouldBe EventType.CONCERT.name
        }
        row("Berlin Songwood Sessions").genre shouldBe "Singer-Songwriter"
    }

    @Test
    fun `types comedy and Kabarett first, then stage formats before music`() {
        genreType("Musikkabarett") shouldBe EventType.COMEDY.name
        genreType("Kabarett") shouldBe EventType.COMEDY.name
        genreType("Video Cabaret") shouldBe EventType.COMEDY.name
        genreType("Comedy/Puppenspiel") shouldBe EventType.COMEDY.name
        genreType("Comedy-Theater") shouldBe EventType.COMEDY.name
        genreType("Türkische Comedy") shouldBe EventType.COMEDY.name
        genreType("Autorinnen Lesung") shouldBe EventType.READING.name
        genreType("Jazz & Poetry") shouldBe EventType.READING.name
        genreType("Filmpremiere & Crossover-Performance") shouldBe EventType.SCREENING.name
        genreType("Singer Songwriter") shouldBe EventType.CONCERT.name
        genreType("Liedermacher") shouldBe EventType.CONCERT.name
        genreType("Konzert & Tanz") shouldBe EventType.CONCERT.name
        genreType("Music & Dance") shouldBe EventType.CONCERT.name
        genreType("Mitsing-Abend") shouldBe EventType.CONCERT.name
        genreType("Bergwelt-Multivisionsvortrag") shouldBe EventType.READING.name
        genreType("A Capella") shouldBe EventType.CONCERT.name
        genreType("A Cappella") shouldBe EventType.CONCERT.name
        genreType("Clownerie") shouldBe EventType.SHOW.name
        genreType("Clowneskes Theater") shouldBe EventType.SHOW.name
        genreType("Tanz Akrobatik, Neuer Zirkus") shouldBe EventType.SHOW.name
        genreType("Party") shouldBe EventType.PARTY.name
        genreType("Comedy-Party") shouldBe EventType.COMEDY.name
        genreType("Wintermarkt") shouldBe EventType.OTHER.name
        genreType("Infoabend") shouldBe EventType.OTHER.name
        genreType(null) shouldBe EventType.OTHER.name
    }

    @Test
    fun `a Liedermacher night bills the act its title names`() {
        val type = genreType("Liedermacher")
        ufaFabrikArtists("FALK", null, type, "Liedermacher").map { it.name to it.role } shouldBe
            listOf("FALK" to ArtistRole.HEADLINER)
    }

    @Test
    fun `a children's show is priced per child, Kita child or teacher`() {
        childrensPriceLabel(listOf("Kinder", "Erwachsene")) shouldBe "Kinder"
        childrensPriceLabel(listOf("Eintritt", "Erzieher*innen:")) shouldBe "Erzieher*innen"
        childrensPriceLabel(listOf("Eintritt", "Ermäßigt", "Studenten (nur im VVK)")) shouldBe null
    }

    @Test
    fun `types the children's labels as shows, and keeps a children's concert or party its own type`() {
        genreType("Kinder") shouldBe EventType.SHOW.name
        genreType("Kinderoper") shouldBe EventType.SHOW.name
        genreType("Weihnachtsmärchen") shouldBe EventType.SHOW.name
        genreType("Kindertheater") shouldBe EventType.SHOW.name
        genreType("Kinderkonzert") shouldBe EventType.CONCERT.name
        genreType("Kinderparty") shouldBe EventType.PARTY.name
        genreType("Kooperationsabend") shouldBe EventType.OTHER.name
    }

    @Test
    fun `prices a children's show by the adult ticket, else the child's, never a group rate`() {
        childrensAdmission(mapOf("Kinder" to BigDecimal("8.00"), "Erwachsene" to BigDecimal("12.00"))) shouldBe BigDecimal("12.00")
        childrensAdmission(mapOf("Kinder (bis 15 J.)" to BigDecimal("10.00"))) shouldBe BigDecimal("10.00")
        childrensAdmission(mapOf("Kita-Kind" to BigDecimal("5.00"), "Erzieher*innen" to BigDecimal("0.00"))).shouldBeNull()
    }

    @Test
    fun `leaves no children's show of the fixtures untyped or unpriced`() {
        val children = (october + month("ufafabrik-program-202611.html") + month("ufafabrik-program-202612.html")).filter { it.isForChildren }
        // An `Infotainment` talk for Kitas is no show, and stays OTHER
        children.filter { it.eventType == EventType.OTHER.name }.map { it.title } shouldBe listOf("Verheldet")
        children.filter { it.pricePresale == null || it.priceBoxOffice == null }.map { it.title }.shouldBeEmpty()
    }

    @Test
    fun `reads the price of each children's price shape, and keeps Eintritt where the house prints one`() {
        val november = month("ufafabrik-program-202611.html")
        val december = month("ufafabrik-program-202612.html")
        val razzzelbande = november.first { it.title == "Die Razzzelbande" }
        razzzelbande.eventType shouldBe EventType.SHOW.name
        razzzelbande.pricePresale shouldBe BigDecimal("16.00")
        razzzelbande.priceBoxOffice shouldBe BigDecimal("16.00")
        november.first { it.title.startsWith("Hänsel und Gretel") }.pricePresale shouldBe BigDecimal("15.00")
        november.first { it.title.startsWith("Jochen Falck") }.let {
            it.eventType shouldBe EventType.COMEDY.name
            it.pricePresale shouldBe BigDecimal("13.00")
        }
        october.first { it.title == "TurTurTheater" }.pricePresale shouldBe BigDecimal("13.00")
        october.single { it.title == "Verheldet" }.pricePresale shouldBe BigDecimal("9.00")
        december.first { it.title.startsWith("The Funky Monkeys") }.pricePresale shouldBe BigDecimal("28.00")
    }

    @Test
    fun `prices a row that names its own tiers by the lowest, and names every tier`() {
        val week = month("ufafabrik-spielplan-2026-11-24.html")
        week.single { it.title == "EUROPIANTUR 2026" }.let {
            it.pricePresale shouldBe BigDecimal("38.50")
            it.priceBoxOffice.shouldBeNull()
            it.priceNote shouldBe "VIP 44,00 € · General 38,50 €"
        }
        week.single { it.title == "20 Jahre The Incredible Herrengedeck" }.let {
            it.pricePresale shouldBe BigDecimal("10.00")
            it.priceNote shouldBe "Pay what you can 20,00 € / 15,00 € / 10,00 €"
        }
        // `Eintritt` beside `Ermäßigt` and `Studenten (nur im VVK)` keeps its one figure and no note
        week.filter { it.priceNote == null }.map { it.title to it.pricePresale } shouldBe
            listOf(
                "ZweitZeuge - Opa war ein Nazi" to BigDecimal("24.00"),
                "Scéalta" to BigDecimal("27.00"),
                "Café am Nil" to BigDecimal("30.00"),
                "Liebe? Krieg!" to BigDecimal("21.00"),
                "Café am Nil" to BigDecimal("30.00"),
                "Hänsel und Gretel - Ein musikalisches Märchen nach Engelbert Humperdinck" to BigDecimal("15.00")
            )
        week.filter { it.priceNote == null }.forEach { it.priceBoxOffice shouldBe it.pricePresale }
        (october + month("ufafabrik-program-202611.html") + month("ufafabrik-program-202612.html")).mapNotNull { it.priceNote }.shouldBeEmpty()
    }

    @Test
    fun `a concession or a children's group rate is never a tier`() {
        namedTiers(listOf("VIP" to BigDecimal("44.00"), "Ermäßigt" to BigDecimal("30.00"), "Studenten (nur im VVK)" to BigDecimal("12.00"))) shouldBe
            listOf("VIP" to BigDecimal("44.00"))
        namedTiers(listOf("Kita-Kind" to BigDecimal("5.00"), "Erzieher*innen:" to BigDecimal("0.00"))).shouldBeNull()
        namedTiers(listOf("Ermäßigt" to BigDecimal("15.00"), "Solidaritätspreis" to null)).shouldBeNull()
        namedTiers(emptyList()).shouldBeNull()
    }

    @Test
    fun `names a repeated tier once and an unlabelled one by its amount`() {
        tierNote(listOf("Pay what you can" to BigDecimal("20.00"), "Pay what you can" to BigDecimal("10.00"))) shouldBe
            "Pay what you can 20,00 € / 10,00 €"
        tierNote(listOf("" to BigDecimal("8"), "Late" to BigDecimal("12.5"))) shouldBe "8,00 € · Late 12,50 €"
    }

    @Test
    fun `an empty month yields nothing`() {
        UfaFabrikMonthPageScraper().scrape(Jsoup.parse("<table></table>", baseUrl)).shouldBeEmpty()
    }

    private fun acts(
        title: String,
        subtitle: String?,
        label: String,
        description: String? = null
    ) = ufaFabrikArtists(title, subtitle, genreType(label), label, description).map { it.name }

    @Test
    fun `bills the accompanist a sing-along's blurb names (event 22847)`() {
        acts("Schalala - Das Mitsingding", null, "Mitsing-Abend", "Begleitet von Stefanie Bonse an der Gitarre und ihrer Pianistin") shouldBe
            listOf("Stefanie Bonse")
    }

    @Test
    fun `bills a show's performer from the subtitle`() {
        acts("Lauscherlounge", "Die \"Sherlock Holmes\"-Mitmach-Hörspiele mit Oliver Rohrbeck", "Live-Hörspiel") shouldBe listOf("Oliver Rohrbeck")
        acts("I am OK", "A video cabaret by martinmarion", "Video Cabaret") shouldBe listOf("martinmarion")
    }

    @Test
    fun `bills a one-word title only where the blurb speaks of its appearance`() {
        acts("Hieronymus", "Die Leiden des alten Wahrsagers", "Comedy-Zauberei", "Bei einem Auftritt von Hieronymus erwartet Sie Humor.") shouldBe
            listOf("Hieronymus")
        acts("Hamlet", null, "Theater", "Hamlet ist ein Stück von Shakespeare.").shouldBeEmpty()
    }

    @Test
    fun `bills a speaker and a duo by the title, and nobody by a hero or the night's own name`() {
        acts("Alexander Huber", "Zeit zum Atmen", "Bergwelt-Multivisionsvortrag", "Alexander Huber ist einer der besten Bergsteiger.") shouldBe
            listOf("Alexander Huber")
        acts("Riedel & Meister", "Gute Momente", "Lesebühne/Liedermacher") shouldBe listOf("Riedel & Meister")
        acts("Rabe Socke – ALLES WIEDER BESTE FREUNDE", "Kammerpuppenspiele Bielefeld", "Kinderpuppentheater").shouldBeEmpty()
        acts("ST. PATRICK´S MUSIC & DANCE", "Irish Super Night", "Music & Dance").shouldBeEmpty()
    }

    private fun row(
        title: String,
        label: String
    ) = UfaFabrikMonthPageScraper().scrape(
        Jsoup.parse(
            """<table><tr><td class="current-month"><time datetime="2027-03-05T00:00:00Z"></time><ul><li class="calendar-view-day__row">
            <div class="views-field-title"><a href="/veranstaltung/1/x">$title</a></div><div class="views-field-field-genre">$label</div>
            </li></ul></td></tr></table>""",
            baseUrl
        )
    )

    @Test
    fun `marks a row without prices for children by its label (event 22830)`() {
        row("Rabe Socke", "Kinderpuppentheater").single().isForChildren shouldBe true
        row("ZweitZeuge", "Puppentheater").single().isForChildren shouldBe false
    }

    @Test
    fun `a child ticket marks an afternoon show, not an evening one (events 21800, 16224)`() {
        fun isForChildren(
            time: String,
            label: String,
            vararg prices: String
        ) = UfaFabrikMonthPageScraper()
            .scrape(
                Jsoup.parse(
                    """<table><tr><td class="current-month"><time datetime="2027-02-26T00:00:00Z"></time><ul><li class="calendar-view-day__row">
                    <div class="views-field-field-time">$time</div><div class="views-field-title"><a href="/veranstaltung/1/x">Ohne Garantie</a></div>
                    <div class="views-field-field-genre">$label</div>${prices.joinToString("") {
                        """<div class="paragraph--type--event-price"><div class="field--name-field-name">$it</div></div>"""
                    }}</li></ul></td></tr></table>""",
                    baseUrl
                )
            ).single()
            .isForChildren

        isForChildren("19:00", "Theater", "Eintritt", "Kinder (bis 14 J.)") shouldBe false
        isForChildren("18:00", "Konzert", "Erwachsene", "Kinder") shouldBe false
        isForChildren("17:59", "Theater", "Eintritt", "Kinder (bis 14 J.)") shouldBe true
        isForChildren("18:30", "Kinderkonzert", "Kinder") shouldBe true
        isForChildren("18:30", "Theater", "Kinder", "Erzieher*innen") shouldBe true
    }

    @Test
    fun `skips a morning that only Kita groups can book (event 22836)`() {
        row("Der Räuber Hotzenplotz -Für Kitas", "Kinderpuppentheater").shouldBeEmpty()
        month("ufafabrik-program-202612.html").filter { it.title.endsWith("Für Kitas") }.shouldBeEmpty()
    }
}
