package de.norm.events.scraper.pirschheide

import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.descriptionTextOf
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging

/** A night's text, or the outside shop that sells it, as the shop's product feed holds them. */
data class PirschheideProduct(
    val description: String?,
    val ticketUrl: String?
)

/**
 * Pure parser for the shop's `products.json`, keyed by product handle. A night the house sells itself has its text in
 * `body_html`. A night sold by an outside shop (Clubkit, ticket.io) has only a script there that redirects to that shop.
 */
class PirschheideProductFeedScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(json: String): Map<String, PirschheideProduct> {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse the Pirschheide product feed" } ?: return emptyMap()
        return root
            .path("products")
            .filter { it.isObject }
            .mapNotNull { node ->
                val handle = node.stringOrNull("handle") ?: return@mapNotNull null
                val body = node.stringOrNull("body_html")
                val shop = body?.let { SHOP_REDIRECT.find(it)?.groupValues?.get(1) }
                handle to PirschheideProduct(description = if (shop == null) body?.let(::descriptionTextOf) else null, ticketUrl = shop)
            }.toMap()
    }

    private companion object {
        val SHOP_REDIRECT = Regex("""window\.location\.href\s*=\s*["'](https?://[^"']+)["']""")
    }
}
