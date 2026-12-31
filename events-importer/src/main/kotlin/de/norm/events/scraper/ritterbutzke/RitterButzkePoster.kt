package de.norm.events.scraper.ritterbutzke

import de.norm.events.scraper.imgSrcAt
import org.jsoup.nodes.Element

/** The poster at [cssQuery], or null for a night without one: the site then prints its image directory, `https://kreuzwerk.club/img/` (#7838). */
internal fun Element.posterAt(cssQuery: String): String? = imgSrcAt(cssQuery)?.takeUnless { it.endsWith("/") }
