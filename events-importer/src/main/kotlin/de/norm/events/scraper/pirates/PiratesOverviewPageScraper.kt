package de.norm.events.scraper.pirates

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Parser for Pirates Berlin's `/pirates-for-you/` page, an Avada page-builder layout: its dated special events and its
 * weekly party nights.
 *
 * - **Each special event is one builder container after `#sonderevents`**, holding a menu anchor (`heyfriday-08012027`),
 *   the flyer and a text block whose `h4` reads the weekday and date, a line break, then the title.
 * - **A heading with two dates is a weekend**: one event per date, each with the acts and times of its own `h4` section.
 * - **A weekly night is a block headed `JEDEN FREITAG` and its name**, with no date. It becomes one event per week over
 *   [WEEKS] weeks from today ([clock]), except where a special event takes its date (ADR-007, derived occurrences). The
 *   Wednesday and Thursday blocks are restaurant offers that name no party, and are not nights.
 * - Acts are the names after `LIVE:` or `LIVE ON STAGE:`; every night is a [EventType.PARTY].
 */
class PiratesOverviewPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val specials = specialEvents(document, sourceUrl)
        val taken = specials.map { it.eventDate }.toSet()
        val weekly =
            document
                .select(".fusion-text h4")
                .filter { WEEKLY_HEADING.matches(it.textLines().firstOrNull().orEmpty()) && PARTY_WORD.containsMatchIn(it.parent()?.text().orEmpty()) }
                .parseListing(logger, "Pirates weekly night", url = sourceUrl) { weeklyNights(it, sourceUrl, taken) }
                .flatten()
        return specials + weekly
    }

    private fun specialEvents(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val heading = document.selectFirst("#sonderevents")
        if (heading == null) {
            logger.warn { "Pirates page has no #sonderevents block" }
            return emptyList()
        }
        val rows = heading.nextElementSiblings().takeWhile { it.selectFirst(EVENT_ANCHOR) != null }
        return rows.parseListing(logger, "Pirates special event", url = sourceUrl) { specialEvent(it, sourceUrl) }.flatten()
    }

    private fun specialEvent(
        row: Element,
        sourceUrl: String
    ): List<ScrapedEvent>? {
        val heading = row.selectFirst(".fusion-text h4")
        val lines = heading?.textLines().orEmpty()
        val dates = lines.firstOrNull()?.let(::datesIn).orEmpty()
        val title = lines.getOrNull(1)?.let { cleanEventTitle(it).text }
        if (heading == null || dates.isEmpty() || title == null) {
            logger.warn { "Pirates special event '${lines.joinToString(" / ")}' has no date or title, skipping" }
            return null
        }
        val block = heading.parent() ?: return null
        val night = PiratesNightBlock(row, block, heading, row.selectFirst(EVENT_ANCHOR)?.id(), sourceUrl)
        val sections = daySections(block, heading)
        return dates.map { date ->
            val text = sections[date] ?: sections[null].orEmpty()
            val start = (PARTY_START.find(text) ?: ANY_START.find(if (date in sections) text else night.lead()))?.let(::hourOf)
            night.night(date, title, text).copy(startTime = start)
        }
    }

    /** The weekly night under [heading], one event per week on its weekday, skipping the [taken] dates. */
    private fun weeklyNights(
        heading: Element,
        sourceUrl: String,
        taken: Set<LocalDate>
    ): List<ScrapedEvent>? {
        val lines = heading.textLines()
        val weekdayWord =
            WEEKLY_HEADING
                .matchEntire(lines.first())
                ?.groupValues
                ?.get(1)
                ?.lowercase()
        val weekday = weekdayWord?.let(::parseGermanWeekday)
        val title = lines.getOrNull(1)?.let { cleanEventTitle(it).text }
        val block = heading.parent()
        if (weekday == null || title == null || block == null) {
            logger.warn { "Pirates weekly night '${lines.joinToString(" / ")}' has no weekday or name, skipping" }
            return null
        }
        val night = PiratesNightBlock(heading.closest(".fusion-builder-row") ?: block, block, heading, weekdayWord, sourceUrl)
        val text = block.descriptionText().orEmpty()
        return occurrences(weekday).filterNot { it in taken }.map { night.night(it, title, text) }
    }

    private fun occurrences(weekday: DayOfWeek): List<LocalDate> {
        val first = LocalDate.now(clock).with(TemporalAdjusters.nextOrSame(weekday))
        return (0L until WEEKS).map { first.plusWeeks(it) }
    }

    /** The block's text per date of a dated sub-heading, and under `null` the text before the first one. */
    private fun daySections(
        block: Element,
        heading: Element
    ): Map<LocalDate?, String> {
        val sections = linkedMapOf<LocalDate?, StringBuilder>()
        var day: LocalDate? = null
        block.children().filter { it !== heading }.forEach { child ->
            val subDates = if (child.tagName() == "h4") datesIn(child.text()) else emptyList()
            if (subDates.size == 1) {
                day = subDates.single()
            } else {
                sections.getOrPut(day) { StringBuilder() }.append(child.descriptionText().orEmpty()).append('\n')
            }
        }
        return sections.mapValues { it.value.toString() }
    }

    private companion object {
        private const val EVENT_ANCHOR = ".fusion-menu-anchor[id]"

        /** Weekly occurrences per night, about two months, as for Havanna. */
        const val WEEKS = 8L
        private val WEEKLY_HEADING = Regex("""(?i)JEDEN (\p{L}+)""")
        private val PARTY_WORD = Regex("""(?i)\bParty\b""")
    }
}
