package de.norm.events.scraper.ballhausspandau

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureDocument
import de.norm.events.scraper.fixtureText
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.IOException

class BallhausSpandauWebsiteImporterTest {
    private val htmlFetcher: HtmlFetcher = mockk()
    private val sourceUrl = "https://ballhaus-spandau.club/events/"
    private val ajaxUrl = "https://ballhaus-spandau.club/wp-admin/admin-ajax.php"

    @Test
    fun `posts the widget's form, reads every event page, and flags a page that fails`() =
        runTest {
            val form = slot<Map<String, String>>()
            coEvery { htmlFetcher.postForm(ajaxUrl, capture(form)) } returns fixtureText("ballhausspandau/ballhaus-spandau-listing.html")
            coEvery { htmlFetcher.fetchDocument(any()) } answers {
                val url = firstArg<String>()
                if (url.endsWith("/jukebox-19-02-2027/")) throw IOException("boom")
                fixtureDocument("ballhausspandau/ballhaus-spandau-event-80er-party.html", url)
            }

            val result = BallhausSpandauWebsiteImporter(htmlFetcher).importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 12
            result.etag.shouldBeNull()
            result.complete shouldBe true
            form.captured["action"] shouldBe "tc_filter_events"
            form.captured["tc_show_past_events"] shouldBe ""
            result.events.single { it.sourceId == "ballhaus_spandau:jukebox-19-02-2027" }.detailUnavailable shouldBe true
            coVerify(exactly = 12) { htmlFetcher.fetchDocument(any()) }
        }
}
