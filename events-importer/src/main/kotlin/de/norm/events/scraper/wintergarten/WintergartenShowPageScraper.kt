package de.norm.events.scraper.wintergarten

import de.norm.events.scraper.GERMAN_LONG_DATE
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** What a Wintergarten show page adds: the text, the key visual and, for a run, its whole season. */
data class WintergartenShow(
    val description: String?,
    val imageUrl: String?,
    val season: ClosedRange<LocalDate>?
) {
    /** A run takes the season the page states, as the Spielplan lists only the days to come. */
    fun applyTo(event: ScrapedEvent): ScrapedEvent {
        val run = event.endDate != null && season != null
        return event.copy(
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            eventDate = if (run) season.start else event.eventDate,
            endDate = if (run) season.endInclusive else event.endDate
        )
    }
}

/**
 * Pure HTML parser for a show page (`/shows-und-tickets/<slug>/`). The text is the subtitle and
 * the body under the key visual. `Spielzeit` in the facts box gives a run's season,
 * `26. August 2026 bis 28. März 2027`. A page that is not a show page, as the Spielplan itself, yields an empty show.
 */
class WintergartenShowPageScraper {
    fun scrape(document: Document): WintergartenShow {
        if (document.selectFirst("main#page-show") == null) return WintergartenShow(null, null, null)
        val body = document.selectFirst(".intro-body")?.clone()?.apply { select("button, .trailer-row").remove() }
        val text = listOfNotNull(document.selectFirst(".intro-subtitle")?.descriptionText(), body?.descriptionText()).joinToString("\n\n").blankToNull()
        val image = document.selectFirst(".show-key > img[src]")?.absUrl("src").blankToNull()
        return WintergartenShow(text, image, season(document))
    }

    private fun season(document: Document): ClosedRange<LocalDate>? {
        val label = document.select(".info-box dt").firstOrNull { it.text() == "Spielzeit" } ?: return null
        val parts = label.nextElementSibling()?.text()?.split(" bis ") ?: return null
        val start = parts.getOrNull(0)?.let(::longDate)
        val end = parts.getOrNull(1)?.let(::longDate)
        return if (start != null && end != null && start < end) start..end else null
    }

    private fun longDate(text: String): LocalDate? =
        try {
            LocalDate.parse(text.trim(), GERMAN_LONG_DATE)
        } catch (_: DateTimeParseException) {
            null
        }
}
