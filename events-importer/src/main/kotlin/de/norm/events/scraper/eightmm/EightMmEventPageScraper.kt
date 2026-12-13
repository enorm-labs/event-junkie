package de.norm.events.scraper.eightmm

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isTicketShop
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.stripLineupBracket
import de.norm.events.scraper.stripTitleStatusMarker
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Reads an 8MM event page into its listing event: the blurb, and the `Doors: 19:00` / `Show: 20:30` lines a concert
 * blurb ends with. The calendar's own time is a slot the venue rarely edits, so a stated show time replaces it.
 * A page without a blurb leaves the event as listed; the footer's `sqs-html-content` sits outside the `article`.
 * A blurb's link to a ticket shop is the ticket link; every other link is an act's or a DJ's own page.
 *
 * A title outside the house frame bills nobody, so a blurb's `Line up -` list bills that night instead: the
 * festival days name their acts only there, slash-separated, ending in `+ MORE` (event 12287).
 *
 * With no such list either, a concert bills the act its title names beside `LIVE` (#5469): `<act> Live plus …`,
 * `… with <act> LIVE + …`, `… LIVE - <act>`, or `… pres: <act> LIVE` and `… - <act> LIVE` (events 16732, 16729).
 * Last, it bills the act of a running-order line that ends in `LIVE`: `20.30 Avishag Cohen Rodrigues- LIVE` (event 17766).
 * These shapes rank last because a list names the whole bill.
 */
class EightMmEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent {
        val blurb = document.selectFirst("article.eventitem .eventitem-column-content .sqs-html-content")
        val ticketUrl = event.ticketUrl ?: blurb?.let(::shopLink)
        val description =
            htmlParagraphText(blurb?.html())
                ?: return event.copy(ticketUrl = ticketUrl, artists = event.artists.ifEmpty { liveTitleActs(event) })
        return event.copy(
            description = description,
            ticketUrl = ticketUrl,
            doorsTime = labelledClock(description, DOORS_LABELS),
            startTime = labelledClock(description, START_LABELS) ?: event.startTime,
            artists =
                event.artists
                    .ifEmpty { lineUp(description) }
                    .ifEmpty { liveTitleActs(event) }
                    .ifEmpty { liveSlotActs(event, description) }
        )
    }

    private fun shopLink(blurb: Element): String? = blurb.select("a[href]").map { it.absUrl("href") }.firstOrNull { isTicketShop(it, TICKET_SHOPS) }

    /** The acts of the blurb's `Line up -` list, on the label's line or the next one with text; none without the label. */
    private fun lineUp(description: String): List<ScrapedArtist> {
        val lines = description.lines()
        val index = lines.indexOfFirst { LINE_UP_LABEL.containsMatchIn(it) }
        if (index < 0) return emptyList()
        val list = lines[index].replace(LINE_UP_LABEL, "").trim().ifEmpty { lines.drop(index + 1).firstOrNull { it.isNotBlank() }.orEmpty() }
        return list
            .replace(AND_MORE, "")
            .split('/')
            .map { it.trim() }
            .map(::stripLineupBracket)
            .filter { it.isNotEmpty() && !isNonArtistName(it) }
            .map { ScrapedArtist(name = deshout(it), role = ArtistRole.HEADLINER) }
    }

    /** The act of a [LIVE_SHAPES] title; a name that holds `8MM` is the house's own, as in `8MM All star Djs`. */
    private fun liveTitleActs(event: ScrapedEvent): List<ScrapedArtist> {
        if (event.eventType != EventType.CONCERT.name) return emptyList()
        val title = stripTitleStatusMarker(event.title)
        return LIVE_SHAPES
            .firstNotNullOfOrNull { it.find(title) }
            ?.groups
            ?.get("act")
            ?.let { headlinersFromTitle(it.value) }
            .orEmpty()
            .filterNot { HOUSE.containsMatchIn(it.name) }
    }

    /** The acts of a concert's [LIVE_SLOT] lines; none for any other night. */
    private fun liveSlotActs(
        event: ScrapedEvent,
        description: String
    ): List<ScrapedArtist> {
        if (event.eventType != EventType.CONCERT.name) return emptyList()
        return description
            .lines()
            .mapNotNull {
                LIVE_SLOT
                    .matchEntire(it.trim())
                    ?.groups
                    ?.get("act")
                    ?.value
                    ?.trim()
            }.filterNot { it.isEmpty() || isNonArtistName(it) || HOUSE.containsMatchIn(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
    }

    private companion object {
        val TICKET_SHOPS = setOf("eventim-light.com", "reservix.de", "tixforgigs.com")

        val LINE_UP_LABEL = Regex("""^$LINE_UP_WORD\s*[-–:]\s*""", RegexOption.IGNORE_CASE)

        /** A `with`, a colon or a dash in front of `Live plus` marks a night's frame, which is not part of a name. */
        val LIVE_SHAPES =
            listOf(
                Regex("""^(?<act>(?:(?!\swith\s|:|\s[-–—]\s).)+?)\s+LIVE\s+plus\b""", RegexOption.IGNORE_CASE),
                Regex("""\swith\s+(?<act>.+?)\s+LIVE\s*\+""", RegexOption.IGNORE_CASE),
                Regex("""^.+\sLIVE\s+[-–—]\s+(?<act>.+)$""", RegexOption.IGNORE_CASE),
                Regex("""^.+?(?:\bpres\.?:|\s[-–—])\s*(?<act>.+?)\s+LIVE\s*$""", RegexOption.IGNORE_CASE)
            )

        val HOUSE = Regex("""\b8MM\b""", RegexOption.IGNORE_CASE)

        /** A running-order line: a clock, the act, a dash and `LIVE`, the dash spaced or not. */
        val LIVE_SLOT = Regex("""\d{1,2}[.:]\d{2}\s+(?<act>.+?)\s*[-–]\s*LIVE""", RegexOption.IGNORE_CASE)

        val AND_MORE = Regex("""\s*\+\s*more\s*$""", RegexOption.IGNORE_CASE)
    }
}
