package de.norm.events.scraper.incognito

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.net.URI

/**
 * Pure parser for Incognito's programme page, which carries every upcoming date as a JSON array in
 * `script#incog-events`; the site's own `calendar-app.js` draws the calendar from it.
 *
 * - **`id` is the site's key**, hand-named (`diva-april-02`) or generated (`termin-<uuid>`). Its dialog is the
 *   programme URL with `termin=<id>`, and `kinky-mic-2027-02-05` falls on the 6th, so the date is never read from it.
 * - **`category` is `shows`, `karaoke` or `specials`**; `format` is the free label under it, mapped in [typeOf].
 * - **A `shop` link sells through the venue's own Weeztix page**, which the site opens as `/tickets/?termin=<id>`.
 * - **`posterUrl` is an upload; `poster` names a picture beside `calendar-app.js`**, `assets/<poster>.webp`.
 * - **`artist` is mostly empty, and sometimes a sentence** (`Gastgeber … begrüßt …`), so only a plain list of names is billed.
 */
class IncognitoProgrammePageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val json = document.selectFirst(EVENTS_DATA)?.data()
        if (json.isNullOrBlank()) {
            logger.warn { "Incognito page has no incog-events block" }
            return emptyList()
        }
        val rows = SCRAPER_JSON.readTreeOrNull(json, logger) { "Unreadable incog-events block on the Incognito page" } ?: return emptyList()
        if (!rows.isArray) {
            logger.warn { "Incognito incog-events is not an array" }
            return emptyList()
        }
        val programmeUrl = document.body().attr("data-programme-url").ifBlank { sourceUrl }
        val ticketPage =
            document
                .body()
                .attr("data-ticket-url")
                .ifBlank { null }
                ?.let { resolveUrl(sourceUrl, it) }
        val assets = document.selectFirst(CALENDAR_SCRIPT)?.absUrl("src")?.takeIf { it.isNotBlank() }
        return rows.toList().parseListing(logger, "Incognito event", url = sourceUrl) { toEvent(it, programmeUrl, ticketPage, assets) }
    }

    private fun toEvent(
        row: JsonNode,
        programmeUrl: String,
        ticketPage: String?,
        assets: String?
    ): ScrapedEvent? {
        val id = row.stringOrNull("id")
        val title = row.stringOrNull("title")?.trim()
        val eventDate = row.stringOrNull("date")?.let(::parseIsoDate)
        if (id == null || title.isNullOrBlank() || eventDate == null) {
            logger.warn { "Incognito event '$id' has no id, title or date, skipping" }
            return null
        }
        val type = typeOf(row.stringOrNull("category"), row.stringOrNull("format"))
        val shop = row.stringOrNull("shop")?.let { ticketPage?.let { page -> withTermin(page, id) } }
        return ScrapedEvent(
            title = title,
            subtitle = row.stringOrNull("format"),
            description = (row.stringOrNull("longDescription") ?: row.stringOrNull("description"))?.let(::cleanText),
            eventType = type?.name ?: EventType.SHOW.name,
            typeIsFallback = type == null,
            eventDate = eventDate,
            doorsTime = parseTime(row.stringOrNull("admission")),
            startTime = parseTime(row.stringOrNull("start")),
            imageUrl = row.stringOrNull("posterUrl") ?: row.stringOrNull("poster")?.let { poster -> assets?.let { resolveUrl(it, "assets/$poster.webp") } },
            sourceUrl = withTermin(programmeUrl, id),
            sourceId = "${EventSource.INCOGNITO.sourceIdPrefix}$id",
            ticketUrl = row.stringOrNull("ticket") ?: shop,
            priceNote = row.stringOrNull("conditions"),
            soldOut = row.path("soldOut").asBoolean(false),
            artists = actsOf(row.stringOrNull("artist"))
        )
    }

    /** The `format` label's type, else the category's; null where neither says more than "a show". */
    private fun typeOf(
        category: String?,
        format: String?
    ): EventType? =
        mapEventType(format, FORMAT_TYPES)?.let(EventType::valueOf)
            ?: EventType.PARTY.takeIf { category == KARAOKE }

    /**
     * The names in [artist], or none where the field is prose: a name has no lowercase word. An accompanist's
     * instrument is cut and the name billed as support: `Frank Brunet · Andreas Peschel am Klavier` (event 22249).
     */
    private fun actsOf(artist: String?): List<ScrapedArtist> {
        val names = artist?.split(NAME_SEPARATOR)?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return emptyList()
        val acts = names.map { name -> ACCOMPANIST.find(name)?.let { name.substring(0, it.range.first) to true } ?: (name to false) }
        if (acts.any { (name, _) -> name.split(WHITESPACE).any { it.firstOrNull()?.isLowerCase() == true } || isNonArtistName(name) }) return emptyList()
        return acts.map { (name, accompanist) ->
            when {
                accompanist -> {
                    ScrapedArtist(name = name, role = ArtistRole.SUPPORT)
                }

                else -> {
                    DJ_PREFIX.find(name)?.let { ScrapedArtist(name = name.substring(it.range.last + 1), role = ArtistRole.DJ) }
                        ?: ScrapedArtist(name = name, role = ArtistRole.HEADLINER)
                }
            }
        }
    }

    private companion object {
        private const val EVENTS_DATA = "script#incog-events"
        private const val CALENDAR_SCRIPT = "script[src*=calendar-app.js]"
        private const val KARAOKE = "karaoke"
        private val NAME_SEPARATOR = Regex("""\s*(?:,|&|·|\bund\b)\s*""")

        /** An instrument after an accompanist's name: `am Klavier`, `an der Gitarre`. */
        private val ACCOMPANIST = Regex("""\s+(?:am|an\s+der|an\s+den)\s+\p{L}+$""")
        private val DJ_PREFIX = Regex("""^DJ\s+""")

        /** The `format` labels the base table lacks. A drag revue, a solo show and a premiere are [EventType.SHOW] by default. */
        private val FORMAT_TYPES =
            mapOf(
                "chanson" to EventType.CONCERT.name,
                "chansonabend" to EventType.CONCERT.name,
                "eurovision" to EventType.SCREENING.name,
                "karaoke" to EventType.PARTY.name,
                "fetisch-karaoke" to EventType.PARTY.name,
                "drag & travestie" to EventType.SHOW.name,
                "soloshow" to EventType.SHOW.name,
                "premiere" to EventType.SHOW.name,
                "shows" to EventType.SHOW.name,
                "benefiz - show" to EventType.SHOW.name
            )
    }
}

/** [url] with the `termin` parameter the site's calendar opens an event's dialog by. */
private fun withTermin(
    url: String,
    id: String
): String {
    val query = URI(url).rawQuery
    return "${url.substringBefore('#')}${if (query.isNullOrEmpty()) "?" else "&"}termin=$id"
}

/** The site writes Windows line ends and pads lines with spaces. */
private fun cleanText(text: String): String? =
    text
        .replace("\r\n", "\n")
        .lines()
        .joinToString("\n") { it.trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
        .ifEmpty { null }
