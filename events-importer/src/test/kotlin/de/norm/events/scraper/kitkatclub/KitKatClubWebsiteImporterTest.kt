package de.norm.events.scraper.kitkatclub

import de.norm.events.common.BERLIN
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.ZonedDateTime

class KitKatClubWebsiteImporterTest {
    private val apiClient: ApiClient = mockk()
    private val clock = Clock.fixed(ZonedDateTime.of(2026, 12, 1, 12, 0, 0, 0, BERLIN).toInstant(), BERLIN)
    private val importer = KitKatClubWebsiteImporter(apiClient, clock)
    private val url = "https://kitkatclub.org/Community/Eventkalender/api/events.php"
    private val request = "$url?from=2026-12-01&to=2027-06-01"

    @Test
    fun `asks for 26 weeks of nights and points each at the calendar page`() =
        runTest {
            coEvery { apiClient.fetchJson(request) } returns fixtureText("kitkatclub/kitkatclub-events.json")

            val result = importer.importEvents(url)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 39
            result.events.first().sourceUrl shouldBe "https://kitkatclub.org/Community/Eventkalender/Events.html#kalender-2026-12"
            result.etag.shouldBeNull()
        }

    @Test
    fun `fails the run when the site answers its error page`() =
        runTest {
            coEvery { apiClient.fetchJson(request) } returns """<h2 align="center"><br><br>Sorry - ein Fehler ist aufgetreten :-(</h2>"""

            shouldThrow<IllegalStateException> { importer.importEvents(url) }
        }

    @Test
    fun `the listing is not the whole programme`() {
        importer.listsWholeProgramme shouldBe false
    }
}
