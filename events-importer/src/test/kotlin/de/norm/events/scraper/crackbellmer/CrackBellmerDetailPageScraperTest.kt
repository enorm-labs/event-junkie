package de.norm.events.scraper.crackbellmer

import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalTime

/**
 * Unit tests for [CrackBellmerDetailPageScraper].
 *
 * The event page contributes a blurb, in two shapes: filled, with the Webflow rich-text editor's
 * zero-width-joiner spacer paragraphs between the real ones, and empty, which is what a bar night or
 * a closed day renders. Some blurbs carry a doors line, read with its free-entry clause, and some a
 * free-entry line of its own. A workshop links its Eventbrite shop.
 */
class CrackBellmerDetailPageScraperTest {
    private val scraper = CrackBellmerDetailPageScraper()
    private val pageUrl = "https://www.crackbellmer.de/events/bad-dad-yr8lk"

    @Test
    fun `reads each spacer line as the blank line between two paragraphs`() {
        val description = scraper.scrapeDescription(fixtureDocument("crackbellmer/crackbellmer-detail-blurb.html", pageUrl))

        description shouldBe
            "We're standing at the peak of summer and if not now, when? Join us on our terrace, in our garden or " +
            "preferably; on our dance floor! The night is neither young nor old, all that matters is our time here " +
            "together. Let's celebrate!\n\n" +
            "Crack Bellmer opens at 19:00, free entry until 22:00 when the DJs start.\n\n" +
            "Come early, stay late, tip the bar!"
        // The spacer paragraphs hold a zero-width joiner, which is not whitespace.
        description!!.shouldNotContain("‍")
    }

    @Test
    fun `keeps paragraphs with no spacer between them as lines, and writes the fake bold letters as bold`() {
        // Event 15834: the venue stresses words in Unicode bold and italic letters.
        val description = scraper.scrapeDescription(blurb("Play your music - 𝗲𝘃𝗲𝗿𝘆 𝗪𝗲𝗱𝗻𝗲𝘀𝗱𝗮𝘆 𝗳𝗿𝗼𝗺 𝟳𝗣𝗠", "‍", "𝗙𝗔𝗤𝘀", "Free entry"))

        description shouldBe "Play your music - **every Wednesday from 7PM**\n\n**FAQs**\nFree entry"
    }

    @Test
    fun `returns null when the page carries no blurb`() {
        scraper.scrapeDescription(fixtureDocument("crackbellmer/crackbellmer-detail-no-blurb.html", pageUrl)).shouldBeNull()
    }

    @Test
    fun `returns null for a page without the event content wrapper`() {
        scraper.scrapeDescription(Jsoup.parse("<html><body><main></main></body></html>", pageUrl)).shouldBeNull()
    }

    @Test
    fun `reads the doors time and the free-entry note from the doors line`() {
        val doors = scraper.scrapeDoors(fixtureDocument("crackbellmer/crackbellmer-detail-doors.html", pageUrl))

        doors shouldBe CrackBellmerDetailPageScraper.DoorsLine(LocalTime.of(19, 0), "Free entry until 22:00")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Door opens at 19:00                          | 19:00",
            "Doors open at 3 pm. Four artists             | 15:00",
            "Doors: 19:00                                 | 19:00",
            "Smut Slam Berlin: IN THE SHADOWS Doors 19:00, slam at 20:00 | 19:00",
            "Doors open at 00:30                          | 00:30",
            "Doors open at 12:30 am                       | 00:30"
        ]
    )
    fun `reads each doors spelling`(
        line: String,
        expected: String
    ) {
        scraper.scrapeDoors(blurb(line))?.time shouldBe LocalTime.parse(expected)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Crack Bellmer opens at 19:00, free entry until 22:00 when the DJs start.",
            "Bar from 7-10pm Tickets at the door from 10pm",
            "Bar from 7 pm Djs from 10 pm Doors: free entry until 10 pm"
        ]
    )
    fun `reads no doors time from a line that states none`(line: String) {
        scraper.scrapeDoors(blurb(line)).shouldBeNull()
    }

    @Test
    fun `returns null for the fixture blurb without a doors line`() {
        scraper.scrapeDoors(fixtureDocument("crackbellmer/crackbellmer-detail-blurb.html", pageUrl)).shouldBeNull()
    }

    @Test
    fun `keeps a doors line without a free-entry clause note-less`() {
        scraper.scrapeDoors(blurb("Doors open at 3 pm. Four artists"))?.freeEntryNote.shouldBeNull()
    }

    @Test
    fun `takes the free-entry clause only from the doors line`() {
        val doors = scraper.scrapeDoors(blurb("FREE ENTRY UNTIL 10 PM", "Doors 19:00, slam at 20:00"))

        doors shouldBe CrackBellmerDetailPageScraper.DoorsLine(LocalTime.of(19, 0), null)
    }

    @Test
    fun `reads a free-entry line that is not on a doors line as the note`() {
        // Event 15834: the line stands in a paragraph of its own, after the FAQ.
        val document = fixtureDocument("crackbellmer/crackbellmer-detail-free-entry.html", pageUrl)

        scraper.scrapeDoors(document).shouldBeNull()
        scraper.scrapeFreeEntryNote(document) shouldBe "Free entry with a 2 € donation on the first drink to support this cute concept"
    }

    @Test
    fun `takes the free-entry sentence, not the whole paragraph, as the note`() {
        // MIT DIR, 2026-12-27: the whole blurb is one paragraph.
        val note = scraper.scrapeFreeEntryNote(blurb("The holiday season is approaching. bar from 7. djs from 10. doors: free entry until 10pm"))

        note shouldBe "doors: free entry until 10pm"
    }

    @Test
    fun `takes the first free-entry paragraph as the note`() {
        scraper.scrapeFreeEntryNote(blurb("Doors 19:00", "Free entry!", "Free admission for members")) shouldBe "Free entry!"
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Doors open at 3 pm. Four artists",
            "Freestyle battle, entry 5 €",
            "Eintritt freiwillig"
        ]
    )
    fun `reads no free-entry note from a blurb that states no free entry`(line: String) {
        scraper.scrapeFreeEntryNote(blurb(line)).shouldBeNull()
    }

    @Test
    fun `reads no free-entry note from a page without a blurb`() {
        scraper.scrapeFreeEntryNote(fixtureDocument("crackbellmer/crackbellmer-detail-no-blurb.html", pageUrl)).shouldBeNull()
    }

    private fun blurb(vararg paragraphs: String) =
        Jsoup.parse(
            "<html><body><div class=\"event-content-wrapper\"><div class=\"w-richtext\">" +
                paragraphs.joinToString("") { "<p>$it</p>" } +
                "</div></div></body></html>",
            pageUrl
        )

    @Test
    fun `reads an Eventbrite link in the blurb as the ticket URL`() {
        scraper.scrapeTicketUrl(fixtureDocument("crackbellmer/crackbellmer-detail-eventbrite.html")) shouldBe
            "https://www.eventbrite.com/e/collage-session-with-deniz-ekim-tilif-a-workshop-for-all-levels-tickets-2006147950524"
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "crackbellmer-detail-blurb.html",
            "crackbellmer-detail-doors.html",
            "crackbellmer-detail-free-entry.html",
            "crackbellmer-detail-no-blurb.html"
        ]
    )
    fun `reads no ticket URL from a page that links no shop`(fixture: String) {
        scraper.scrapeTicketUrl(fixtureDocument("crackbellmer/$fixture")).shouldBeNull()
    }

    @Test
    fun `reads no ticket URL from a blurb link to anywhere else`() {
        val document =
            Jsoup.parse(
                """<div class="event-content-wrapper"><div class="w-richtext"><p><a href="https://www.instagram.com/someone">IG</a></p></div></div>""",
                pageUrl
            )

        scraper.scrapeTicketUrl(document).shouldBeNull()
    }
}
