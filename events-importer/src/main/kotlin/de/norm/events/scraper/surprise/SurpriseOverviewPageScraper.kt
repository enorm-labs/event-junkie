package de.norm.events.scraper.surprise

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.endOn
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseOffsetToBerlin
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Pure parser for Surprise Club's `events-programs.php`. Each night is an `article.program-card`: a
 * `time[datetime]` with the date and the opening time, a title, a paragraph of text, and labelled
 * lines for the opening hours, the DJs and the entry. The opening time is the doors time; the page
 * names no separate start. "Event details" links the night's own page (`?event=<slug>`).
 *
 * The page names the music styles only in the description's prose, so the parser reads no genre;
 * the venue's house genre in `SURPRISE_LIMITATIONS` stands in for it.
 */
class SurpriseOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val cards = document.select("article.program-card")
        return cards.parseListing(logger, "a Surprise Club night") { parseNight(it, sourceUrl) }
    }

    private fun parseNight(
        card: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val title = card.textAt("h3.program-event-title")?.let(::shortTitle)
        val opens = card.attrAt("time[datetime]", "datetime").parseOffsetToBerlin()
        if (title == null || opens == null) {
            logger.warn { "Surprise Club night without a title or a date ('$title', $opens), skipping" }
            return null
        }
        val date = opens.toLocalDate()
        val doors = opens.toLocalTime()
        val closes = closingTime(card.detail("Opening hours"))
        val entry = card.detail("Entry")
        return ScrapedEvent(
            title = title,
            description = card.textAt(".program-copy > p")?.blankToNull(),
            eventType = EventType.PARTY.name,
            eventDate = date,
            doorsTime = doors,
            endDate = closes?.let { endOn(date, doors, it) },
            endTime = closes,
            imageUrl = card.attrAt("figure.program-media img", "abs:src"),
            sourceUrl = card.link { it.text() == "Event details" } ?: sourceUrl,
            sourceId = "${EventSource.SURPRISE.sourceIdPrefix}$date",
            ticketUrl = card.link { it.text().contains("tickets", ignoreCase = true) },
            priceBoxOffice = euroAmounts(entry?.replace(ASIDE, "")).minOrNull(),
            priceNote = entry,
            artists =
                card
                    .detail("DJs")
                    .orEmpty()
                    .split("·")
                    .mapNotNull { it.collapseWhitespace().blankToNull() }
                    .filterNot { PLACEHOLDER_DJ.matches(it) }
                    .map { ScrapedArtist(name = it.replace(DJ_PREFIX, "DJ "), role = ArtistRole.DJ) }
        )
    }

    /** `Christmas Eve Party Berlin – Heiligabend 2026` → `Christmas Eve Party`: the name before the dash, without the city. */
    private fun shortTitle(full: String): String? =
        full
            .substringBefore(" – ")
            .removeSuffix(" Berlin")
            .collapseWhitespace()
            .blankToNull()

    /** The text of the `.program-details` line whose `strong` label is [label], without the label. */
    private fun Element.detail(label: String): String? =
        select(".program-details p")
            .firstOrNull { it.selectFirst("strong")?.text() == label }
            ?.let { line ->
                line
                    .text()
                    .removePrefix(label)
                    .collapseWhitespace()
                    .blankToNull()
            }

    /** `22:00–07:00` → 07:00, the second clock of the opening hours. */
    private fun closingTime(hours: String?): LocalTime? =
        H_MM_CLOCK
            .findAll(hours.orEmpty())
            .drop(1)
            .firstOrNull()
            ?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }

    private fun Element.link(which: (Element) -> Boolean): String? = select(".program-actions a[href]").firstOrNull(which)?.absUrl("href")?.blankToNull()

    private companion object {
        val DJ_PREFIX = Regex("""^dj\s+""", RegexOption.IGNORE_CASE)

        /** `(includes €5 for drinks)`: a drinks credit inside the entry, not a price of its own. */
        val ASIDE = Regex("""\([^)]*\)""")

        /** The page bills an unnamed act as `Guest DJ`. */
        val PLACEHOLDER_DJ = Regex("""(?:special\s+)?guest\s+djs?""", RegexOption.IGNORE_CASE)
    }
}
