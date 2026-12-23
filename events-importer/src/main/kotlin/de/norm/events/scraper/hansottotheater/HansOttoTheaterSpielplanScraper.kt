package de.norm.events.scraper.hansottotheater

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.endOn
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for the Hans Otto Theater's Monatsplan (`/spielplan/monatsplan/`), one page of
 * about seven weeks. A `div.performance` is one performance; its id (`2026-12-15-p4156`) carries
 * the date, because the day block shows only on a day's first row.
 *
 * `.performance__metainfos` holds the clock, then the stage, then the price class and the age.
 * The microdata `startDate` is not read: a row of two showings (`9:00 + 11:00`) states `T09:11`,
 * and each showing is its own event here. A row played in another town (`zu Gast im …`) or at
 * another house is out of scope, and so is a guided tour of the house.
 *
 * No saved Monatsplan shows a cancelled row, so its badge and note are read for one as a fallback.
 * The production page marks it for certain ([HansOttoTheaterProductionPageScraper]).
 */
class HansOttoTheaterSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("div.performance[id]")
            .parseListing(logger, "Hans Otto Theater performance", url = baseUrl, ::parseRow)
            .flatten()

    private fun parseRow(row: Element): List<ScrapedEvent>? {
        val (date, performanceId) = ROW_ID.matchEntire(row.id())?.destructured ?: return null
        val eventDate = LocalDate.parse(date)
        val link = row.selectFirst(".performance__title a[href]") ?: return null
        val title = link.textAt("[itemprop=name]") ?: return null
        val lines = metaLines(row)
        val stage = lines.getOrNull(1)
        if (isOutOfScope(title, stage)) {
            logger.info { "Skipping Hans Otto Theater performance $performanceId: out of scope (${stage ?: "no stage"})" }
            return emptyList()
        }
        val clock = lines.firstOrNull().orEmpty()
        val starts = CLOCK.findAll(clock.substringBefore(" - ")).mapNotNull { it.toLocalTime() }.toList()
        val endTime =
            clock
                .substringAfter(" - ", "")
                .let(CLOCK::find)
                ?.toLocalTime()
                ?.takeIf { starts.size == 1 }
        val author = row.textAt(".performance__author")
        val priceHint = row.textAt(".performance__pricehint")
        val prices = euroAmounts(priceHint)
        val event =
            ScrapedEvent(
                title = title,
                subtitle = author,
                eventType = eventType(title, author, row.textAt(".performance__infotext")),
                eventDate = eventDate,
                endDate = endTime?.let { endOn(eventDate, starts.single(), it) },
                endTime = endTime,
                room = stage,
                sourceUrl = link.absUrl("href"),
                sourceId = "${EventSource.HANS_OTTO_THEATER.sourceIdPrefix}$performanceId",
                ticketUrl = row.selectFirst("a.performance__ticketbutton[href]")?.absUrl("href")?.blankToNull(),
                pricePresale = prices.minOrNull(),
                priceNote = priceHint?.takeIf { prices.isNotEmpty() || detectFree(priceNote = it) },
                free = detectFree(pricePresale = prices.minOrNull(), priceNote = priceHint),
                soldOut = row.hasClass("performance--is-soldout"),
                status = parseEventStatus(listOfNotNull(row.textAt(".performance__attributes"), row.textAt(".performance__infotext")).joinToString(" "))
            ).forChildrenIf(childrensMark(row, lines))
        // The first showing keeps the bare id, so a row that gains a second showing keeps its key.
        return starts.ifEmpty { listOf(null) }.mapIndexed { index, start ->
            event.copy(
                startTime = start,
                sourceId = if (index == 0) event.sourceId else "${event.sourceId}-${start.toString().replace(":", "")}"
            )
        }
    }

    /** A performance in another town (`zu Gast im …`) or at another house, or a guided tour of this one (EVENT_SCOPE.md §1, §3.2). */
    private fun isOutOfScope(
        title: String,
        stage: String?
    ): Boolean = stage == null || !HOUSE_STAGE.matches(stage) || TOUR.containsMatchIn(title)

    private fun metaLines(row: Element): List<String> =
        row
            .selectFirst(".performance__metainfos")
            ?.textNodes()
            ?.mapNotNull { it.text().trim().blankToNull() }
            .orEmpty()

    /** The age line of a show for under-tens (`6+ / 9+`) or the badge of the Junges Hans Otto, the house's stage for children and young people. */
    private fun childrensMark(
        row: Element,
        lines: List<String>
    ): String? = lines.firstOrNull(AGE::containsMatchIn) ?: row.selectFirst(".performance__title .jung")?.attr("aria-label")?.blankToNull()

    private fun eventType(
        title: String,
        author: String?,
        info: String?
    ): String {
        val text = listOfNotNull(title, author, info).joinToString(" ")
        return when {
            READING.containsMatchIn(text) -> EventType.READING.name
            DJ.containsMatchIn(text) -> EventType.PARTY.name
            else -> EventType.SHOW.name
        }
    }

    private fun MatchResult.toLocalTime(): LocalTime? = runCatching { LocalTime.of(groupValues[1].toInt(), groupValues[2].toInt()) }.getOrNull()

    private companion object {
        val ROW_ID = Regex("""(\d{4}-\d{2}-\d{2})-p(\d+)""")

        /** `19:30`, and once `19.30`. */
        val CLOCK = Regex("""(\d{1,2})[.:](\d{2})""")

        /** The house's stages: Großes Haus, its Glasfoyer, the Reithalle, its Box and its foyer. */
        val HOUSE_STAGE = Regex("""^(?:Glasfoyer )?Großes Haus$|^(?:Foyer )?Reithalle(?: Box)?$""")
        val TOUR = Regex("""\bführung\b""", RegexOption.IGNORE_CASE)
        val AGE = Regex("""^[1-9]\+""")
        val READING = Regex("""lesung|lesereihe|leselust""", RegexOption.IGNORE_CASE)
        val DJ = Regex("""\bDJ\b""")
    }
}
