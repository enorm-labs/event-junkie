package de.norm.events.scraper

import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.jsoup.nodes.Entities
import org.junit.jupiter.api.Test

/** Properties of [readDitixEventPage] for any description: `DitixEventPageTest` pins the two real layouts. */
class DitixEventPagePropertyTest {
    @Test
    fun `nothing after the first label reaches the description, whatever the prose`() =
        runTest {
            checkAll(PROSE, Arb.element(LABELS)) { prose, label ->
                val html = prose.joinToString("") { "<p>${Entities.escape(it)}</p>" } + "<p>$label<br>$MARKER</p><p>$MARKER</p>"
                val page = readDitixEventPage(page(html)).shouldNotBeNull()

                page.description.orEmpty() shouldNotContain MARKER
            }
        }

    @Test
    fun `any description is read without an exception`() =
        runTest {
            checkAll(Arb.string(0..200)) { text ->
                readDitixEventPage(page(text)).shouldNotBeNull().name shouldBe "X"
            }
        }

    private fun page(descriptionHtml: String) =
        Jsoup.parse(
            """<script id="__NEXT_DATA__">{"props":{"pageProps":{"event":{"name":"X","description":${quote(descriptionHtml)}}}}}</script>"""
        )

    private fun quote(text: String) = SCRAPER_JSON.writeValueAsString(text)

    private companion object {
        const val MARKER = "Zzmarkerzz"
        val LABELS = listOf("DATUM", "MUSIK", "EINTRITT", "<strong>Musik:</strong>", "📅 Datum:", "WEBSEITE:", "Einlass &amp; Tickets:")

        /** Prose lines of letters and punctuation that never spell the marker. */
        val PROSE = Arb.list(Arb.string(1..60).map { it.replace(MARKER, "") }, 0..5)
    }
}
