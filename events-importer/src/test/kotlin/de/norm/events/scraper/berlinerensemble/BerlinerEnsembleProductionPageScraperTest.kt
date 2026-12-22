package de.norm.events.scraper.berlinerensemble

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class BerlinerEnsembleProductionPageScraperTest {
    private val scraper = BerlinerEnsembleProductionPageScraper()

    private fun event(
        title: String,
        type: EventType,
        artists: List<ScrapedArtist> = emptyList()
    ) = ScrapedEvent(
        title = title,
        eventType = type.name,
        eventDate = LocalDate.of(2027, 1, 15),
        sourceUrl = "https://www.berliner-ensemble.de/inszenierung/x",
        sourceId = "berliner_ensemble:x",
        artists = artists
    )

    @Test
    fun `reads the Besetzung and not the Regieteam (event 20691)`() {
        val page =
            """
            <div id="cast" class="s-role-person-list-toggle__panel"><ul class="row">
            <li><div class="text-center mb-2 s-h4"><a href="/steffen-seibert">Steffen Seibert</a></div><div></div></li>
            <li><div class="text-center mb-2 s-h4"><a href="/robert-habeck">Robert Habeck</a></div><div></div></li></ul></div>
            <div id="team" class="s-role-person-list-toggle__panel"><ul class="row">
            <li><span class="s-h4"><a href="/x">Naemi Friedmann</a></span><span>Regie</span></li></ul></div>
            """.trimIndent()

        scraper.cast(Jsoup.parse(page)) shouldContainExactly listOf(ScrapedArtist(name = "Steffen Seibert"), ScrapedArtist(name = "Robert Habeck"))
    }

    @Test
    fun `drops a note after the name and bills a moderator as a guest`() {
        val page =
            """
            <div id="cast"><ul class="row">
            <li><div class="s-h4">Bakr Khleifi (Live-Musik)</div><div><div class="s-copy-l">Musik</div></div></li>
            <li><div class="s-h4"><a href="/shila-behjat">Shila Behjat</a></div><div><div class="s-copy-l"> Moderation </div></div></li></ul></div>
            """.trimIndent()

        scraper.cast(Jsoup.parse(page)) shouldContainExactly
            listOf(ScrapedArtist(name = "Bakr Khleifi"), ScrapedArtist(name = "Shila Behjat", role = ArtistRole.GUEST))
    }

    @Test
    fun `bills a series host the title names by surname before the listing's guest (event 20688)`() {
        val description = "Seit 2023 spricht der Publizist und Philosoph Michel Friedman regelmäßig mit Gästen."
        val reading = event("Friedman im Gespräch: Auschwitz", EventType.READING, listOf(ScrapedArtist(name = "Matthias Brandt", titleDerived = true)))

        BerlinerEnsembleProduction(description, null).applyTo(reading).artists shouldContainExactly
            listOf(ScrapedArtist(name = "Michel Friedman", titleDerived = true), ScrapedArtist(name = "Matthias Brandt", titleDerived = true))
    }

    @Test
    fun `leaves a play without artists, whatever its cast (event 20710)`() {
        val play = event("Aufzeichnungen aus dem Kellerloch", EventType.SHOW)

        BerlinerEnsembleProduction(null, null, listOf(ScrapedArtist(name = "Oliver Kraushaar"))).applyTo(play).artists.shouldBeEmpty()
    }

    @Test
    fun `removes the period typed again after the last sentence (event 20710)`() {
        val page =
            """
            <div class="s-description-toggle__panel"><div class="s-text-long">
            <p>Was nun? A man in the 3. Akt waits...</p><p>He lives within the abysses of society. .&nbsp;</p><p>&nbsp;</p></div></div>
            """.trimIndent()

        val text = scraper.description(Jsoup.parse(page)).orEmpty()

        text shouldEndWith "within the abysses of society."
        text.lines().first() shouldBe "Was nun? A man in the 3. Akt waits..."
    }
}
