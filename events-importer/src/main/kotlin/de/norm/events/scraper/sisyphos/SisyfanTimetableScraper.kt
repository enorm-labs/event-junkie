package de.norm.events.scraper.sisyphos

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.PADDED_GERMAN_DATE
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.mapSkippingFailures
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Instant
import java.time.LocalDate

/**
 * Pure parser for the fan-run Sisyphos timetable at sisy.fan (ADR-036).
 *
 * The home page shows the latest weekend in a `div.timetable`: an `h1` with the title and a
 * `span.event-dates` of `24.12.2026 – 25.12.2026`, then one `section#floor-<n>` per floor, named
 * by its `aria-label`. Each set is a `tr` whose `data-start` and `data-end` are epoch milliseconds,
 * with one `/artists/` link per act; a `b2b` slot links both. Break rows carry no `data-start`.
 * Tags such as `Live` sit in a `div.tags` of their own, outside the links.
 *
 * The weekend becomes one event from its first set to its last. Its `sourceId` is keyed on the
 * weekend's first date, the day the club's calendar opens the weekend, so it stays the same whatever
 * id sisy.fan gives the weekend, and a weekend the calendar did not deliver keeps the calendar's key.
 */
class SisyfanTimetableScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Every weekend on [document] as an event, with [ScrapedEvent.lineupSourceUrl] set for the credit.
     *
     * @throws UnparsedTimetableException when the page has no `div.timetable`, so a markup change is not read as a quiet week.
     */
    fun scrape(document: Document): List<ScrapedEvent> {
        val blocks = document.select("div.timetable")
        if (blocks.isEmpty()) throw UnparsedTimetableException("sisy.fan page ${document.location()} has no div.timetable; its markup may have changed")
        return blocks.mapSkippingFailures(logger, { block -> "sisy.fan weekend '${block.selectFirst("h1")?.text()}'" }) { block ->
            val heading = block.selectFirst("h1") ?: return@mapSkippingFailures null
            val dates = DATES_PATTERN.find(heading.selectFirst("span.event-dates")?.text().orEmpty()) ?: return@mapSkippingFailures null
            val title =
                heading
                    .clone()
                    .apply { select("span").remove() }
                    .text()
                    .trim()
            parseWeekend(block, title, dates)
        }
    }

    private fun parseWeekend(
        block: Element,
        title: String,
        dates: MatchResult
    ): ScrapedEvent? {
        val (fromText, toText) = dates.destructured
        val from = LocalDate.parse(fromText, PADDED_GERMAN_DATE)
        val to = LocalDate.parse(toText, PADDED_GERMAN_DATE)
        val artists = block.select("section[id^=floor-]").flatMap { parseFloor(floorName(it), it) }
        if (artists.isEmpty()) {
            logger.info { "sisy.fan weekend '$title' ($fromText) lists no sets yet, skipping" }
            return null
        }
        val first = artists.mapNotNull { it.setStart }.min().atZone(BERLIN)
        val last = artists.mapNotNull { it.setEnd ?: it.setStart }.max().atZone(BERLIN)
        if (last.toLocalDate().isAfter(to)) logger.warn { "sisy.fan weekend '$title' has a set after its last day $toText" }
        val page = "$BASE_URL/events/from/$fromText/to/$toText"
        return ScrapedEvent(
            title = title,
            eventType = EventType.PARTY.name,
            eventDate = first.toLocalDate(),
            startTime = first.toLocalTime(),
            endDate = last.toLocalDate(),
            endTime = last.toLocalTime(),
            sourceUrl = page,
            lineupSourceUrl = page,
            sourceId = "${EventSource.SISYPHOS.sourceIdPrefix}$from",
            artists = artists
        )
    }

    private fun floorName(section: Element): String = section.attr("aria-label").ifBlank { section.selectFirst("h2")?.text().orEmpty() }.trim()

    private fun parseFloor(
        floor: String,
        section: Element
    ): List<ScrapedArtist> =
        section.select("tr[data-start]").flatMap { row ->
            val start = instantOf(row.attr("data-start")) ?: return@flatMap emptyList()
            val end = instantOf(row.attr("data-end"))
            row
                .select("a[href*=/artists/]")
                .flatMap { acts(cleanName(it.text())) }
                .filter { it.isNotEmpty() }
                .map { ScrapedArtist(name = it, stage = floor, setStart = start, setEnd = end) }
        }

    private fun instantOf(millis: String): Instant? = millis.trim().toLongOrNull()?.let(Instant::ofEpochMilli)

    /**
     * `An On Bast - Live`, `TAMADA (live)`, `Tasheeno *Konzert*` and `Christopher Coe *Hybrid` are the act. A slot
     * named only `*Secret*` names no act and comes back empty, and so does `*Chill Halle*`, the hall open with no act
     * (event 5429).
     */
    private fun cleanName(text: String): String = if (LONE_MARKER.matches(text)) "" else text.replace(SET_MARKERS, "").trim()

    /**
     * `Mariachi Leyendas & Folklore Mexico Konzert & Tanz` is two acts, each named with its format in order (#4373). The
     * format list goes, and the rest splits at ` & ` when it names as many acts as the list has formats. Otherwise it is one act.
     */
    private fun acts(name: String): List<String> {
        val list = FORMAT_LIST.find(name) ?: return listOf(name)
        val rest = name.substring(0, list.range.first).trim()
        val parts = rest.split(" & ").map { it.trim() }
        val formats = FORMAT_WORD.findAll(list.value).count()
        return if (parts.size == formats && parts.none { it.isEmpty() }) parts else listOf(rest)
    }

    companion object {
        const val BASE_URL = "https://sisy.fan"

        private val DATES_PATTERN = Regex("""(\d{2}\.\d{2}\.\d{4})\s*[–-]\s*(\d{2}\.\d{2}\.\d{4})""")

        private const val MARKER = "konzert|hybrid|liveact"

        /** A bare trailing `Konzert` is kept: without an asterisk it can be part of the name. */
        private val SET_MARKERS =
            Regex("""(?:\s*(?:-\s*live|\(\s*live\s*\)|\*\s*(?:$MARKER)\s*\*?|\b(?:$MARKER)\s*\*))+\s*$""", RegexOption.IGNORE_CASE)
        private const val FORMAT = "konzert|tanz|lesung|performance"
        private val FORMAT_WORD = Regex("""\b(?:$FORMAT)\b""", RegexOption.IGNORE_CASE)

        /** Two or more bare formats joined by `&` or `und` that end the name. A single bare `Konzert` is not a list. */
        private val FORMAT_LIST = Regex("""(?<=\S)\s+(?:$FORMAT)(?:\s+(?:&|und)\s+(?:$FORMAT))+\s*$""", RegexOption.IGNORE_CASE)
        private val LONE_MARKER = Regex("""\s*(?:\*\s*(?:secret|chill\s+halle)\s*\*?|(?:secret|chill\s+halle)\s*\*)\s*""", RegexOption.IGNORE_CASE)
    }
}

/** A sisy.fan page that loaded but holds no timetable the parser can read (#7418). */
class UnparsedTimetableException(
    message: String
) : IllegalStateException(message)
