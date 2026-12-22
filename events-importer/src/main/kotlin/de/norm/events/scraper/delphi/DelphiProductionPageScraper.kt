package de.norm.events.scraper.delphi

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.textAt
import org.jsoup.nodes.Document
import java.time.LocalTime

/**
 * What a production page adds to every performance of that production.
 *
 * @property description the full blurb, several paragraphs where the row carries a one-sentence teaser.
 * @property imageUrl the full-width production photo, where the row carries a list thumbnail.
 * @property barOpens the clock of `Bar öffnet um 18:00`, which the programme row prints as its only clock.
 * @property showStarts the clock of the `Konzertbeginn: 20:00`, or the like, that follows it.
 */
data class DelphiProduction(
    val description: String?,
    val imageUrl: String?,
    val barOpens: LocalTime? = null,
    val showStarts: LocalTime? = null
) {
    /**
     * Applies this production's data to one of its dates. The production page wins on both fields
     * it states — blurb over teaser, photo over thumbnail — and a field it leaves empty keeps
     * whatever the row had.
     *
     * A row whose clock is the bar opening gets that clock as doors and the show's as start (#7147).
     * A row at another clock keeps both times. The `sourceId` keeps the row's clock.
     */
    fun applyTo(event: ScrapedEvent): ScrapedEvent {
        val barNight = barOpens != null && showStarts != null && event.startTime == barOpens
        return event.copy(
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            doorsTime = if (barNight) barOpens else event.doorsTime,
            startTime = if (barNight) showStarts else event.startTime
        )
    }
}

/** `Konzertbeginn: 20:00`, `Showbeginn: 20:00` and `Beginn der Performance: 20:00` (prod 585). */
private val BAR_THEN_SHOW =
    Regex("""Bar öffnet um (\d{1,2}:\d{2})\s*/\s*\p{L}*beginn(?:\s+der\s+\p{L}+)?:\s*(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)

/**
 * Pure HTML parser for a Theater im Delphi production page (`/programm/?prod=<id>`).
 *
 * The page belongs to a **production**, not a date: it lists every performance of the run in a
 * `table.program_table_schmal` and describes the show once. Only what the row cannot carry is
 * read — the full blurb, the full-width photo, and the show's start on a night whose row prints
 * when the bar opens. Everything else (identity, date, type, price, ticket link) is settled by
 * the programme page, which states it per performance.
 *
 * @see DelphiProgrammePageScraper for the programme parser.
 * @see DelphiWebsiteImporter for the HTTP fetch orchestrator.
 */
class DelphiProductionPageScraper {
    /**
     * Parses a production page, or `null` without a production heading — the marker that the
     * request did not return a real production page.
     */
    fun scrape(document: Document): DelphiProduction? {
        document.textAt(".single_event h2.title") ?: return null

        val barThenShow = document.select("p.zusMerkmalText").firstNotNullOfOrNull { BAR_THEN_SHOW.find(it.text()) }
        return DelphiProduction(
            description = document.selectFirst(".productionText")?.descriptionText(keepMarkup = true),
            imageUrl = document.imgSrcAt(".profile_img img"),
            barOpens = barThenShow?.let { parseClock(it.groupValues[1]) },
            showStarts = barThenShow?.let { parseClock(it.groupValues[2]) }
        )
    }
}
