package de.norm.events.scraper.apostelpaulus

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.time.Instant

/**
 * Pure parser for one page of the parish's ChurchDesk event widget. The page is a Next.js render, and its
 * `__NEXT_DATA__` script holds the page's events as JSON under `props.pageProps.widget`, with the page
 * number and the page count beside them. The start is UTC. `contributor` names the performers, and
 * `price` the price, then the box office after a ` | `.
 *
 * The widget is the parish's whole concert calendar, so a service (`Gottesdienst`, the `Marktmusik mit
 * Segen`) and a classical night are dropped here (EVENT_SCOPE.md §3.4).
 */
class ApostelPaulusKircheWidgetScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        widget(document)
            ?.path("items")
            ?.toList()
            .orEmpty()
            .parseListing(logger, "Apostel-Paulus-Kirche event", url = baseUrl, ::parseItem)

    /** The next widget page (`…/event/<widget>/2/-`), or null on the last page. */
    fun nextPage(
        document: Document,
        url: String
    ): String? {
        val widget = widget(document) ?: return null
        val page = widget.path("pageNumber").asInt(0)
        if (page < 1 || page >= widget.path("totalPages").asInt(0)) return null
        return PAGE_PATH.replace(url) { "/${page + 1}/${it.groupValues[1]}" }.takeIf { it != url }
    }

    private fun widget(document: Document): JsonNode? =
        document
            .selectFirst("script#__NEXT_DATA__")
            ?.data()
            ?.let { SCRAPER_JSON.readTreeOrNull(it, logger) { "Apostel-Paulus-Kirche widget data is not JSON, skipping the page" } }
            ?.path("props")
            ?.path("pageProps")
            ?.path("widget")
            ?.takeIf { it.isObject }

    private fun parseItem(item: JsonNode): ScrapedEvent? {
        val id = item.path("id").asLong(0)
        val title = item.stringOrNull("title")
        val start = item.stringOrNull("startDate")?.let { Instant.parse(it).atZone(BERLIN) }
        val url = item.stringOrNull("url")
        if (title == null || start == null || url == null) {
            logger.warn { "Apostel-Paulus-Kirche event $id has no title, start or URL, skipping" }
            return null
        }
        val contributor = item.stringOrNull("contributor")
        val categories = item.path("eventCategories").mapNotNull { it.stringOrNull("title") }
        if (isOutOfScope(title, contributor, categories)) {
            logger.info { "Skipping Apostel-Paulus-Kirche event $id ('$title'): a service or a classical night" }
            return null
        }
        val price = item.stringOrNull("price")?.substringBefore(" | ")?.trim()
        val prices = euroAmounts(price)
        val end = item.takeUnless { it.path("hideEndTime").asBoolean(false) }?.stringOrNull("endDate")?.let { Instant.parse(it).atZone(BERLIN) }
        return ScrapedEvent(
            title = title,
            eventType = EventType.CONCERT.name,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = end?.toLocalDate()?.takeIf { it != start.toLocalDate() },
            endTime = end?.takeIf { it.isAfter(start) }?.toLocalTime(),
            imageUrl = item.path("image").stringOrNull("largeURL"),
            sourceUrl = url,
            sourceId = "${EventSource.APOSTEL_PAULUS_KIRCHE.sourceIdPrefix}$id",
            genre = GENRES.entries.firstOrNull { (word, _) -> word.containsMatchIn("$title $contributor") }?.value,
            pricePresale = prices.minOrNull(),
            priceNote = price?.takeIf { prices.isNotEmpty() || detectFree(priceNote = it) },
            free = detectFree(pricePresale = prices.minOrNull(), priceNote = price),
            status = if (item.stringOrNull("cancelledAt") == null) EventStatus.SCHEDULED.name else EventStatus.CANCELLED.name,
            artists = if (CANDLELIGHT.containsMatchIn(title)) emptyList() else performers(contributor)
        )
    }

    private companion object {
        /** `/1/-` at the end of a widget URL: the page number, then the filter slot. */
        val PAGE_PATH = Regex("""/\d+/([^/]*)$""")

        /** A touring string quartet that plays other acts' songs and goes unnamed, as at the Theater im Delphi. */
        val CANDLELIGHT = Regex("""^\s*candlelight\b""", RegexOption.IGNORE_CASE)

        val GENRES =
            linkedMapOf(
                Regex("""\bgospel\b""", RegexOption.IGNORE_CASE) to "Gospel",
                Regex("""\bjazz\b""", RegexOption.IGNORE_CASE) to "Jazz",
                Regex("""\btango\b""", RegexOption.IGNORE_CASE) to "Tango"
            )
    }
}

/** A service, or a night of orchestral or period music (EVENT_SCOPE.md §3.4). A Candlelight programme is neither. */
internal fun isOutOfScope(
    title: String,
    contributor: String?,
    categories: List<String>
): Boolean {
    if (categories.any { it.startsWith("Gottesdienst") } || SERVICE.containsMatchIn(title)) return true
    if (title.trimStart().startsWith("candlelight", ignoreCase = true)) return false
    return ORCHESTRA.containsMatchIn("$title $contributor") || CLASSICAL_TITLE.containsMatchIn(title)
}

/**
 * The acts [contributor] names: `Agnes Hapsari (Klavier, Gesang), Charlotte Joerges (Saxophon)`. A part in
 * parentheses lists instruments, a `Leitung:` part names a conductor, and a `(Tanz)` part names dancers, so
 * none of them is an act. A band named before its members keeps the name: `Sunny Doom: Katharina Klanke (…)`.
 */
internal fun performers(contributor: String?): List<ScrapedArtist> =
    contributor
        ?.let(::topLevelParts)
        .orEmpty()
        .filterNot { DANCERS.containsMatchIn(it) || CONDUCTOR.containsMatchIn(it) }
        .mapNotNull { part ->
            part
                .substringBefore(": ")
                .replace(PARENTHESES, "")
                .replace(ENSEMBLE_WORD, "")
                .trim()
                .trim { it in QUOTES }
                .trim()
                .blankToNull()
        }.filterNot(::isNonArtistName)
        .distinct()
        .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }

/** [text] split at each comma outside parentheses. */
private fun topLevelParts(text: String): List<String> {
    val parts = mutableListOf<String>()
    var depth = 0
    var start = 0
    text.forEachIndexed { index, char ->
        when (char) {
            '(' -> depth++
            ')' -> depth = (depth - 1).coerceAtLeast(0)
            ',' -> if (depth == 0) parts += text.substring(start, index).also { start = index + 1 }
        }
    }
    parts += text.substring(start)
    return parts.map { it.trim() }.filter { it.isNotEmpty() }
}

/** A service, a blessing or a devotion: `Festgottesdienst`, `Christmette`, `Marktmusik mit Segen`, `Andacht`. */
private val SERVICE = Regex("""gottesdienst|christmette|andacht|\bsegen\b""", RegexOption.IGNORE_CASE)

/** An orchestra or chamber symphony that plays the night: `Kammersymphonie Berlin`, `Festival Orchester Berlin`. */
private val ORCHESTRA = Regex("""orchester|sinfonie|symphonie|philharmon""", RegexOption.IGNORE_CASE)

/** A title that bills a period or a composer of the classical canon: `Musik von Corelli und Händel`, `Beethoven - From One to Four`. */
private val CLASSICAL_TITLE =
    Regex("""\b(?:barock|wiener klassik|oratorium|bach|beethoven|händel|mozart|vivaldi|corelli|haydn|schubert|brahms)\b""", RegexOption.IGNORE_CASE)

private val DANCERS = Regex("""\(\s*tanz\s*\)""", RegexOption.IGNORE_CASE)
private val CONDUCTOR = Regex("""^(?:musikalische\s+)?leitung\b""", RegexOption.IGNORE_CASE)
private val PARENTHESES = Regex("""\s*\([^)]*\)""")
private val ENSEMBLE_WORD = Regex("""^Kammerensemble\s+""")
private val QUOTES = setOf('‘', '’', '\'', '"', '„', '“', '”', '»', '«')
