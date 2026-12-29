package de.norm.events.scraper.parkdeck

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode

/**
 * Pure parser for Parkdeck's `/api/events/` feed: `{"data": [{date, time, title, subtitle, desc, ticket, …}]}`.
 *
 * A row has no id and no page of its own, so the `sourceId` is the date and the title ([dateTitleId]) and every row
 * links the `/events/` page. Every night is a DJ party. The DJs are read from the subtitle's `mit DJ …` tail
 * ([PARTY_DJ]), and the `Kinderdisco` afternoons are marked for children through [childrensShowPhrase].
 * A sold-out night wraps its title in a banner ([parkdeckTitle]).
 */
class ParkdeckApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(json: String): List<ScrapedEvent> {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse Parkdeck events response" } ?: return emptyList()
        val rows = root.path("data")
        if (!rows.isArray) {
            logger.warn { "Parkdeck events response has no 'data' array" }
            return emptyList()
        }
        return rows.toList().parseListing(logger, "Parkdeck event", url = EVENTS_PAGE_URL, parse = ::toScrapedEvent)
    }

    private fun toScrapedEvent(row: JsonNode): ScrapedEvent? {
        val banner = row.stringOrNull("title")?.let(::parkdeckTitle)
        val title = banner?.text
        val date = parseGermanDate(row.stringOrNull("date"))
        if (title == null || date == null) {
            logger.warn { "Parkdeck event '${row.stringOrNull("title")}' has no title or no date, skipping" }
            return null
        }
        val subtitle = row.stringOrNull("subtitle")
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = htmlParagraphText(row.stringOrNull("desc")),
            eventType = EventType.PARTY.name,
            eventDate = date,
            startTime = parseTime(row.stringOrNull("time")),
            sourceUrl = EVENTS_PAGE_URL,
            sourceId = EventSource.PARKDECK.dateTitleId(date, title),
            ticketUrl = row.stringOrNull("ticket"),
            priceNote = banner.ticketNotice,
            soldOut = banner.soldOut,
            genre = titleGenre(title),
            artists = partyDjs(subtitle)
        ).forChildrenIf(childrensShowPhrase(title, subtitle))
    }
}

/** A feed title without its sold-out banner: the name, the sold-out flag and the box-office notice the banner carries. */
internal data class ParkdeckTitle(
    val text: String,
    val soldOut: Boolean,
    val ticketNotice: String?
)

/**
 * `- AUSVERKAUFT - SILVESTERPARTY IM PARKDECK - TICKETS AN DER ABENDKASSE … VERLASSEN!` is the night `SILVESTERPARTY IM
 * PARKDECK` (event 21845). The leading dash keeps the shared sold-out marker from reading the banner.
 */
internal fun parkdeckTitle(raw: String): ParkdeckTitle {
    val soldOutBanner = SOLD_OUT_BANNER.find(raw)
    val rest = soldOutBanner?.let { raw.substring(it.range.last + 1) } ?: raw
    val notice = TICKET_NOTICE.find(rest)
    val cleaned = cleanEventTitle(notice?.let { rest.substring(0, it.range.first) } ?: rest)
    return ParkdeckTitle(cleaned.text, soldOutBanner != null || cleaned.soldOut, notice?.groupValues?.get(1)?.trim())
}

private val SOLD_OUT_BANNER = Regex("""^\s*[-–—]+\s*ausverkauft\s*!*\s*[-–—]+\s*""", RegexOption.IGNORE_CASE)

/** The box-office notice after the name: ` - TICKETS AN DER ABENDKASSE …`. */
private val TICKET_NOTICE = Regex("""\s+[-–—]\s+(tickets?\b.*)$""", RegexOption.IGNORE_CASE)

/**
 * The style a title names: `APRÈS SKI & SCHLAGER PARTY` is a Schlager night (event 21310). The text says only
 * `Schlagerbeats`, a compound the description vocabulary does not read.
 */
internal fun titleGenre(title: String): String? = if (SCHLAGER.containsMatchIn(title)) "Schlager" else null

private val SCHLAGER = Regex("""\bschlager\b""", RegexOption.IGNORE_CASE)

/** The page every row links: the feed has no page per event. */
internal const val EVENTS_PAGE_URL = "https://www.parkdeck-potsdam.de/events/"

/** The DJs a subtitle names after `mit DJ` or `und DJ`, to its end: `Eintritt frei/Happy Hour bis 22 Uhr mit DJ Dog Rock`. */
internal fun partyDjs(subtitle: String?): List<ScrapedArtist> {
    val names = PARTY_DJ.find(subtitle.orEmpty())?.groupValues?.get(1) ?: return emptyList()
    return names
        .split(NEXT_DJ)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
}

private val PARTY_DJ = Regex("""\b(?:mit|und)\s+DJ\s+(.+)$""")

/** A second DJ in the same tail: `mit DJ A & DJ B`. */
private val NEXT_DJ = Regex("""\s+(?:&|und)\s+DJ\s+""")
