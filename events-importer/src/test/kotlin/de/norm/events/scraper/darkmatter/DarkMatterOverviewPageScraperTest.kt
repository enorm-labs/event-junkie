package de.norm.events.scraper.darkmatter

import de.norm.events.event.EventType
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate

class DarkMatterOverviewPageScraperTest {
    private val scraper = DarkMatterOverviewPageScraper()
    private val baseUrl = "https://www.darkmatter.berlin/programm"
    private val events = scraper.scrape(fixtureDocument("darkmatter/darkmatter-programm.html", baseUrl), baseUrl)

    @Test
    fun `reads the dated run and leaves out the permanent collection and the archive teaser`() {
        events shouldHaveSize 1
    }

    @Test
    fun `reads a run as one exhibition from opening to closing day`() {
        val run = events.single()

        run.title shouldBe "WINTERLIGHTS"
        run.eventType shouldBe EventType.EXHIBITION.name
        run.eventDate shouldBe LocalDate.of(2026, 11, 4)
        run.endDate shouldBe LocalDate.of(2027, 2, 14)
        run.startTime.shouldBeNull()
        run.sourceUrl shouldBe "https://www.darkmatter.berlin/winterlights-26"
        run.sourceId shouldBe "dark_matter:winterlights-26"
        run.ticketUrl shouldBe "https://www.darkmatter.berlin/tickets"
        run.imageUrl shouldBe
            "https://static.wixstatic.com/media/7e619e_54fcd55385664b2db6c0dd8b29a2a658~mv2.jpg/v1/fit/w_1600,h_1600,q_90/7e619e_54fcd55385664b2db6c0dd8b29a2a658~mv2.jpg"
        run.description!! shouldStartWith "Für viele Berliner ist es längst zu einer liebgewonnenen Weihnachtstradition geworden"
    }

    @Test
    fun `reads every entry of the archive that names a day and skips the series dated by months`() {
        val archiveUrl = "https://www.darkmatter.berlin/past-events"
        val archive = scraper.scrape(fixtureDocument("darkmatter/darkmatter-past-events.html", archiveUrl), archiveUrl)

        archive.map { it.title } shouldContainExactly
            listOf(
                "FOREST SEASONS",
                "FOREST WINTERLIGHTS 2025",
                "SKALAR: Reflections on Light & Sound",
                "WINTERLIGHTS '24",
                "FLOW @ SOMMERLIGHTS '24",
                "WINTERLIGHTS '23",
                "LIVE @ WINTERLIGHTS '23",
                "TENSOR @ SOMMERLIGHTS '23",
                "SOMMERLIGHTS '22",
                "VŌX (KONZERT)",
                "CYBERESQUE x DARK MATTER",
                "WINTERLIGHTS '21"
            )
        archive.filter { it.endDate != null }.map { it.eventType }.toSet() shouldBe setOf(EventType.EXHIBITION.name)
        archive.first { it.title == "WINTERLIGHTS '21" }.endDate shouldBe LocalDate.of(2021, 12, 23)
    }

    @Test
    fun `types a single day as a night and keys one without a page by its date and title`() {
        val archiveUrl = "https://www.darkmatter.berlin/past-events"
        val archive = scraper.scrape(fixtureDocument("darkmatter/darkmatter-past-events.html", archiveUrl), archiveUrl)

        val concert = archive.first { it.title == "VŌX (KONZERT)" }
        concert.eventType shouldBe EventType.CONCERT.name
        concert.eventDate shouldBe LocalDate.of(2022, 7, 19)
        concert.endDate.shouldBeNull()
        concert.sourceId shouldBe "dark_matter:vox"

        val pageless = archive.first { it.title == "LIVE @ WINTERLIGHTS '23" }
        pageless.eventType shouldBe EventType.CONCERT.name
        pageless.sourceUrl shouldBe archiveUrl
        pageless.sourceId shouldBe "dark_matter:2023-12-16-live-winterlights-23"

        val untyped = archive.first { it.title == "CYBERESQUE x DARK MATTER" }
        untyped.eventType shouldBe EventType.OTHER.name
        untyped.typeIsFallback shouldBe true
    }

    @Test
    fun `reads the date spellings of the archive`() {
        parseRunDates("04. NOV 2026 - 14. FEB 2027") shouldBe (LocalDate.of(2026, 11, 4) to LocalDate.of(2027, 2, 14))
        parseRunDates("28. MÄRZ - 28. SEPTEMBER 2025") shouldBe (LocalDate.of(2025, 3, 28) to LocalDate.of(2025, 9, 28))
        parseRunDates("08. NOV 2024 - 05. JAN 2025") shouldBe (LocalDate.of(2024, 11, 8) to LocalDate.of(2025, 1, 5))
        parseRunDates("16. NOV - 7. JAN 2024") shouldBe (LocalDate.of(2023, 11, 16) to LocalDate.of(2024, 1, 7))
        parseRunDates("16. DEZEMBER 2023") shouldBe (LocalDate.of(2023, 12, 16) to null)
        parseRunDates("17 NOV - 23 DEZ 2021") shouldBe (LocalDate.of(2021, 11, 17) to LocalDate.of(2021, 12, 23))
        parseRunDates("04 NOV 2026 - 14 FEB 2027") shouldBe (LocalDate.of(2026, 11, 4) to LocalDate.of(2027, 2, 14))
        parseRunDates("28 MARCH - 28 SEPTEMBER 2025") shouldBe (LocalDate.of(2025, 3, 28) to LocalDate.of(2025, 9, 28))
        parseRunDates("MAI + SEPTEMBER 2025").shouldBeNull()
        parseRunDates("NOVEMBER - DEZEMBER\u00A0 2024").shouldBeNull()
    }

    @Test
    fun `keys the English site's blurb by the same sourceId`() {
        val englishUrl = "https://en.darkmatter.berlin/programm"
        val english = scraper.descriptions(fixtureDocument("darkmatter/darkmatter-programm-en.html", englishUrl))

        english.keys shouldBe setOf("dark_matter:winterlights-26")
        english.getValue("dark_matter:winterlights-26")!! shouldStartWith "For many Berliners"
    }

    @Test
    fun `a page without dated runs is empty`() {
        scraper.scrape(Jsoup.parse("<section class=\"wixui-column-strip\"><h2>KOLLEKTION</h2></section>", baseUrl), baseUrl).shouldBeEmpty()
    }
}
