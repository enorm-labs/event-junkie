package de.norm.events.scraper.freiland

import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.readTreeOrNull
import io.github.oshai.kotlinlogging.KLogger
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode

/** The `props` of the page's Inertia payload, the `data-page` JSON on `#app`; null on a page without one. */
internal fun inertiaProps(
    document: Document,
    logger: KLogger
): JsonNode? {
    val json = document.selectFirst("#app[data-page]")?.attr("data-page") ?: return null
    return SCRAPER_JSON.readTreeOrNull(json, logger) { "freiLand page carries no readable Inertia payload" }?.path("props")
}

/** One date's text, from the editor's blocks, and the ticket link it names. */
internal class FreilandText(
    val description: String?,
    val ticketUrl: String?
) {
    companion object {
        /**
         * The text and heading blocks, as the page renders them. [blocks] is an array on the event page and the
         * same array as a JSON string in the listing. The first `Tickets` or `Ticketvorverkauf` paragraph names the ticket
         * URL: its own link, or, as a label with no link, the next paragraph's. The venue's general tickets page is no
         * date's ticket URL.
         */
        fun of(
            blocks: JsonNode,
            baseUrl: String
        ): FreilandText {
            val array = if (blocks.isString) blocks.asString().blankToNull()?.let(SCRAPER_JSON::readTree) ?: return NONE else blocks
            val html =
                array
                    .filter { it.path("type").asString("") in TEXT_BLOCKS }
                    .joinToString("") { "<section>${it.path("content").asString("")}</section>" }
            val body = Jsoup.parseBodyFragment(html, baseUrl).body()
            val paragraphs = body.select("p")
            val label = paragraphs.indexOfFirst { TICKETS.containsMatchIn(it.text()) }
            val link =
                paragraphs.getOrNull(label)?.let { it.selectFirst("a[href]") ?: paragraphs.getOrNull(label + 1)?.selectFirst("a[href]") }
            val ticketUrl =
                link
                    ?.absUrl("href")
                    ?.takeIf { it.startsWith("http") && !GENERAL_TICKETS_PAGE.containsMatchIn(it) }
            return FreilandText(body.descriptionText(), ticketUrl)
        }

        private val NONE = FreilandText(null, null)

        private val TEXT_BLOCKS = setOf("writer", "heading")

        private val TICKETS = Regex("""^\s*Ticket(s|vorverkauf)\b""", RegexOption.IGNORE_CASE)

        private val GENERAL_TICKETS_PAGE = Regex("""^https?://(www\.)?freiland-potsdam\.de/[a-z]{2}/seiten/tickets/?([?#]|$)""")
    }
}
