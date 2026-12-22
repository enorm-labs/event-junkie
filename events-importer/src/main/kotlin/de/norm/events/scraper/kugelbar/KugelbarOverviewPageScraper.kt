package de.norm.events.scraper.kugelbar

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Parser for the Kugelbar's `/neues/` page, which holds every event, upcoming and past, in one hidden
 * `ul[data-event-source]`. A script sorts it into the two visible sections. Each card carries its ISO date, end date and
 * time as `data-event-*` attributes. The time is a start (`19:00`), a range (`17–22:00`, `19–23:00`), `closed` for a
 * holiday, or empty. The site names its formats in the title, so a title cue types the night.
 */
class KugelbarOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> = document.select("ul[data-event-source] li.kug-overview__card").parseListing(logger, "Kugelbar event", url = baseUrl, ::parseCard)

    private fun parseCard(card: Element): ScrapedEvent? {
        val link = requireNotNull(card.selectFirst("a.kug-overview__card-link[href]")) { "Kugelbar card has no link" }
        val slug = requireNotNull(link.attr("data-slug").blankToNull()) { "Kugelbar card has no slug" }
        val postId = requireNotNull(link.attr("data-id").blankToNull()) { "Kugelbar event '$slug' has no post id" }
        val title = requireNotNull(cardTitle(card, link)) { "Kugelbar event '$slug' has no title" }
        val date = requireNotNull(parseIsoDate(card.attr("data-event-date"))) { "Kugelbar event '$slug' has no date" }
        val time = card.attr("data-event-time").trim()
        if (time.equals(CLOSED, ignoreCase = true) || NOT_AN_EVENT.containsMatchIn(title)) {
            logger.info { "Kugelbar entry '$title' on $date is no event, skipping" }
            return null
        }
        val clocks = H_MM_CLOCK.findAll(time).map { it.value }.toList()
        val startHour =
            RANGE_START_HOUR
                .find(time)
                ?.groupValues
                ?.get(1)
                ?.toInt()
        val type = TYPE_CUES.entries.firstOrNull { (cue, _) -> cue.containsMatchIn(title) }?.value
        return ScrapedEvent(
            title = title,
            eventType = (type ?: EventType.PARTY).name,
            typeIsFallback = type == null,
            eventDate = date,
            startTime = startHour?.let { LocalTime.of(it, 0) } ?: parseTime(clocks.firstOrNull()),
            endDate = parseIsoDate(card.attr("data-event-end-date")),
            endTime = if (startHour != null) parseTime(clocks.lastOrNull()) else null,
            sourceUrl = link.absUrl("href"),
            // The slug carries the date and the title, so a moved or renamed night gets a new one; the post id stays.
            sourceId = "${EventSource.KUGELBAR.sourceIdPrefix}$postId"
        )
    }

    /**
     * The poster's name, which can say more than the post title (`world cup ecuador – germany`). Where the two differ only in
     * spaces or apostrophes the post title wins, because the poster can drop a space (`pubquizwith`).
     */
    private fun cardTitle(
        card: Element,
        link: Element
    ): String? {
        val poster = card.textAt(".kug-poster__name")
        val post = link.attr("data-title").replace(TRAILING_DATES, "").blankToNull()
        return if (post != null && poster?.comparable() == post.comparable()) post else poster ?: post
    }

    private fun String.comparable() = filterNot { it.isWhitespace() }.replace('’', '\'')

    private companion object {
        /** The post title ends on the date, or on a span of dates: `holiday 24.12.26 – 26.12.26`. */
        val TRAILING_DATES = Regex("""\s+\d{2}\.\d{2}\.\d{2}(?:\s*[–-]\s*\d{2}\.\d{2}\.\d{2})?\s*$""")

        const val CLOSED = "closed"

        /** A range prints the start as a bare hour before the dash: `17–22:00`. */
        val RANGE_START_HOUR = Regex("""^(\d{1,2})\s*[–-]\s*\d{1,2}:\d{2}""")

        /** A call for DJs to apply and the running club: nothing to go and see. */
        val NOT_AN_EVENT = Regex("""\bopen call\b|\brunning club\b|\bholiday\b""", RegexOption.IGNORE_CASE)

        /**
         * Slow decks is an open-deck DJ night, fireside sundays are board games by the fire, the world cup a public viewing, and
         * kiezgrillen the Sunday barbecue.
         */
        val TYPE_CUES =
            linkedMapOf(
                Regex("""quiz|bingo|fireside""", RegexOption.IGNORE_CASE) to EventType.QUIZ,
                Regex("""\bworld cup\b""", RegexOption.IGNORE_CASE) to EventType.SCREENING,
                Regex("""\bslow decks\b""", RegexOption.IGNORE_CASE) to EventType.PARTY,
                Regex("""\bkiezgrillen\b""", RegexOption.IGNORE_CASE) to EventType.OTHER
            )
    }
}
