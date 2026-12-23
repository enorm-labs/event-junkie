package de.norm.events.scraper.maaya

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.billsMarket
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseTecPage
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.tecCostAmounts
import de.norm.events.scraper.tecDateTime
import de.norm.events.scraper.tecDescription
import de.norm.events.scraper.tecFromPrice
import de.norm.events.scraper.tecImageUrl
import de.norm.events.scraper.tecSourceId
import de.norm.events.scraper.tecTermNames
import de.norm.events.scraper.tecText
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode

/**
 * Pure JSON parser for MAAYA Berlin's **The Events Calendar** REST API; the page shape and the field readers are [parseTecPage]'s.
 *
 * - **The category types the night**, and an event can carry several: `concert` wins over `party`, which wins over
 * `culture-community`. A night filed only under `culture-community` (a market, a festival day) is typed from its title.
 * - **A concert's title is its act.** The house's older billing, "CONCERT JIZZLE", also makes a concert of the rest of the title.
 * Party titles are series names ("Shattaland with DJ Limitlezz"), so a party bills only a description line made of DJs
 * alone: "DJ ABAN & DJ HORANI".
 * - **A night of "Arabic hits" is Arab-Pop**; any other night takes the house genre.
 * - **No event names an organizer or a venue**, and `cost` is empty; `website` is the ticket shop.
 * - **A market is dropped** (EVENT_SCOPE.md §3.2) when [billsMarket] holds for the title or the opening text, the
 * description's first paragraph: "MAAYA Christmas" names its Creative Market only there (#5812). A party that names
 * a market in a later paragraph stays.
 */
class MaayaApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrapePage(json: String): TecPage = parseTecPage(json, EventSource.MAAYA, ::toScrapedEvent)

    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val slug = event.stringOrNull("slug") ?: return null
        val start = event.tecDateTime("start_date") ?: return null
        val cleanedTitle = event.tecText("title")?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "MAAYA event '$slug' has no title, skipping" }
            return null
        }
        val description = event.tecDescription()
        if (billsMarket(title) || billsMarket(description?.substringBefore(PARAGRAPH_BREAK).orEmpty())) {
            logger.info { "Skipping MAAYA event '$slug': a market, out of scope" }
            return null
        }
        val concertAct = CONCERT_PREFIX.find(title)?.groupValues?.get(1)
        val categoryType = CATEGORY_TYPES.entries.firstOrNull { (category, _) -> category in categories(event) }?.value
        val eventType = if (concertAct != null) EventType.CONCERT.name else categoryType ?: inferUnmarkedTitleType(title)
        val end = event.tecDateTime("end_date")?.takeIf { it.isAfter(start) }
        val price = tecFromPrice(event.tecCostAmounts())

        return ScrapedEvent(
            title = title,
            description = description,
            genre = ARAB_POP.takeIf { listOfNotNull(title, description).any(ARABIC_HITS::containsMatchIn) },
            eventType = eventType,
            typeIsFallback = concertAct == null && categoryType == null,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            imageUrl = event.tecImageUrl(),
            sourceUrl = event.stringOrNull("url") ?: return null,
            sourceId = event.tecSourceId(EventSource.MAAYA, slug),
            ticketUrl = event.stringOrNull("website")?.takeIf { it.startsWith("http") },
            pricePresale = price,
            free = detectFree(pricePresale = price, title = title),
            soldOut = cleanedTitle.soldOut,
            artists = artists(eventType, concertAct ?: title, description)
        )
    }

    /** A concert bills its act, a party its line of DJs, and any other night nobody. */
    private fun artists(
        eventType: String,
        act: String,
        description: String?
    ): List<ScrapedArtist> =
        when (eventType) {
            EventType.CONCERT.name -> buildArtistsForEventType(act, subtitle = null, eventType = eventType)
            EventType.PARTY.name -> djLine(description)
            else -> emptyList()
        }

    /** The DJs of the first description line that names DJs and nothing else, with their `DJ` prefix. */
    private fun djLine(description: String?): List<ScrapedArtist> =
        description
            ?.lines()
            ?.firstOrNull { DJ_LINE.matches(it.trim()) }
            ?.let { line ->
                DJ_ITEM
                    .findAll(line)
                    .map { it.value }
                    .filterNot(::isNonArtistName)
                    .toList()
            }.orEmpty()
            .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }

    /** The category names, lower-cased; the API's `name` and `slug` agree here. */
    private fun categories(event: JsonNode): Set<String> = event.tecTermNames("categories").map { it.lowercase() }.toSet()

    private companion object {
        /** Checked in this order, so a concert that is also a party stays a concert. */
        val CATEGORY_TYPES =
            linkedMapOf(
                "concert" to EventType.CONCERT.name,
                "party" to EventType.PARTY.name
            )

        /** The venue's concert billing, "CONCERT JIZZLE" or "Konzert: Agnes Nunes"; the group is the act. */
        val CONCERT_PREFIX = Regex("""^(?:concert|konzert)\s*:?\s+(\S.*)$""", RegexOption.IGNORE_CASE)

        /** "Arabic hits from the Middle East to North Africa" (events 21185, 21186). */
        val ARABIC_HITS = Regex("""\barabic\s+hits\b""", RegexOption.IGNORE_CASE)

        const val ARAB_POP = "Arab-Pop"

        /** One `DJ <name>` item, its name up to three words. */
        const val DJ_ITEM_PATTERN = """\bDJ\s+[\p{L}\d][\p{L}\d'’.-]*(?:[ \t]+[\p{L}\d][\p{L}\d'’.-]*){0,2}"""
        val DJ_ITEM = Regex(DJ_ITEM_PATTERN)

        /** A line of `DJ <name>` items joined by `&` or `,`: "DJ ABAN & DJ HORANI" (event 21186). */
        val DJ_LINE = Regex("""$DJ_ITEM_PATTERN(?:[ \t]*[&,][ \t]*$DJ_ITEM_PATTERN)*""")

        /** The gap [tecDescription] writes between two paragraphs. */
        const val PARAGRAPH_BREAK = "\n\n"
    }
}
