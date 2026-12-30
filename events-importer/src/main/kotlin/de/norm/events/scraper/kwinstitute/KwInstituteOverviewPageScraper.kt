package de.norm.events.scraper.kwinstitute

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.endOn
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isPlaceholderName
import de.norm.events.scraper.parseGermanShortDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

/**
 * Pure HTML parser for KW's event list (`/en/events`). Each teaser prints its categories
 * (`Performance, Reading`), a meta line `Sat, 09.01.27, 17:00–17:30  (en)` and a title whose `<br>`
 * splits the name from the work: `Lauryn Youden` over `gravel-soaked ribbon`.
 *
 * The list holds the whole house programme. Tours and workshops are things a visitor takes part in
 * (EVENT_SCOPE.md §3.2), and so is a teaser with no category, such as the `Free Thursday` opening
 * hours, so [isParticipationFormat] drops them. The category decides, not the title: `Palm Readings`
 * and `Tarot Card Readings` are workshops. `Pogo Bar` names the house's monthly live-art series in
 * its basement, and is a show.
 */
class KwInstituteOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("div.block--teaser--event a.teaser__inner[href]")
            .filterNot { isParticipationFormat(categoriesOf(it)) }
            .parseListing(logger, "KW event teaser", url = baseUrl) { parseTeaser(it) }

    private fun parseTeaser(teaser: Element): ScrapedEvent? {
        val (title, subtitle) =
            titleLines(teaser.selectFirst(".teaser__title p")) ?: run {
                logger.warn { "KW teaser ${teaser.attr("href")} has no title, skipping" }
                return null
            }
        val meta = teaser.textAt(".teaser__meta")?.let(META::find)
        val eventDate = meta?.let { parseGermanShortDate(it.groupValues[1]) }
        if (eventDate == null) {
            logger.warn { "Could not parse the date of KW event '$title', skipping" }
            return null
        }
        val startTime = meta.groupValues[2].ifEmpty { null }?.let(::parseTime)
        val endTime = meta.groupValues[3].ifEmpty { null }?.let(::parseTime)
        val types = categoriesOf(teaser).map(::typeOf).distinct()
        val sourceUrl = teaser.absUrl("href")
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            eventType = types.first().name,
            extraEventTypes = types.drop(1).toSet(),
            eventDate = eventDate,
            startTime = startTime,
            endDate = endTime?.let { endOn(eventDate, startTime, it) },
            endTime = endTime,
            imageUrl = teaser.selectFirst("img[data-srcset]")?.let(::widestImage),
            sourceUrl = sourceUrl,
            sourceId = kwSourceId(sourceUrl),
            artists = artistsOf(title, subtitle, types.first())
        )
    }

    private fun categoriesOf(teaser: Element): List<String> =
        teaser
            .textAt(".teaser__label")
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    private companion object {
        /** The date, then an optional clock range: `Fri, 08.01.27, 20:00–21:30  (en)`. */
        val META = Regex("""(\d{1,2}\.\d{1,2}\.\d{2})(?:,\s*(\d{1,2}:\d{2})(?:\s*[–-]\s*(\d{1,2}:\d{2}))?)?""")
    }
}

/** A participation format: no category at all, or only `Tour` and `Workshop`. */
internal fun isParticipationFormat(categories: List<String>): Boolean = categories.all { it.lowercase() in PARTICIPATION_FORMATS }

private val PARTICIPATION_FORMATS = setOf("tour", "workshop")

private fun typeOf(category: String): EventType =
    when (category.lowercase()) {
        "concert" -> EventType.CONCERT
        "performance", "pogo bar" -> EventType.SHOW
        "reading", "talk", "lecture", "book launch" -> EventType.READING
        "screening", "film" -> EventType.SCREENING
        else -> EventType.OTHER
    }

/** The first `<br>` line of a title and, joined, the lines after it; blank lines (`&nbsp;`) dropped. */
internal fun titleLines(element: Element?): Pair<String, String?>? {
    val lines =
        element
            ?.textLines()
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
    val title = lines.firstOrNull() ?: return null
    return title to lines.drop(1).joinToString(" ").ifBlank { null }
}

/**
 * A concert bills its title. Any other format bills the name before the work, `Lauryn Youden` over
 * `gravel-soaked ribbon` or `Alina Schmuch – Mouth of the Waterway`, and only when the title names a
 * work at all; the partners of an `In conversation with` line are guests.
 */
private fun artistsOf(
    title: String,
    subtitle: String?,
    type: EventType
): List<ScrapedArtist> {
    val namesWork = subtitle != null || WORK_DASH in title
    if (type != EventType.CONCERT && !namesWork) return emptyList()
    val headliner = title.substringBefore(WORK_DASH).trim()
    val guests =
        subtitle
            ?.let { CONVERSATION.matchEntire(it) }
            ?.groupValues
            ?.get(1)
            ?.split(GROUP)
            ?.map { it.trim() }
            .orEmpty()
    return (listOf(ScrapedArtist(headliner, ArtistRole.HEADLINER)) + guests.map { ScrapedArtist(it, ArtistRole.GUEST) })
        .filter { it.name.isNotBlank() && !isNonArtistName(it.name) && !isPlaceholderName(it.name) }
}

private const val WORK_DASH = " – "
private val CONVERSATION = Regex("""^In conversation with (.+)$""", RegexOption.IGNORE_CASE)
private val GROUP = Regex(""",\s*|\s+and\s+""")

/** The widest entry of an `img`'s `data-srcset`, which lazy loading fills in place of `src`. */
internal fun widestImage(img: Element): String? =
    img
        .attr("data-srcset")
        .split(',')
        .mapNotNull { SRCSET_ENTRY.matchEntire(it.trim()) }
        .maxByOrNull { it.groupValues[2].toInt() }
        ?.let { entry -> runCatching { resolveUrl(img.baseUri(), entry.groupValues[1]) }.getOrNull() }

private val SRCSET_ENTRY = Regex("""^(\S+)\s+(\d+)w$""")

/** The English event page's last path segment, `lauryn-youden-gravel-soaked-ribbon`. */
internal fun kwSourceId(url: String): String = "${EventSource.KW_INSTITUTE.sourceIdPrefix}${URI(url).path.trimEnd('/').substringAfterLast('/')}"
