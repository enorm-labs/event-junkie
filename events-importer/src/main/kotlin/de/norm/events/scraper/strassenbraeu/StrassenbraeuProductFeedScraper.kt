package de.norm.events.scraper.strassenbraeu

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.GERMAN_MONTH_NAMES
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionTextOf
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseGermanDayMonth
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/** One of the brewery's two bars, each a source of its own over the same product feed. */
enum class StrassenbraeuBar(
    val eventSource: EventSource
) {
    TAPROOM(EventSource.STRASSENBRAEU_TAPROOM),
    AUSSCHANK_2(EventSource.STRASSENBRAEU_AUSSCHANK_2);

    companion object {
        /** The bar a product's text names. A product that names no bar is at the Taproom, the brewery's home since 2015. */
        fun of(text: String): StrassenbraeuBar = if (AUSSCHANK_2_MARKER.containsMatchIn(text)) AUSSCHANK_2 else TAPROOM

        private val AUSSCHANK_2_MARKER = Regex("""\bAusschank\s*2\b|\bGörli(?:tzer)?\b""", RegexOption.IGNORE_CASE)
    }
}

/**
 * Pure parser for the shop's `upcoming-events` collection (`products.json`), keeping the products at one [bar].
 *
 * The shop has no date field: the date is prose, `Jazz Jam am Görli – 14. Januar` in the title and
 * `Am Donnerstag, den 14. Januar` in the text, so the year comes from the weekday. The shop reuses a
 * product for the next date of a series (`jazz-jam-am-gorli-22-oktober` bills 14 January), so the
 * `sourceId` is the handle and the date. A product with no date in its title or text is skipped with a warning.
 */
class StrassenbraeuProductFeedScraper(
    private val bar: StrassenbraeuBar,
    private val clock: Clock
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        json: String,
        url: String
    ): List<ScrapedEvent> {
        val root = SCRAPER_JSON.readTreeOrNull(json, logger) { "Failed to parse the Straßenbräu product feed" } ?: return emptyList()
        return root
            .path("products")
            .filter { it.isObject }
            .parseListing(logger, "Straßenbräu product", url = url) { toScrapedEvent(it, url) }
    }

    private fun toScrapedEvent(
        product: JsonNode,
        url: String
    ): ScrapedEvent? {
        val handle = product.stringOrNull("handle") ?: return null
        val rawTitle = product.stringOrNull("title") ?: return null
        val description = product.stringOrNull("body_html")?.let(::descriptionTextOf)
        val text = "$rawTitle\n${description.orEmpty()}"
        if (StrassenbraeuBar.of(text) != bar) return null
        val date = eventDate(rawTitle, description.orEmpty())
        if (date == null) {
            logger.warn { "Skipping Straßenbräu product '$handle': no date in its title or text" }
            return null
        }
        val cleaned = cleanEventTitle(rawTitle.replace(TITLE_DATE_TAIL, ""))
        val title = cleaned.text.blankToNull() ?: return null
        val variants = product.path("variants").filter { it.isObject }
        val price = variants.mapNotNull { it.stringOrNull("price")?.toBigDecimalOrNull() }.minOrNull()
        val clocks = CLOCK_RANGE.findAll(description.orEmpty()).toList()
        val productUrl = URI(url).resolve("/products/$handle").toString()
        return ScrapedEvent(
            title = title,
            description = description,
            eventType = eventType(text),
            typeIsFallback = true,
            eventDate = date,
            startTime = clocks.firstOrNull()?.let { clockOf(it, "h", "m") },
            endTime = clocks.lastOrNull()?.let { clockOf(it, "endH", "endM") },
            imageUrl =
                product
                    .path("images")
                    .firstOrNull()
                    ?.stringOrNull("src")
                    ?.substringBefore('?'),
            sourceUrl = productUrl,
            sourceId = "${bar.eventSource.sourceIdPrefix}$handle-$date",
            ticketUrl = productUrl.takeIf { price != null && price.signum() > 0 },
            pricePresale = price?.takeIf { it.signum() > 0 },
            free = price?.compareTo(BigDecimal.ZERO) == 0,
            soldOut = cleaned.soldOut || (variants.isNotEmpty() && variants.none { it.path("available").asBoolean(false) }),
            artists = hosts(description.orEmpty())
        )
    }

    /** The title's date, else the text's, in the year whose date falls on the weekday the text names. */
    private fun eventDate(
        title: String,
        description: String
    ): LocalDate? {
        val match = DAY_MONTH.find(title) ?: DAY_MONTH.find(description) ?: return null
        val monthDay = parseGermanDayMonth(match.groupValues[1], match.groupValues[2]) ?: return null
        val weekday =
            WEEKDAY_DAY_MONTH
                .findAll(description)
                .firstOrNull { it.groupValues[2] == match.groupValues[1] && it.groupValues[3].equals(match.groupValues[2], ignoreCase = true) }
                ?.let { parseGermanWeekday(it.groupValues[1]) }
        return inferYearForWeekday(monthDay, weekday, clock)
    }

    private companion object {
        val MONTH = GERMAN_MONTH_NAMES.joinToString("|")
        val DAY_MONTH = Regex("""\b(\d{1,2})\.\s*($MONTH)\b""", RegexOption.IGNORE_CASE)
        val WEEKDAY_DAY_MONTH =
            Regex("""\b(Montag|Dienstag|Mittwoch|Donnerstag|Freitag|Samstag|Sonntag),?\s+(?:den\s+)?(\d{1,2})\.\s*($MONTH)\b""", RegexOption.IGNORE_CASE)

        /** The date the title ends with, after a dash: ` – 14. Januar`. */
        val TITLE_DATE_TAIL = Regex("""\s*[–—-]\s*\d{1,2}\.\s*(?:$MONTH)\s*$""", RegexOption.IGNORE_CASE)

        /** A clock or a span before `Uhr`: `19:30 Uhr`, `20:00–22:00 Uhr`. */
        val CLOCK_RANGE = Regex("""\b(?<h>\d{1,2})[:.](?<m>\d{2})(?:\s*[–—-]\s*(?<endH>\d{1,2})[:.](?<endM>\d{2}))?\s*Uhr""")

        /** The act after `Hosted by:`, on its line or the next; the band members beneath it are not billed. */
        val HOSTED_BY = Regex("""Hosted by:?\s*\n*\s*([^\n]+)""", RegexOption.IGNORE_CASE)

        val CONCERT = Regex("""\b(?:jazz|jam|konzert|live[\s-]?musik|band)\b""", RegexOption.IGNORE_CASE)
        val QUIZ = Regex("""\bquiz\b""", RegexOption.IGNORE_CASE)

        fun eventType(text: String): String =
            when {
                QUIZ.containsMatchIn(text) -> EventType.QUIZ.name
                CONCERT.containsMatchIn(text) -> EventType.CONCERT.name
                else -> EventType.OTHER.name
            }

        /** The clock the [hour] and [minute] groups of [match] name, or null when the span has no end. */
        fun clockOf(
            match: MatchResult,
            hour: String,
            minute: String
        ): LocalTime? {
            val h = match.groups[hour]?.value ?: return null
            val m = match.groups[minute]?.value ?: return null
            return runCatching { LocalTime.of(h.toInt(), m.toInt()) }.getOrNull()
        }

        fun hosts(description: String): List<ScrapedArtist> =
            HOSTED_BY
                .find(description)
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.takeUnless { it.isEmpty() || isNonArtistName(it) }
                ?.let { listOf(ScrapedArtist(it)) }
                .orEmpty()
    }
}
