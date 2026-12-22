package de.norm.events.scraper.komoedie

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.endOn
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Pure HTML parser for one month of the Komödie am Kurfürstendamm's calendar (`/spielplan/<monat>-<jahr>.html`).
 * A `div.rahmen` holds one day, after an anchor that names it in full (`a_14-05-27`); each `div.tag`
 * in it is one performance. The production link carries the performance as `?ID_Vorstellung=<id>`,
 * which keys the row. The time cell holds the start, an end on a few rows (`15.00 – 17.20`) and a
 * badge (`Premiere`, `Sonderveranstaltung`); the last line of the details names where it plays.
 *
 * The house plays as a guest until its new building opens in May 2027. A row that names another
 * stage, the Ernst-Reuter-Saal in Reinickendorf, is skipped: stored here it would sit at the wrong address.
 */
class KomoedieMonthPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("#spielplan div.rahmen div.tag")
            .parseListing(logger, "Komödie am Kurfürstendamm performance", url = baseUrl, parse = ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val link = row.selectFirst(".productionTitle a[href]") ?: return null
        val title = link.text().blankToNull() ?: return null
        val performance = PERFORMANCE_ID.find(link.attr("href"))?.groupValues?.get(1) ?: return null
        val details = row.select(".details > p").mapNotNull { it.text().blankToNull() }
        val stage = details.lastOrNull()
        if (stage == null || !stage.contains(HOME_STAGE)) {
            logger.info { "Skipping Komödie performance $performance ($title): it plays at $stage" }
            return null
        }
        val eventDate = dateOf(row)
        if (eventDate == null) {
            logger.warn { "Komödie performance $performance ($title) without a day anchor, skipping it" }
            return null
        }
        val clocks = CLOCK.findAll(row.selectFirst(".time")?.ownText().orEmpty()).mapNotNull { clock(it.value) }.toList()
        val start = clocks.firstOrNull()
        val end = clocks.getOrNull(1)
        val teaser = details.dropLast(1).joinToString(" ").blankToNull()
        val badge = row.textAt(".time .vorstellungstyp")
        val priceText = row.textAt(".ticket .pricegroup")
        val prices = AMOUNT.findAll(priceText.orEmpty()).mapNotNull { it.value.germanDecimalOrNull() }.toList()
        val eventType = komoedieEventType(title, teaser)
        return ScrapedEvent(
            title = title,
            subtitle = listOfNotNull(teaser, badge).joinToString(" · ").blankToNull(),
            eventType = eventType ?: EventType.SHOW.name,
            typeIsFallback = eventType == null,
            eventDate = eventDate,
            startTime = start,
            endTime = end,
            endDate = end?.let { endOn(eventDate, start, it) },
            sourceUrl = link.absUrl("href").substringBefore('?'),
            sourceId = "${EventSource.KOMOEDIE_AM_KURFUERSTENDAMM.sourceIdPrefix}$performance",
            ticketUrl = row.selectFirst(".ticketlink a[href]")?.absUrl("href")?.blankToNull(),
            pricePresale = prices.minOrNull(),
            // `35 – 75 €` spans the seat groups.
            priceNote = priceText?.takeIf { prices.size > 1 },
            soldOut = row.selectFirst(".ticket .ausverkauft") != null
        )
    }

    /** The anchor before the day's `div.rahmen`: `a_14-05-27`. */
    private fun dateOf(row: Element): LocalDate? {
        val name =
            row
                .closest("div.rahmen")
                ?.previousElementSibling()
                ?.takeIf { it.hasClass("anchor") }
                ?.attr("name")
                ?.removePrefix("a_") ?: return null
        return try {
            LocalDate.parse(name, DAY_ANCHOR)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun clock(text: String): LocalTime? {
        val (hour, minute) = text.split('.').map { it.toInt() }
        return runCatching { LocalTime.of(hour, minute) }.getOrNull()
    }

    private companion object {
        const val HOME_STAGE = "Kurfürstendamm"
        val PERFORMANCE_ID = Regex("""[?&]ID_Vorstellung=(\d+)""")
        val CLOCK = Regex("""\b\d{1,2}\.\d{2}\b""")
        val AMOUNT = Regex("""\d+(?:,\d{1,2})?""")
        val DAY_ANCHOR: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yy")
    }
}

/**
 * The type the title and teaser name, or null when none does. The house plays comedies and boulevard
 * plays, so a night without a word is a show; a `Komödie` is a play, never `COMEDY`.
 */
internal fun komoedieEventType(
    title: String,
    teaser: String?
): String? {
    val text = "$title ${teaser.orEmpty()}"
    return when {
        READING.containsMatchIn(text) -> EventType.READING.name
        COMEDY.containsMatchIn(text) -> EventType.COMEDY.name
        CONCERT.containsMatchIn(text) -> EventType.CONCERT.name
        else -> null
    }
}

private val READING = Regex("""lesung|\bliest\b|kolumnen""", RegexOption.IGNORE_CASE)
private val COMEDY = Regex("""kabarett""", RegexOption.IGNORE_CASE)
private val CONCERT = Regex("""konzert|adventssingen""", RegexOption.IGNORE_CASE)
