package de.norm.events.scraper.hansottotheater

import de.norm.events.event.EventStatus
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.parseEventStatus
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * What a Hans Otto Theater production page adds to its performances: the text, the hero image, and
 * the performance ids its date list marks cancelled.
 */
data class HansOttoTheaterProduction(
    val description: String?,
    val imageUrl: String?,
    val cancelledPerformanceIds: Set<String> = emptySet()
)

/**
 * Pure HTML parser for a performance page (`/spielplan/monatsplan/<production>/<id>/`), which shows
 * the production, so every performance of it reads the same. The text is the `.richtext` blocks
 * before the dates (`.nextperformances`); the press and audience quotes after them are not the
 * house's text.
 *
 * A cancelled date keeps its row in the list, with `.nextperformances__date-cancelled` ("Die heutige
 * Vorstellung entfällt ersatzlos") and no ticket button. That markup is from a plausibility report
 * (#7254); the fixture that carries it is written by hand, because no saved page did.
 */
class HansOttoTheaterProductionPageScraper {
    fun scrape(document: Document): HansOttoTheaterProduction? {
        val main = document.selectFirst("main") ?: return null
        val description =
            main
                .select(".richtext, .nextperformances")
                .takeWhile { !it.hasClass("nextperformances") }
                .mapNotNull { it.descriptionText() }
                .joinToString("\n\n")
                .blankToNull()
        val image = main.selectFirst(".hero__image[data-image-url]")?.absUrl("data-image-url")?.blankToNull()
        val cancelled =
            main
                .select(".nextperformances__date")
                .filter(::isCancelled)
                .mapNotNull(::performanceId)
                .toSet()
        return HansOttoTheaterProduction(description, image, cancelled)
            .takeIf { description != null || image != null || cancelled.isNotEmpty() }
    }

    private fun isCancelled(date: Element): Boolean =
        date.selectFirst(".nextperformances__date-cancelled") != null || parseEventStatus(date.text()) == EventStatus.CANCELLED.name

    private fun performanceId(date: Element): String? =
        date.select("a[href]").firstNotNullOfOrNull { PERFORMANCE_ID.find(it.attr("href"))?.groupValues?.get(1) }

    private companion object {
        val PERFORMANCE_ID = Regex("""/(\d+)/?$""")
    }
}
