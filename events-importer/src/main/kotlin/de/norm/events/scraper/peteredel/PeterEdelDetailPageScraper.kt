package de.norm.events.scraper.peteredel

import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.peteredel.PeterEdelOverviewPageScraper.Companion.sourceIdOf
import de.norm.events.scraper.textAt
import org.jsoup.nodes.Document
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for one Kulturhaus Peter Edel event page, `/events/flower-face-00004/`.
 *
 * The page adds what the card lacks: doors beside the start (`Einlass:` and `Beginn:` in a `<dl>`), the ticket shop
 * behind `a.event-detail__cta`, and the full description. The card stays authoritative for everything else, so the
 * title here only identifies the page.
 */
class PeterEdelDetailPageScraper {
    /** The event on [document], or `null` when the page has no event section or no `<time datetime>`. */
    fun scrape(
        document: Document,
        url: String
    ): ScrapedEvent? {
        val detail = document.selectFirst("section.event-detail") ?: return null
        val title = detail.textAt(".event-detail__title") ?: return null
        val date = detail.attrAt(".event-detail__date time", "datetime")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val (doors, start) = parseTimes(detail.textAt(".event-detail__info-cell--admission").orEmpty())
        return ScrapedEvent(
            title = title,
            eventDate = date,
            doorsTime = doors,
            startTime = start,
            description = detail.selectFirst(".event-detail__description")?.descriptionText()?.blankToNull(),
            ticketUrl = detail.selectFirst("a.event-detail__cta")?.absUrl("href")?.blankToNull(),
            sourceUrl = url,
            sourceId = sourceIdOf(url)
        )
    }

    /**
     * The (doors, start) pair from the admission cell. A collapsed `Beginn & Einlass: 18:00 Uhr` (either word order)
     * sets both; otherwise each label is read alone and either may be absent. A transposed pair is left as written and
     * corrected at the persistence boundary.
     */
    private fun parseTimes(info: String): Pair<LocalTime?, LocalTime?> {
        COMBINED_TIME.find(info)?.let {
            val time = parseTime(it.groupValues[1])
            return time to time
        }
        return labelledClock(info, DOORS_LABELS) to labelledClock(info, START_LABELS)
    }

    private companion object {
        /** `Beginn & Einlass: 18:00 Uhr` in either word order — one time for both. */
        val COMBINED_TIME = Regex("""(?:Beginn|Einlass)\s*&\s*(?:Einlass|Beginn)\s*:\s*(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)
    }
}
