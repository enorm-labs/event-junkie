package de.norm.events.scraper.theaterjaro

import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.stubFetcher
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

class TheaterJaroWebsiteImporterTest {
    private val sourceUrl = "https://www.theater-jaro.de/spielplan/"
    private val frauSchaum = "https://www.theater-jaro.de/stuecke/frau-schaum-und-ein-dinosaurier-unterm-weihnachtsbaum/"
    private val kamel = "https://www.theater-jaro.de/stuecke/das-fliegende-kamel/"
    private val mokito = "https://www.theater-jaro.de/stuecke/mokito-und-der-papagei/"
    private val htmlFetcher =
        stubFetcher(
            sourceUrl to "theaterjaro/theaterjaro-spielplan.html",
            frauSchaum to "theaterjaro/theaterjaro-stueck-frau-schaum.html",
            kamel to "theaterjaro/theaterjaro-stueck-das-fliegende-kamel.html",
            mokito to "theaterjaro/theaterjaro-stueck-mokito.html"
        ).also { fetcher ->
            coEvery { fetcher.fetchDocument(match { it !in setOf(sourceUrl, frauSchaum, kamel, mokito) }) } answers
                { Jsoup.parse("<html><body></body></html>", firstArg<String>()) }
        }
    private val importer = TheaterJaroWebsiteImporter(htmlFetcher)

    @Test
    fun `reads each play page once for its subtitle, text, photo and running time`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val show = result.events.first { it.sourceUrl == frauSchaum }
            show.subtitle shouldBe "Ein Puppen- und Schauspiel für Kinder von 3-8 Jahren mit Musik"
            show.description.shouldNotBeNull() shouldStartWith "Es ist Weihnachten."
            show.description.shouldNotBeNull() shouldNotContain "Berliner Abendblatt"
            show.imageUrl shouldBe "https://www.theater-jaro.de/site/assets/files/1037/susann_2018.jpg"
            show.endDate shouldBe LocalDate.of(2026, 12, 24)
            show.endTime shouldBe LocalTime.of(12, 25)
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(frauSchaum) }

            val kamelShows = result.events.filter { it.sourceUrl == kamel }
            kamelShows.forEach { it.endTime shouldBe it.startTime?.plusMinutes(45) }
            coVerify(exactly = 1) { htmlFetcher.fetchDocument(kamel) }
        }

    @Test
    fun `reads a newer play page, with its photo in a feature box and subheadings in the text`() =
        runTest {
            val result = importer.importEvents(sourceUrl)

            result.shouldBeInstanceOf<ImportResult.Success>()
            val show = result.events.first { it.sourceUrl == mokito }
            show.imageUrl shouldBe "https://www.theater-jaro.de/site/assets/files/3917/20260714_162657_resized_1.jpg"
            val text = show.description.shouldNotBeNull()
            text shouldStartWith "„So klug sind Papageien“"
            text shouldContain "ist inspiriert von einer wahren Geschichte"
            text shouldNotContain "Das Team"
            show.endTime shouldBe null
        }
}
