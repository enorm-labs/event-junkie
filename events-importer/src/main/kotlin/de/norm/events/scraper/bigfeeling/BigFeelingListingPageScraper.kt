package de.norm.events.scraper.bigfeeling

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.forChildren
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.OffsetDateTime

/** One of the BigFeeling halls in Bernau, by the name its cards print in `bf-event__standort`. */
enum class BigFeelingVenue(
    val eventSource: EventSource,
    val standort: String
) {
    STADTHALLE(EventSource.STADTHALLE_AM_STEINTOR, "Stadthalle am Steintor"),
    S_ARENA(EventSource.S_ARENA_BERNAU, "S Arena Bernau"),
    OFENHAUS(EventSource.OFENHAUS_AM_GASWERK, "Ofenhaus am Gaswerk")
}

/**
 * Pure parser for the BigFeeling programme on `/de/veranstaltungen`, one Drupal view of all three halls. Each card prints the
 * start with its UTC offset, the categories, the title, the hall, the poster and the link to the event's page on the hall's
 * own site. Only the `venue`'s cards are kept.
 *
 * The categories type the night: `Konzerte` and `Comedy` decide it, the others leave it to the title. A title word
 * ([VENUE_KEYWORDS]) beats them. A recurring night's date tail (`Ü50 Party 01/2027 - 29.01.2027`) is cut from the title. `Für Kinder` marks a
 * show for children (EVENT_SCOPE.md §3.5), and filed under it alone the night is a show. A card filed under `Sport` is
 * dropped, which drops the fight nights too (§3.1).
 */
class BigFeelingListingPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String,
        venue: BigFeelingVenue
    ): List<ScrapedEvent> =
        document
            .select(CARD)
            .filter { it.selectFirst(STANDORT)?.text()?.trim() == venue.standort }
            .filterNot { card -> categoriesOf(card).any { it == SPORT } }
            .parseListing(logger, "BigFeeling card", url = baseUrl) { toScrapedEvent(it, venue.eventSource) }
            .distinctBy { it.sourceId }

    private fun toScrapedEvent(
        card: Element,
        source: EventSource
    ): ScrapedEvent? {
        val link = card.selectFirst(TITLE_LINK) ?: return null
        val url = link.absUrl("href").takeIf { it.startsWith("http") } ?: return null
        val cleaned = cleanEventTitle(withoutDateTail(withoutPostponement(link.text())))
        val title = cleaned.text.blankToNull() ?: return null
        val start =
            card
                .selectFirst(DATE)
                ?.attr("datetime")
                ?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(BERLIN) }.getOrNull() } ?: return null
        val categories = categoriesOf(card)
        val event =
            ScrapedEvent(
                title = title,
                eventType =
                    typeOf(categories, title).let {
                        if (it == EventType.CONCERT.name &&
                            categories == listOf(FOR_CHILDREN)
                        ) {
                            EventType.SHOW.name
                        } else {
                            it
                        }
                    },
                typeIsFallback = categories.none { it in TYPE_BY_CATEGORY } && venueKeywordType(title) == null,
                eventDate = start.toLocalDate(),
                startTime = start.toLocalTime(),
                imageUrl = card.selectFirst(POSTER)?.absUrl("src")?.takeIf { it.startsWith("http") },
                sourceUrl = url,
                sourceId = "${source.sourceIdPrefix}${url.trimEnd('/').substringAfterLast('/')}",
                soldOut = cleaned.soldOut
            )
        return if (FOR_CHILDREN in categories) event.forChildren(FOR_CHILDREN) else event
    }

    private fun categoriesOf(card: Element): List<String> = card.select(CATEGORY).map { it.text().trim() }.filter { it.isNotEmpty() }

    private companion object {
        const val CARD = "article.bf-program-card"
        const val STANDORT = ".bf-event__standort"
        const val TITLE_LINK = ".bf-program-card__title a[href]"
        const val DATE = "time.bf-program-card__date[datetime]"
        const val POSTER = ".bf-program-card__poster img[src]"
        const val CATEGORY = ".bf-program-card__category .field__item"

        const val SPORT = "Sport"
        const val FOR_CHILDREN = "Für Kinder"

        val TYPE_BY_CATEGORY: Map<String, String> = mapOf("Konzerte" to EventType.CONCERT.name, "Comedy" to EventType.COMEDY.name)

        /**
         * The halls' own title words. They beat the categories, which file a party show (`VENGA VENGA`, event 18057) and a
         * travesty revue (event 18075) under `Comedy`.
         */
        val VENUE_KEYWORDS: Map<String, String> =
            mapOf(
                "TECHNOARENA" to EventType.PARTY.name,
                "VENGA VENGA" to EventType.PARTY.name,
                "Tanzmusik" to EventType.PARTY.name,
                "Varieté" to EventType.SHOW.name,
                "Travestie" to EventType.SHOW.name,
                "Musical" to EventType.SHOW.name
            )

        private val VENUE_KEYWORD_PATTERNS: List<Pair<Regex, String>> =
            VENUE_KEYWORDS.map { (keyword, type) -> Regex("""(?<!\p{L})${Regex.escape(keyword)}(?!\p{L})""", RegexOption.IGNORE_CASE) to type }

        fun venueKeywordType(title: String): String? = VENUE_KEYWORD_PATTERNS.firstOrNull { (pattern, _) -> pattern.containsMatchIn(title) }?.second

        fun typeOf(
            categories: List<String>,
            title: String
        ): String =
            venueKeywordType(title)
                ?: categories.firstNotNullOfOrNull { TYPE_BY_CATEGORY[it] }
                ?: inferConcertVenueType(title)
    }
}
