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
         * same array as a JSON string in the listing. A `Tickets` paragraph's link is the ticket URL.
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
            val ticketUrl =
                body
                    .select("p")
                    .firstOrNull { TICKETS.containsMatchIn(it.text()) }
                    ?.selectFirst("a[href]")
                    ?.absUrl("href")
                    ?.takeIf { it.startsWith("http") }
            return FreilandText(body.descriptionText(), ticketUrl)
        }

        private val NONE = FreilandText(null, null)

        private val TEXT_BLOCKS = setOf("writer", "heading")

        private val TICKETS = Regex("""^\s*Tickets\b""", RegexOption.IGNORE_CASE)
    }
}
