package de.norm.events.scraper.orangerieoranienburg

import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.fixtureText
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class OrangerieOranienburgWebsiteImporterTest {
    private val sourceUrl = "https://www.oranienburg-erleben.de/orangerie/"
    private val api = "https://www.oranienburg-erleben.de/wp-json/wp/v2/"
    private val pages =
        mapOf(
            "krimi-dinner-adel-vergiftet" to "krimi-dinner-adel-vergiftet.html",
            "magie-der-travestie-die-nacht-der-ikonen" to "magie-der-travestie.html",
            "roland-jankowsky-liest-over-is-back" to "roland-jankowsky-liest.html",
            "festliches-weihnachtskonzert" to "festliches-weihnachtskonzert.html"
        ).mapKeys { (slug, _) -> "https://www.oranienburg-erleben.de/event/$slug/" }

    @Test
    fun `importEvents lists the events of every Orangerie location term and reads each page`() =
        runTest {
            val apiClient: ApiClient = mockk()
            coEvery { apiClient.fetchJson("${api}event-location-name?search=orangerie&per_page=100&_fields=id,name") } returns
                fixtureText("orangerieoranienburg/location-terms.json")
            coEvery { apiClient.fetchJson("${api}event?event-location-name=1338,1470,1524,1471&per_page=100&_fields=link") } returns
                pages.keys.joinToString(",", "[", "]") { """{"link":"$it"}""" }
            val htmlFetcher = stubFetcher(*pages.map { (url, file) -> url to "orangerieoranienburg/$file" }.toTypedArray())

            val result = OrangerieOranienburgWebsiteImporter(apiClient, htmlFetcher).importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.complete shouldBe true
            result.events.map { it.title } shouldContainExactlyInAnyOrder
                listOf("Krimi-Dinner „Adel vergiftet“", "Magie der Travestie – Die Nacht der Ikonen", "Roland Jankowsky liest… – Over is back")
        }

    @Test
    fun `a location term is this house only when it names the Orangerie in Oranienburg or the Schlosspark`() {
        OrangerieOranienburgWebsiteImporter.isOrangerieOranienburg("Orangerie in Schlosspark") shouldBe true
        OrangerieOranienburgWebsiteImporter.isOrangerieOranienburg("Orangerie Oranienburg") shouldBe true
        OrangerieOranienburgWebsiteImporter.isOrangerieOranienburg("Schloss und Gut Liebenberg") shouldBe false
    }
}
