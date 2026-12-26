package de.norm.events.scraper.berlinerfestspiele

import de.norm.events.scraper.fixtureText
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BerlinerFestspieleSitemapTest {
    private val base = "https://www.berlinerfestspiele.de"

    @Test
    fun `the index yields the section sitemaps in scope, without Musikfest, Gropius Bau or the default pages`() {
        BerlinerFestspieleSitemap.sectionSitemaps(fixtureText("berlinerfestspiele/berlinerfestspiele-sitemap.xml")).map { it.first } shouldBe
            listOf("jazzfest-berlin", "maerzmusik", "performing-arts-season", "reflexe-und-reflexionen", "theatertreffen", "treffen-junge-szene")
    }

    @Test
    fun `a section yields its German event pages from the first year on, not the list pages or last year's`() {
        val pages =
            BerlinerFestspieleSitemap.eventPages(fixtureText("berlinerfestspiele/berlinerfestspiele-sitemap-jazzfest-berlin.xml"), "jazzfest-berlin", 2026)

        pages.map { it.url } shouldBe
            listOf(
                "$base/jazzfest-berlin/programm/2026/kalender/otomo-yoshihide-new-jazz-quintet",
                "$base/jazzfest-berlin/programm/2026/kalender/artist-talk-29-10"
            )
    }
}
