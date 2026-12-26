package de.norm.events.scraper.berlinerfestspiele

import de.norm.events.common.BERLIN
import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.stubFetcher
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant

class BerlinerFestspieleWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val clock = Clock.fixed(Instant.parse("2026-10-01T10:00:00Z"), BERLIN)
    private val importer = BerlinerFestspieleWebsiteImporter(htmlFetcher, clock)
    private val base = "https://www.berlinerfestspiele.de"
    private val dir = "berlinerfestspiele"

    private fun section(name: String) = "$base/sitemap.xml?type=pages&nodePath=$name"

    @BeforeEach
    fun setUp() {
        stubFetcher(
            "$base/sitemap.xml" to "$dir/berlinerfestspiele-sitemap.xml",
            section("jazzfest-berlin") to "$dir/berlinerfestspiele-sitemap-jazzfest-berlin.xml",
            section("theatertreffen") to "$dir/berlinerfestspiele-sitemap-theatertreffen.xml",
            section("maerzmusik") to "$dir/berlinerfestspiele-sitemap-maerzmusik.xml",
            "$base/jazzfest-berlin/programm/2026/kalender/otomo-yoshihide-new-jazz-quintet" to "$dir/berlinerfestspiele-jazzfest-otomo-yoshihide.html",
            "$base/jazzfest-berlin/programm/2026/kalender/artist-talk-29-10" to "$dir/berlinerfestspiele-jazzfest-artist-talk.html",
            "$base/theatertreffen/programm/2026/10-inszenierungen/mephisto" to "$dir/berlinerfestspiele-theatertreffen-mephisto.html",
            "$base/maerzmusik/programm/2026/kalender/11000-saiten" to "$dir/berlinerfestspiele-maerzmusik-11000-saiten.html",
            fetcher = htmlFetcher
        )
        listOf("treffen-junge-szene", "performing-arts-season", "reflexe-und-reflexionen").forEach {
            coEvery { htmlFetcher.fetchHtml(section(it)) } returns fixtureText("$dir/berlinerfestspiele-sitemap-empty.xml")
        }
    }

    @Test
    fun `reads this year's event pages of the festivals in scope and keeps the performances at the Haus`() =
        runTest {
            val result = importer.importEvents("$base/")

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.map { it.title } shouldBe listOf("Otomo Yoshihide New Jazz Quintet", "Artist Talk")
            result.complete shouldBe true
            coVerify(exactly = 0) { htmlFetcher.fetchHtml(section("musikfest-berlin")) }
            coVerify(exactly = 0) { htmlFetcher.fetchHtml(section("gropius-bau")) }
            coVerify(exactly = 4) { htmlFetcher.fetchDocument(any()) }
        }

    @Test
    fun `an event page that fails keeps the others and reports the run incomplete`() =
        runTest {
            val talk = "$base/jazzfest-berlin/programm/2026/kalender/artist-talk-29-10"
            coEvery { htmlFetcher.fetchDocument(talk) } throws HttpFetchException(503, talk)

            val result = importer.importEvents("$base/")

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events.map { it.title } shouldBe listOf("Otomo Yoshihide New Jazz Quintet")
            result.complete shouldBe false
        }

    @Test
    fun `a section sitemap that fails fails the run, so no festival's events look stale`() =
        runTest {
            coEvery { htmlFetcher.fetchHtml(section("theatertreffen")) } throws HttpFetchException(503, section("theatertreffen"))

            shouldThrow<HttpFetchException> { importer.importEvents("$base/") }
        }
}
