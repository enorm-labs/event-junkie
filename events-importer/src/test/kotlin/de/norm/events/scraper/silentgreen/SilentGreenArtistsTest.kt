package de.norm.events.scraper.silentgreen

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class SilentGreenArtistsTest {
    private fun actsOf(title: String) = silentGreenArtists(title, "CONCERT").map { it.name }

    @Test
    fun `drops a series set off by an en dash in front of several acts`() {
        // 23 October 2026.
        actsOf("HALF LIGHT – Abul Mogard, Marja de Sanctis, Rafael Anton Irisarri, Concepción Huerta") shouldContainExactly
            listOf("Abul Mogard", "Marja de Sanctis", "Rafael Anton Irisarri", "Concepción Huerta")
    }

    @Test
    fun `drops the house series named after the act`() {
        // 26 and 27 September 2026.
        actsOf("Current 93 + Reg Meuross – Sonic Morgue") shouldContainExactly listOf("Current 93", "Reg Meuross")
    }

    @Test
    fun `bills the lead of a colon title only when the sub-line names it too`() {
        // 31 August 2026, stored as an act until V167 (#3415).
        actsOf("The I in the Mirror: Reflection").shouldBeEmpty()
        silentGreenArtists("The I in the Mirror: Reflection", "CONCERT", "silent green präsentiert").shouldBeEmpty()
        silentGreenArtists("Hanno Leichtmann: OSCILLAZIONI", "CONCERT", "Hanno Leichtmann live mit Ensemble").map { it.name } shouldContainExactly
            listOf("Hanno Leichtmann")
        // Several acts after the colon still lose the series in front of them.
        actsOf("Psychic Liberation Night: Niloofar Asghary + Júlia Koffler") shouldContainExactly listOf("Niloofar Asghary", "Júlia Koffler")
    }

    @Test
    fun `reads the players of a Mit line, without a bracketed instrument, and only at the start of a line`() {
        silentGreenPerformers("Mit: Anna Holm (Cello), Ben Kurz und Cleo Marx.").map { it.name } shouldContainExactly
            listOf("Anna Holm", "Ben Kurz", "Cleo Marx")
        silentGreenPerformers("Ein Konzert mit: Anna Holm").shouldBeEmpty()
        silentGreenPerformers(null).shouldBeEmpty()
    }

    @Test
    fun `reads a festival's Mit dabei list split at its dots, without the closing u v m (event 10692)`() {
        silentGreenPerformers("Mit dabei: Mo Amjahid · Aida Baghernejad · Kübra Beydaş · Mirjam Zadoff u.v.m.").map { it.name } shouldContainExactly
            listOf("Mo Amjahid", "Aida Baghernejad", "Kübra Beydaş", "Mirjam Zadoff")
    }

    @Test
    fun `cuts a festival's list at its u v m, with the link sentence after it (event 10692)`() {
        val details =
            SilentGreenDetailPageScraper()
                .scrape(
                    fixtureDocument(
                        "silentgreen/silentgreen-detail-frohes-festival.html",
                        "https://www.silent-green.net/programm/detail/frohes-festival-das-festival-fuer-literatur-politik-1"
                    )
                ).shouldNotBeNull()
        val names = silentGreenPerformers(details.description).map { it.name }

        names.last() shouldBe "Mirjam Zadoff"
        names.filter { "Programm" in it }.shouldBeEmpty()
    }

    @Test
    fun `cuts a Mit list at uvm or und viele mehr wherever it falls, in any case`() {
        silentGreenPerformers("Mit dabei: Kevin Kühnert · Mirjam Zadoff uvm. Zum Programm des Festivals geht es hier").map { it.name } shouldContainExactly
            listOf("Kevin Kühnert", "Mirjam Zadoff")
        silentGreenPerformers("Mit dabei: Kevin Kühnert · Mirjam Zadoff und viele mehr").map { it.name } shouldContainExactly
            listOf("Kevin Kühnert", "Mirjam Zadoff")
        silentGreenPerformers("Mit: Kevin Kühnert, Mirjam Zadoff U.V.M.").map { it.name } shouldContainExactly
            listOf("Kevin Kühnert", "Mirjam Zadoff")
        // A name that only starts with the letters is not the marker.
        silentGreenPerformers("Mit: Uvma Holm, Ben Kurz").map { it.name } shouldContainExactly listOf("Uvma Holm", "Ben Kurz")
    }

    @Test
    fun `ends a Mit list at its first sentence, and not at an initial (event 13346)`() {
        silentGreenPerformers("Mit: Batool Abu Akleen, Maha El Hissy & Husam Maarouf. Mit Musik von Cham Saloum.").map { it.name } shouldContainExactly
            listOf("Batool Abu Akleen", "Maha El Hissy", "Husam Maarouf")
        silentGreenPerformers("Mit: Audrey Chen und C. Spencer Yeh.").map { it.name } shouldContainExactly listOf("Audrey Chen", "C. Spencer Yeh")
    }

    @Test
    fun `bills the names under a bare Mit label, without their role, and not the title (event 17348)`() {
        val title = "WiegenKlang – Nachtlieder (Elternzeitkonzert)"
        val details =
            SilentGreenDetailPageScraper()
                .scrape(
                    Jsoup.parse(
                        """<div class="news-detail"><div class="ce-bodytext">""" +
                            """<p><strong>WiegenKlang Elternzeitkonzert: Nachtlieder – Chopin Nocturnes und Lieder</strong><br /><br />""" +
                            """<strong>Mit:</strong><br />Franziska Buchners | Gesang und Moderation<br />Lion Hinnrichs | Klavier</p>""" +
                            """<p>Die Mezzosopranistin Franziska Buchner und der Pianist Lion Hinnrichs spielen Nocturnes.</p></div></div>"""
                    )
                ).shouldNotBeNull()
        val row =
            ScrapedEvent(
                title = title,
                eventType = "CONCERT",
                eventDate = LocalDate.of(2027, 1, 12),
                sourceUrl = "https://www.silent-green.net/programm/detail/wiegenklang-nachtlieder-elternzeitkonzert",
                sourceId = "silent_green:2027-01-12-wiegenklang-nachtlieder-elternzeitkonzert",
                artists = listOf(ScrapedArtist(name = title, role = ArtistRole.HEADLINER))
            )

        val artists = details.applyTo(row).artists

        artists.map { it.name } shouldContainExactly listOf("Franziska Buchners", "Lion Hinnrichs")
        artists.map { it.role }.distinct() shouldContainExactly listOf(ArtistRole.HEADLINER)
    }

    @Test
    fun `ends a bare Mit list at its paragraph, and reads a Mit dabei label the same way`() {
        silentGreenPerformers("Mit dabei:\nAnna Holm (Cello)\nBen Kurz | Klavier\n\nDer Abend beginnt um acht.").map { it.name } shouldContainExactly
            listOf("Anna Holm", "Ben Kurz")
        silentGreenPerformers("Mit:\n\nDer Abend beginnt um acht.").shouldBeEmpty()
    }

    @Test
    fun `keeps a festival night's acts from the sub-line once its detail page is read (#6840)`() {
        val url = "https://www.silent-green.net/programm/detail/ctm-2027-eroeffnungskonzert"
        val details =
            SilentGreenDetailPageScraper()
                .scrape(fixtureDocument("silentgreen/silentgreen-detail-ctm-eroeffnungskonzert.html", url))
                .shouldNotBeNull()
        val lines = listOf("Rian Treanor with Rotherham Sight & Sound", "Polygonia, Simon Popp")
        val row =
            ScrapedEvent(
                title = "CTM 2027: Eröffnungskonzert",
                eventType = "CONCERT",
                eventDate = LocalDate.of(2027, 1, 22),
                sourceUrl = url,
                sourceId = "silent_green:2027-01-22-ctm-2027-eroeffnungskonzert",
                artists = silentGreenArtists("CTM 2027: Eröffnungskonzert", "CONCERT", lines.joinToString(" "), lines)
            )

        details.applyTo(row).artists.map { it.name } shouldContainExactly
            listOf("Rian Treanor", "Rotherham Sight & Sound", "Polygonia", "Simon Popp")
    }

    private fun concert(title: String) =
        ScrapedEvent(
            title = title,
            subtitle = "guests: Aude Langlois & Felipe Vareschi",
            eventType = "CONCERT",
            eventDate = LocalDate.of(2027, 3, 5),
            sourceUrl = "https://www.silent-green.net/programm/detail/hainbach-presents-vive",
            sourceId = "silent_green:2027-03-05-hainbach-presents-vive",
            artists = listOf(ScrapedArtist(name = "Vive", role = ArtistRole.HEADLINER))
        )

    @Test
    fun `bills the head of a title whose tail the blurb calls an album, with the guests as support`() {
        // #4511, event 12951.
        val details = SilentGreenEventDetails(description = "Mit seinem neuen Album Vive (Seil Records, Oktober 2026) zeigt sich Hainbach")

        val artists = details.applyTo(concert("HAINBACH presents VIVE")).artists

        artists.map { it.name } shouldContainExactly listOf("Hainbach", "Aude Langlois", "Felipe Vareschi")
        artists.map { it.role } shouldContainExactly listOf(ArtistRole.HEADLINER, ArtistRole.SUPPORT, ArtistRole.SUPPORT)
    }

    @Test
    fun `keeps the row's acts when the blurb does not call the tail an album`() {
        val details = SilentGreenEventDetails(description = "Vive tritt zum ersten Mal in Berlin auf.")

        details.applyTo(concert("HAINBACH presents VIVE")).artists.map { it.name } shouldContainExactly listOf("Vive")
    }
}
