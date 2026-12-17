package de.norm.events.scraper.stadtklubhaushennigsdorf

import de.norm.events.scraper.HtmlFetcher
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.IOException
import java.math.BigDecimal

class StadtklubhausHennigsdorfWebsiteImporterTest {
    @Test
    fun `importEvents reads the calendar and fills each row from its event page`() =
        runTest {
            val fetcher: HtmlFetcher = mockk()
            coEvery { fetcher.fetchDocument(any()) } throws IOException("not stubbed")
            stubFetcher(
                LISTING_URL to "stadtklubhaushennigsdorf/stadtklubhaus-calendar.html",
                LACHNACHT_URL to "stadtklubhaushennigsdorf/lachnacht.html",
                fetcher = fetcher
            )

            val result = StadtklubhausHennigsdorfWebsiteImporter(fetcher).importEvents(LISTING_URL)

            result.shouldBeInstanceOf<ImportResult.Success>()
            result.events shouldHaveSize 17
            result.events.single { it.sourceUrl == LACHNACHT_URL }.pricePresale shouldBe BigDecimal("28.00")
        }

    private companion object {
        const val LISTING_URL = "https://www.hennigsdorf.de/Stadtleben/Veranstaltungen/index.php?object=tx%2C3590.4.1&ModID=11&vo=ID%3A1101.193.1"
        const val LACHNACHT_URL = "https://www.hennigsdorf.de/Stadtleben/Veranstaltungen/8-Hennigsdorfer-Lachnacht.php?ModID=11&FID=3590.839.1"
    }
}
