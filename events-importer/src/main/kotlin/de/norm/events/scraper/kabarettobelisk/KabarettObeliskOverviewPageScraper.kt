package de.norm.events.scraper.kabarettobelisk

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.RESERVIX_EVENT_ID
import de.norm.events.scraper.RESERVIX_VENUE_CARDS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.classifyByGenreKeyword
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.reservixCardClock
import de.norm.events.scraper.reservixCardDate
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private val logger = KotlinLogging.logger {}

/**
 * Pure parser for one page of the Obelisk's Reservix venue listing. The card's `h3` bills
 * `<show> - <performers>`, and a show with a long title names its performers in the card's
 * subtitle instead ([obeliskBilling]). Every row is cabaret or comedy unless its title names
 * a reading, or its card names a musical (`Zwei Leben - Potsdamer Musical Ladies`, events 18896 and 18897), which is a show.
 */
class KabarettObeliskOverviewPageScraper {
    fun scrape(document: Document): List<ScrapedEvent> =
        document
            .select(RESERVIX_VENUE_CARDS)
            .mapSkippingFailures(logger, { card -> "a Kabarett Obelisk card: ${card.attr("href")}" }) { parseCard(it) }

    private fun parseCard(card: Element): ScrapedEvent? {
        val url = card.absUrl("href")
        val id = RESERVIX_EVENT_ID.find(url)?.groupValues?.get(1)
        val rawTitle = card.textAt("h3")
        val times = card.select("time").joinToString(" ") { it.text() }
        val date = reservixCardDate(times)
        if (id == null || rawTitle.isNullOrBlank() || date == null) {
            logger.warn { "Skipping a Kabarett Obelisk card without an id, a title or a date: $url" }
            return null
        }
        val billing = obeliskBilling(rawTitle, card.textAt(".c-event-item__subtitle"))
        return ScrapedEvent(
            title = billing.title,
            subtitle = billing.performance,
            eventType = classifyByGenreKeyword(billing.title) ?: if (MUSICAL.containsMatchIn(rawTitle)) EventType.SHOW.name else EventType.COMEDY.name,
            eventDate = date,
            startTime = reservixCardClock(times),
            imageUrl = card.imgSrcAt("img"),
            sourceUrl = url,
            sourceId = "${EventSource.KABARETT_OBELISK.sourceIdPrefix}$id",
            ticketUrl = url,
            artists = billing.performers.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }
        )
    }
}

/** A card's show title, its performers, and the performance it is, such as `Premiere`. */
internal data class ObeliskBilling(
    val title: String,
    val performers: List<String>,
    val performance: String? = null
)

/**
 * The Obelisk bills `<show> - <performers>`: `In der Blüte meiner Abnutzung - Michael Ranz`. A show
 * with a long title names its performers in the card's subtitle, and then the title after the hyphen
 * is a second title: `Das Dschungelcamp in Sanssouci - Das Dschungel-Dschingel-Camp in Sanssouci`.
 * A trailing performance marker leaves the billing for the subtitle (`… - Michael Ranz und Edgar May -
 * Premiere`), and a title with no hyphen is the ensemble's own show, which bills nobody. A second title
 * can end in a full stop with the hyphen right after it, `… Frauen auch.- Marie Rose Klee`.
 */
internal fun obeliskBilling(
    rawTitle: String,
    cardSubtitle: String?
): ObeliskBilling {
    val parts =
        rawTitle
            .split(DASH)
            .map { it.trim(' ', '"', '“', '„') }
            .filter { it.isNotEmpty() }
            .toMutableList()
    val performance = parts.lastOrNull()?.takeIf { parts.size > 1 && PERFORMANCE.matches(it) }?.also { parts.removeAt(parts.lastIndex) }
    val subtitle = cardSubtitle?.blankToNull()
    return when {
        subtitle != null -> ObeliskBilling(parts.first(), performers(subtitle), performance)
        parts.size > 1 -> ObeliskBilling(parts.dropLast(1).joinToString(" - "), performers(parts.last()), performance)
        else -> ObeliskBilling(parts.firstOrNull() ?: rawTitle.trim(), emptyList(), performance)
    }
}

/** `Bella Liere, Andreas Zieger und Lutz Andres`, `Comedy mit Tatjana Meissner`; a phrase opened by an article names nobody. */
private fun performers(billing: String): List<String> {
    val names = billing.replaceFirst(FORMAT_WITH, "").trim()
    if (PHRASE.containsMatchIn(names)) return emptyList()
    return names
        .split(',')
        .flatMap { splitSegmentOnConjunctions(it.trim()) }
        .mapNotNull { it.trim().blankToNull() }
        .filterNot(::isNonArtistName)
}

private val DASH = Regex("""(?:\s|(?<=\.))[-–]\s""")

/** `Premiere`, `1. Voraufführung`, `BUCHPREMIERE`: one performance of a show, not a performer. */
private val PERFORMANCE =
    Regex("""(?:\d+\.\s*)?(?:voraufführung|premiere|buchpremiere|dernière|derniere|generalprobe)""", RegexOption.IGNORE_CASE)

private val FORMAT_WITH = Regex("""^(?:comedy|kabarett)\s+mit\s+""", RegexOption.IGNORE_CASE)

private val PHRASE = Regex("""^(?:ein|eine|einer|der|die|das|mit)\b""", RegexOption.IGNORE_CASE)

private val MUSICAL = Regex("""\bmusicals?\b""", RegexOption.IGNORE_CASE)
