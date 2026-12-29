package de.norm.events.scraper.slapd

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class SlapdWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val importer = SlapdWebsiteImporter(htmlFetcher)
    private val homepage = "https://slapd.de/"
    private val embed = "https://slapd.de/_assets/remote/embed/codelet/cspj975k0deeff16/index.html"

    @Test
    fun `follows the embed the homepage names and reads its calendar`() =
        runTest {
            coEvery { htmlFetcher.fetchHtml(homepage) } returns fixtureText("slapd/slapd-home.html")
            coEvery { htmlFetcher.fetchFrame(embed) } returns fixtureDocument("slapd/slapd-calendar.html", embed)

            val result = importer.importEvents(homepage)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 15
            result.etag.shouldBeNull()
        }

    @Test
    fun `a homepage that names no embed fails the run`() =
        runTest {
            coEvery { htmlFetcher.fetchHtml(homepage) } returns "<html><body>Slap'd Berlin</body></html>"

            shouldThrow<IllegalStateException> { importer.importEvents(homepage) }
        }
}
