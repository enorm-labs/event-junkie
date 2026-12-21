package de.norm.events.scraper.theplayce

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.readTreeOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime

/**
 * Pure parser for the calendar of potsdamerplatz.de, an Astro site. The entries are the `props` of one island, in Astro's
 * serialised form, where every value is a `[type, value]` pair.
 *
 * The calendar covers the whole quarter and has no venue field. An entry's text ends with a `📍` line, and that line decides
 * whether the entry is at The Playce. Without one, the entry has to name the building in its prose. A weekly entry's `start`
 * is its first evening, which can be months ago, and `recurringText` names the weekday.
 */
class ThePlayceEventsPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(document: Document): List<ThePlayceEntry> {
        val entries =
            document
                .select("astro-island[props]")
                .map { it.attr("props") }
                .firstOrNull { "\"entries\"" in it }
                ?.let { SCRAPER_JSON.readTreeOrNull(it, logger) { "Unreadable calendar on the Potsdamer Platz page" } }
                ?.list("entries")
        if (entries == null) {
            logger.warn { "No calendar island on the Potsdamer Platz page" }
            return emptyList()
        }
        val atThePlayce = entries.filter { isAtThePlayce(it.text("text")) && !isOutOfScope(it) }
        logger.info { "Found ${entries.size} Potsdamer Platz entries, ${atThePlayce.size} of them events at The Playce" }
        return atThePlayce.mapSkippingFailures(logger, "Potsdamer Platz entry", ::entry)
    }

    private fun entry(node: JsonNode): ThePlayceEntry {
        val title = node.text("name").trim()
        val slug = node.text("slug")
        require(title.isNotBlank() && slug.isNotBlank()) { "Entry without a name or a slug" }
        val start = requireNotNull(berlinTime(node.text("start"))) { "$slug has no start" }
        val end = berlinTime(node.text("end"))
        val text = node.text("text")
        val types = node.names("types")
        return ThePlayceEntry(
            slug = slug,
            title = title,
            subtitle = node.text("subtext").trim().ifBlank { null },
            description = plainText(text),
            eventType = eventType(title, types),
            start = start,
            end = end,
            endTime = end?.toLocalTime() ?: closingHour(text),
            weekday =
                if (node.path("recurring").path(1).asBoolean(false)) {
                    val rhythm = node.text("recurringText")
                    requireNotNull(WEEKLY.matchEntire(rhythm.trim())?.let { parseGermanWeekday(it.groupValues[1]) }) { "$slug recurs $rhythm" }
                } else {
                    null
                },
            free = FREE_TAG in node.names("tag"),
            forChildren = CHILDREN in types,
            imageUrl =
                node
                    .path("heroImage")
                    .path(1)
                    .text("url")
                    .ifBlank { null }
        )
    }

    private fun isAtThePlayce(text: String): Boolean {
        val place = text.lines().filter { PLACE_MARK in it }.joinToString("\n")
        return THE_PLAYCE.containsMatchIn(place.ifBlank { text })
    }

    /** A market, a class, a run and a shop promotion. EVENT_SCOPE.md §3.2 and §3.7 keep them out of every list. */
    private fun isOutOfScope(node: JsonNode): Boolean = node.names("types").any { it in OUT_OF_SCOPE_TYPES } || PARTICIPATION.containsMatchIn(node.text("name"))

    private fun eventType(
        title: String,
        types: Set<String>
    ): String =
        when {
            GAMES in types -> EventType.QUIZ.name
            PARTY.containsMatchIn(title) -> EventType.PARTY.name
            else -> mapEventType(title) ?: EventType.OTHER.name
        }

    /** The hour a line such as `17 - 20 Uhr` ends on. A weekly entry has no `end`. */
    private fun closingHour(text: String): LocalTime? =
        HOURS.find(text)?.let { match ->
            LocalTime.of(match.groupValues[1].toInt() % HOURS_PER_DAY, match.groupValues[2].ifEmpty { "0" }.toInt())
        }

    private fun berlinTime(instant: String): LocalDateTime? =
        instant.ifBlank { null }?.let { OffsetDateTime.parse(it).atZoneSameInstant(BERLIN).toLocalDateTime() }

    /** The Markdown [text] without its marks, its link targets and the photo credit. */
    private fun plainText(text: String): String? =
        text
            .lines()
            .filterNot { PHOTO_CREDIT in it }
            .joinToString("\n")
            .replace(LINK, "$1")
            .replace("**", "")
            .replace(BLANK_LINES, "\n\n")
            .trim()
            .ifBlank { null }

    private fun JsonNode.text(field: String): String = path(field).path(1).asString("")

    private fun JsonNode.list(field: String): List<JsonNode>? =
        path(field)
            .path(1)
            .takeIf { it.isArray }
            ?.toList()
            ?.map { it.path(1) }

    private fun JsonNode.names(field: String): Set<String> = list(field).orEmpty().map { it.text("name") }.toSet()

    private companion object {
        const val PLACE_MARK = "📍"
        const val PHOTO_CREDIT = "Foto Credits"
        const val FREE_TAG = "Kostenlos"
        const val CHILDREN = "Kids"
        const val GAMES = "Spiele"
        const val HOURS_PER_DAY = 24
        val OUT_OF_SCOPE_TYPES = setOf("Market", "Shopping", "Fashion", "Sport")
        val PARTICIPATION = Regex("""workshop|\w*markt\b|\bmarket\b""", RegexOption.IGNORE_CASE)
        val THE_PLAYCE = Regex("""the playce|manifesto market|soot bar""", RegexOption.IGNORE_CASE)
        val PARTY = Regex("""\bparty\b""", RegexOption.IGNORE_CASE)
        val WEEKLY = Regex("""jeden\s+(\p{L}+)""", RegexOption.IGNORE_CASE)
        val HOURS = Regex("""\b\d{1,2}(?:[:.]\d{2})?\s*(?:-|–|bis)\s*(\d{1,2})(?:[:.](\d{2}))?\s*Uhr""")
        val LINK = Regex("""\[([^\]]*)]\([^)]*\)""")
        val BLANK_LINES = Regex("""\n\s*\n""")
    }
}
