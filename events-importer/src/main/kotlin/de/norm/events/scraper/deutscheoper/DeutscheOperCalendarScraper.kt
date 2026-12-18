package de.norm.events.scraper.deutscheoper

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.endOn
import de.norm.events.scraper.germanDecimals
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.splitPromoterCredit
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.parser.Parser
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.net.URI
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** One page of the calendar: its in-scope [events], and whether the calendar says it is the [last] page. */
data class DeutscheOperCalendarPage(
    val events: List<ScrapedEvent>,
    val last: Boolean
)

/**
 * Pure parser for one page of the Deutsche Oper Berlin calendar feed, `/de_DE/event.json`, which the calendar page calls.
 * A row is one performance: `IdEventDate` keys it, and `EventOrderValue` (`202701141900-9`) holds its date and start.
 * `DateFrom` is the first night of a series, so it is never read.
 *
 * The house's `ContentCategory` decides the scope (EVENT_SCOPE.md §3.4): only a music category in [MUSIC] is kept, on one
 * of the house's own stages. That drops opera, ballet, classical and chamber music, tours (`Führung`), the Unlimited Salon's
 * talks and the Atelier workshops, which file no music category. The Tischlereikonzerte are kept by title, although the
 * house files them as `Klassik`. Children's productions are dropped, and so is a night the feed places at another venue.
 * `Pop` is the Late Night and Glam Night club nights, a party; every other kept night is a concert.
 * The `In Kooperation mit` co-production line names the promoters, one per partner it lists.
 */
class DeutscheOperCalendarScraper {
    private val logger = KotlinLogging.logger {}

    /** The page, or null when the body is not the calendar's JSON. */
    fun scrape(
        json: String,
        baseUrl: String
    ): DeutscheOperCalendarPage? {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Deutsche Oper calendar response is not JSON" } ?: return null
        val rows = root.get("EventOverview")?.takeIf { it.isArray } ?: return null
        val base = URI(baseUrl)
        val events = rows.toList().parseListing(logger, "a Deutsche Oper performance", url = baseUrl) { parseEvent(it, base) }
        return DeutscheOperCalendarPage(events, last = root.path("Pager").path("IsLastPage").asBoolean(true))
    }

    private fun parseEvent(
        node: JsonNode,
        base: URI
    ): ScrapedEvent? {
        val id = node.path("IdEventDate").asLong(0)
        val title = node.stringOrNull("Title")?.let { cleanEventTitle(Parser.unescapeEntities(it, false)).text }
        val start = node.stringOrNull("EventOrderValue")?.let(ORDER_VALUE::find)?.let { LocalDateTime.parse(it.value, ORDER_FORMAT) }
        val path = node.stringOrNull("Slug")?.takeIf { id > 0 }
        if (title == null || start == null || path == null) {
            logger.warn { "Deutsche Oper performance $id has no id, title, date or page, skipping" }
            return null
        }
        if (!inScope(node, title)) return null

        val content = node.stringOrNull("ContentCategory")
        val stage = node.stringOrNull("Location")
        val endTime = parseTime(node.stringOrNull("DateTimeEnd"))
        val (price, priceNote) = prices(node.stringOrNull("PriceValueMinMax"))
        return ScrapedEvent(
            title = title,
            subtitle = node.stringOrNull("OpusInfoShort")?.trim(),
            description = (node.stringOrNull("Description") ?: node.stringOrNull("OpusInfo"))?.trim(),
            eventType = if (content == CLUB_NIGHT) EventType.PARTY.name else EventType.CONCERT.name,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = endTime?.let { endOn(start.toLocalDate(), start.toLocalTime(), it) },
            endTime = endTime,
            room = stage,
            imageUrl = node.stringOrNull("PictureUri"),
            sourceUrl = base.resolve(path).toString(),
            sourceId = "${EventSource.DEUTSCHE_OPER_BERLIN.sourceIdPrefix}$id",
            ticketUrl = node.stringOrNull("PriceUrl"),
            genre = content?.takeIf { it in STYLES },
            pricePresale = price,
            priceNote = priceNote,
            soldOut = node.path("IsSoldOut").asBoolean(false),
            free = node.path("IsFreeEntry").asBoolean(false),
            status = if (node.path("IsCancled").asBoolean(false)) EventStatus.CANCELLED.name else EventStatus.SCHEDULED.name,
            artists = CANTADORAS.matchEntire(title)?.let { headlinersFromTitle(it.groupValues[1]) }.orEmpty(),
            promoters =
                node
                    .stringOrNull("CoProduction")
                    ?.let(COOPERATION::matchEntire)
                    ?.let { splitPromoterCredit(it.groupValues[1]) }
                    .orEmpty()
        )
    }

    /** A music night on one of the house's stages, and not for children. */
    private fun inScope(
        node: JsonNode,
        title: String
    ): Boolean {
        val music = node.stringOrNull("ContentCategory") in MUSIC || TISCHLEREIKONZERT.containsMatchIn(title)
        val forChildren = node.path("IsChildrenStatus").asBoolean(false) || node.stringOrNull("FormalCategory") == CHILDREN
        return node.stringOrNull("Location") in HOUSE_STAGES && music && !forChildren
    }

    /** `20,00 – 10,00 €`: the full price, and the reduced one as a note. */
    private fun prices(text: String?): Pair<BigDecimal?, String?> {
        val amounts = text?.let { germanDecimals(Parser.unescapeEntities(it, false)) }.orEmpty()
        val full = amounts.maxOrNull()
        val reduced = amounts.minOrNull()?.takeIf { full != null && it > BigDecimal.ZERO && it < full }
        return full to reduced?.let { "ermäßigt ${it.stripTrailingZeros().toPlainString()} €" }
    }

    private companion object {
        const val CHILDREN = "Kinder / Jugend"
        const val CLUB_NIGHT = "Pop"

        /** The house's own stages; the feed also lists its nights at the Philharmonie, a church, a cinema or a theatre. */
        val HOUSE_STAGES = setOf("Großes Haus", "Foyer", "Tischlerei")
        val MUSIC = setOf(CLUB_NIGHT, "Jazz", "Folk", "Sonstige Musik", "Neue Musik")
        val STYLES = setOf("Jazz", "Folk")
        val TISCHLEREIKONZERT = Regex("""\bTischlereikonzert\b""")

        /** `Cantadoras III: Sainkho Namtchylak & HMOT`: the series names its singers after the colon. */
        val CANTADORAS = Regex("""^Cantadoras\s+[IVXLC]+:\s*(.+)$""")
        val COOPERATION = Regex("""^In Kooperation mit (.+)$""")
        val ORDER_VALUE = Regex("""^\d{12}""")
        val ORDER_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmm")
    }
}
