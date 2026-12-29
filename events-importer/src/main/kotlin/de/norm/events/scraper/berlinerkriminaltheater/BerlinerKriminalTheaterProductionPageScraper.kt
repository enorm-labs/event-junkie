package de.norm.events.scraper.berlinerkriminaltheater

import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * A production's page under `/events/<slug>/`, shared by all its performances. The `Inhalt` tab
 * (`.event-description`) opens with the text, then the cast table, the credits and the running time;
 * the text stops at the first of those. A paragraph that is only the guest's web address stays out.
 */
class BerlinerKriminalTheaterProductionPageScraper {
    fun scrape(document: Document): String? {
        val body = document.selectFirst(DESCRIPTION) ?: return null
        val text = Element("div")
        for (child in body.children()) {
            if (child.tagName() == "table" || CREDITS.containsMatchIn(child.text())) break
            if (!BARE_URL.matches(child.text().trim())) text.appendChild(child.clone())
        }
        return text.descriptionText().blankToNull()
    }

    private companion object {
        const val DESCRIPTION = "#inhalt .event-description"
        val CREDITS = Regex("""^\s*(?:Besetzung|Inszenierung|Regie|Ausstattung|Dauer|Mit)\s*:""")
        val BARE_URL = Regex("""https?://\S+""")
    }
}
