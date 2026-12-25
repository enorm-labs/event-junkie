package de.norm.events.scraper.komoedie

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.endOn
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.performersListed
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
 * The house plays as a guest in the Ernst-Reuter-Saal in Reinickendorf until its new building opens
 * in May 2027. Each [KomoedieStage] is a venue and a source of its own, so a scraper keeps only the
 * rows that name its [stage] and skips the rest: stored under the other venue, a row would sit at the
 * wrong address.
 *
 * A play's cast is not billed. A special night, typed by its billing or badged `Sonderveranstaltung`, bills the performers
 * its teaser names after `mit`: see [komoedieActs].
 */
class KomoedieMonthPageScraper(
    private val stage: KomoedieStage
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("#spielplan div.rahmen div.tag")
            .parseListing(logger, "Komödie performance", url = baseUrl, parse = ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val link = row.selectFirst(".productionTitle a[href]") ?: return null
        val title = link.text().blankToNull() ?: return null
        val performance = PERFORMANCE_ID.find(link.attr("href"))?.groupValues?.get(1) ?: return null
        val details = row.select(".details > p").mapNotNull { it.text().blankToNull() }
        val playsAt = details.lastOrNull()
        if (playsAt == null || KomoedieStage.of(playsAt) != stage) {
            logger.info { "Skipping Komödie performance $performance ($title) for ${stage.eventSource}: it plays at $playsAt" }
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
            sourceId = "${stage.eventSource.sourceIdPrefix}$performance",
            ticketUrl = row.selectFirst(".ticketlink a[href]")?.absUrl("href")?.blankToNull(),
            pricePresale = prices.minOrNull(),
            // `35 – 75 €` spans the seat groups.
            priceNote = priceText?.takeIf { prices.size > 1 },
            soldOut = row.selectFirst(".ticket .ausverkauft") != null,
            artists = komoedieActs(teaser, typed = eventType != null, badge = badge)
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
        val PERFORMANCE_ID = Regex("""[?&]ID_Vorstellung=(\d+)""")
        val CLOCK = Regex("""\b\d{1,2}\.\d{2}\b""")
        val AMOUNT = Regex("""\d+(?:,\d{1,2})?""")
        val DAY_ANCHOR: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yy")
    }
}

/**
 * The performers a special night's teaser names after `mit`: `…, mit Oliver Mommsen und Yellow Cello` (event 21345),
 * `von und mit: Ami Warning, Kirsten Fuchs, …` (21363), `mit Harald Martenstein, Musik: Yellow Cello.` (21347). The
 * sentence after the first one is left out: `Mit Musik von Peter Tschaikowski.` names a composer. First names that
 * share the last one's surname take it: `Katharina, Anna und Nellie Thalbach` (21350). A play bills nobody, because
 * its teaser names a cast, so only a night with a type or a [SPECIAL_NIGHT] badge is read.
 */
internal fun komoedieActs(
    teaser: String?,
    typed: Boolean,
    badge: String?
): List<ScrapedArtist> {
    if (teaser == null || !(typed || badge?.contains(SPECIAL_NIGHT) == true)) return emptyList()
    val sentence = teaser.substringBefore(". ").trim().removeSuffix(".")
    val list = BILLED_AFTER_MIT.find(sentence)?.groupValues?.get(1) ?: return emptyList()
    return performersListed(withSharedSurname(list.replace(MUSIC_LABEL, ", ")))
}

/** `Katharina, Anna und Nellie Thalbach` to `Katharina Thalbach, Anna Thalbach, Nellie Thalbach`; any other list as it is. */
private fun withSharedSurname(list: String): String {
    val names = list.split(LIST_SEPARATOR).map { it.trim() }
    val last = names.last().split(' ')
    if (names.size < 2 || last.size != 2 || names.dropLast(1).any { ' ' in it }) return list
    return names.dropLast(1).joinToString(", ") { "$it ${last[1]}" } + ", " + names.last()
}

private const val SPECIAL_NIGHT = "Sonderveranstaltung"
private val BILLED_AFTER_MIT = Regex("""(?:^|\s)mit:?\s+(.+)$""", RegexOption.IGNORE_CASE)
private val MUSIC_LABEL = Regex(""",\s*Musik:\s*""")
private val LIST_SEPARATOR = Regex(""",\s*|\s+(?:und|&)\s+""")

/** A stage the Komödie plays on, by the source that owns it and the words that name it in a row's last details line. */
enum class KomoedieStage(
    val eventSource: EventSource,
    private val marker: String
) {
    // First, because the house's own name holds the other marker: `Komödie am Kurfürstendamm im Ernst-Reuter-Saal`.
    ERNST_REUTER_SAAL(EventSource.KOMOEDIE_ERNST_REUTER_SAAL, "Ernst-Reuter-Saal"),
    KURFUERSTENDAMM(EventSource.KOMOEDIE_AM_KURFUERSTENDAMM, "Kurfürstendamm");

    companion object {
        /** The one stage a row's last details line names, or null for a stage no source owns. */
        fun of(playsAt: String): KomoedieStage? = entries.firstOrNull { playsAt.contains(it.marker) }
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
