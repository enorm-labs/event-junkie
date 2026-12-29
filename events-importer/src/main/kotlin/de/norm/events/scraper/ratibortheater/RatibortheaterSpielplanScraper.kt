package de.norm.events.scraper.ratibortheater

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * Pure HTML parser for the Ratibortheater's Spielplan (`/spielplan`). A `li.schedule__item` is one
 * performance, and its `time[datetime]` holds the date and the time, `2026-12-30 20:00`.
 *
 * The title can run over two lines. The second line is a subtitle, except where the break cuts
 * a title in two (`30 Jahre - 30 Events:<br>Bring Dein Ding`). A show for school groups says so in
 * that line, and is out of scope.
 */
class RatibortheaterSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> = document.select("li.schedule__item").parseListing(logger, "Ratibortheater performance", url = baseUrl, ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val lines = titleLines(row)
        val stamp = row.attrAt("time[datetime]", "datetime")
        val date = stamp?.let { parseIsoDate(it.substringBefore(' ')) }
        val time = parseClockPrefix(stamp?.substringAfter(' ', ""))
        if (lines.isEmpty() || date == null) {
            logger.warn { "Ratibortheater row without a title or a date ($lines, $stamp), skipping it" }
            return null
        }
        val (title, subtitle) = titleAndSubtitle(lines)
        if (SCHOOL_GROUPS.containsMatchIn(lines.joinToString(" "))) {
            logger.info { "Skipping Ratibortheater performance on $date: a show for school groups ($title)" }
            return null
        }
        val showPage = row.selectFirst(".schedule__show-desc a[href*=/shows/]")?.absUrl("href").blankToNull()
        val description =
            row
                .selectFirst(".schedule__show-desc")
                ?.clone()
                ?.apply { select("a[href*=/shows/]").remove() }
                ?.descriptionText()
        val key = showPage?.let(::lastPathSegment) ?: SlugGenerator.slugify(title)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            eventType = EventType.COMEDY.name,
            eventDate = date,
            startTime = time,
            sourceUrl = showPage ?: SPIELPLAN,
            sourceId = "${EventSource.RATIBORTHEATER.sourceIdPrefix}$key-$date-${time?.toString()?.replace(":", "") ?: "day"}",
            ticketUrl = row.attrAt(".schedule__show-tickets a[href]", "href"),
            soldOut = row.selectFirst(".schedule__show-tickets .icon--sold-out") != null
        )
    }

    private companion object {
        const val SPIELPLAN = "https://www.ratibortheater.de/spielplan"
        val SCHOOL_GROUPS = Regex("""für Schulgruppen""", RegexOption.IGNORE_CASE)

        /** A first line that the break cuts mid-title: it ends on `:`, `&` or `-`, or on a short word such as `Ein`. */
        val CUT_TITLE = Regex("""(?:[:&\-–]|\s\p{L}{1,3})$""")

        /** The label's text nodes, split at each `<br>`. */
        fun titleLines(row: Element): List<String> {
            val label = row.selectFirst("label.schedule__show-name") ?: return emptyList()
            val lines = mutableListOf(StringBuilder())
            label.childNodes().forEach { node ->
                when {
                    node is Element && node.normalName() == "br" -> lines += StringBuilder()
                    node is TextNode -> lines.last().append(node.text())
                }
            }
            return lines.map { it.toString().collapseWhitespace() }.filter { it.isNotEmpty() }
        }

        fun titleAndSubtitle(lines: List<String>): Pair<String, String?> {
            val first = lines.first()
            val rest = lines.drop(1).joinToString(" ").blankToNull()
            return when {
                rest == null -> first to null
                CUT_TITLE.containsMatchIn(first) -> "$first $rest" to null
                else -> first to rest
            }
        }
    }
}
