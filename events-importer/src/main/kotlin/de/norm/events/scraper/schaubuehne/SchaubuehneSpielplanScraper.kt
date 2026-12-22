package de.norm.events.scraper.schaubuehne

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.endOn
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.performersListed
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Pure HTML parser for one month of the Schaubühne's Spielplan, a fragment the site loads by POST. A
 * `div.vorstellung` is one performance: its record id (`ID_Vorstellung_7330`), its full date
 * (`data-date="221226"`), the time as `19.30–22.15`, the production link, the credits, the room, the
 * surtitles and the shop link or `Ausverkauft`. The fragment's links are relative to `/de/`, the base the
 * full page declares, so the caller parses it with that base.
 *
 * A repertoire theatre, so every performance is a row. A talk (`im Gespräch`, a `Buchpremiere`, the
 * `Diskurs` mark) is a reading; a tour or a workshop is out of scope (EVENT_SCOPE.md §3.2).
 */
class SchaubuehneSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> = document.select("div.vorstellung[data-date]").parseListing(logger, "Schaubühne performance", url = baseUrl, ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val link = row.selectFirst("a[href*=produktionen/]")
        val title = link?.text().blankToNull()
        val page = link?.absUrl("href")?.substringBefore('?').blankToNull()
        if (title == null || page == null) {
            logger.warn { "Schaubühne row ${row.id()} without a title or a production page, skipping it" }
            return null
        }
        val id = RECORD_ID.find(row.id())?.groupValues?.get(1)
        val date = parseDate(row.attr("data-date"))
        if (id == null || date == null) {
            logger.warn { "Schaubühne row $title without an id or a date (${row.id()}, ${row.attr("data-date")}), skipping it" }
            return null
        }
        if (PARTICIPATION.containsMatchIn(title)) {
            logger.info { "Skipping Schaubühne performance $id: out of scope ($title)" }
            return null
        }
        val cells = row.select(".col-details .row > div")
        val clocks = cells.firstNotNullOfOrNull { CLOCKS.matchEntire(it.text()) }
        val startTime = clocks?.let { clock(it.groupValues[1]) }
        val endTime = clocks?.groupValues?.get(2)?.let(::clock)
        // The status cell holds the video consent's paragraphs, so the credits are the first paragraph before it.
        val credits =
            cells
                .takeWhile { !it.hasClass("text-end") }
                .firstNotNullOfOrNull { it.selectFirst("p") }
                ?.let(::lines)
                .orEmpty()
        val surtitles = cells.flatMap { it.select("a[href*=uebertitel]") }.map { it.text() }
        val room = cells.firstOrNull { it.children().isEmpty() && CLOCKS.matchEntire(it.text()) == null }?.text().blankToNull()
        val status =
            cells
                .firstOrNull { it.hasClass("text-end") }
                ?.selectFirst("span, a")
                ?.text()
                .orEmpty()
        val type = eventType(title, credits, row.classNames())
        return ScrapedEvent(
            title = title,
            subtitle = (credits + surtitles).joinToString(" · ").blankToNull(),
            eventType = type.name,
            eventDate = date,
            startTime = startTime,
            endTime = endTime,
            endDate = endTime?.let { endOn(date, startTime, it) },
            room = room,
            sourceUrl = page,
            sourceId = "${EventSource.SCHAUBUEHNE.sourceIdPrefix}$id",
            ticketUrl = row.attrAt("a[href*=webshop]", "href"),
            soldOut = status.contains("Ausverkauft", ignoreCase = true),
            status = parseEventStatus(status),
            artists = if (type == EventType.READING) speakers(credits) else emptyList()
        )
    }

    companion object {
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("ddMMyy")
        private val RECORD_ID = Regex("""^ID_Vorstellung_(\d+)$""")

        /** `19.30–22.15`, or a start alone: `20.00`. */
        private val CLOCKS = Regex("""(\d{1,2}\.\d{2})(?:\s*[–-]\s*(\d{1,2}\.\d{2}))?""")
        private val PARTICIPATION = Regex("""\bführung\b|\bworkshop\b""", RegexOption.IGNORE_CASE)
        private val TALK = Regex("""\bim gespräch\b|\bbuchpremiere\b|\bbuchvorstellung\b|\blesung\b""", RegexOption.IGNORE_CASE)

        /** The site's own mark for a talk: `Diskurs` (`typ-29`) and `Lesung` (`typ-28`) in its filter. */
        private val TALK_MARKS = setOf("typ-28", "typ-29")

        private fun clock(dotted: String): LocalTime? = parseClock(dotted.replace('.', ':'))

        private fun parseDate(raw: String): LocalDate? =
            try {
                LocalDate.parse(raw, DATE)
            } catch (_: DateTimeParseException) {
                null
            }

        /** The lines of a block that separates them with `<br>`. */
        private fun lines(element: Element): List<String> =
            element
                .wholeText()
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }

        private val IN_TALK = Regex("""^(.+?) im Gespräch(?: mit (.+))?$""")
        private val WITH = Regex("""^(?:von und )?mit (.+)$""", RegexOption.IGNORE_CASE)
        private val HOST = Regex("""^Moderation: (.+)$""")

        /** A note after a name: `Martin Seeliger (Soziologe und Autor)`. */
        private val PARENTHESIS = Regex("""\s*\([^)]*\)""")

        /**
         * The people a talk's credits name: `Heinz Bude im Gespräch mit Martin Seeliger`, `von und mit Dimitrij Schaad`,
         * and the host of a `Moderation:` line as a guest. A part that is no person's name bills nobody.
         */
        fun speakers(credits: List<String>): List<ScrapedArtist> {
            val lines = credits.map { PARENTHESIS.replace(it, "") }
            val speakers =
                lines.firstNotNullOfOrNull { line -> IN_TALK.find(line)?.let { it.groupValues.drop(1).filter(String::isNotBlank) } }
                    ?: lines.firstNotNullOfOrNull { WITH.find(it)?.groupValues?.drop(1) }.orEmpty()
            val hosts = lines.firstNotNullOfOrNull { HOST.find(it)?.groupValues?.get(1) }?.let(::performersListed).orEmpty()
            return (speakers.flatMap(::performersListed) + hosts.map { it.copy(role = ArtistRole.GUEST) }).distinctBy { it.name }
        }

        /** A staged work credits a director (`Regie:`), so only a row without one is read for the words of a talk. */
        fun eventType(
            title: String,
            credits: List<String>,
            classes: Set<String>
        ): EventType =
            when {
                classes.any(TALK_MARKS::contains) -> EventType.READING
                credits.any { it.startsWith("Regie") } -> EventType.SHOW
                TALK.containsMatchIn((listOf(title) + credits).joinToString(" ")) -> EventType.READING
                else -> EventType.SHOW
            }
    }
}
