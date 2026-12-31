package de.norm.events.scraper.sophiensaele

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parser for the programme on the Sophiensæle's home page (`#section-programm`, a Livewire
 * component rendered on the server). Each `article` is one performance, with an id of its own
 * (`programm-<n>-title`): the date and the start as `time[datetime]`, the room after `Ort:`, the title
 * as the venue writes it (`Maker: Title`), and a row of chips. The first chip that is no status is the
 * format (`Tanz, Performance`, `Diskurs`); the others say `Premiere`, `Eintritt frei` or `Ausverkauft`, or
 * link the shop. The start's `datetime` carries a wrong `+00:00`, so the clock is read from its text.
 *
 * A workshop, a guided tour of the house and a `Warm-up` before a performance are out of scope (EVENT_SCOPE.md).
 */
class SophiensaeleProgrammScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("#section-programm article[aria-labelledby]")
            .parseListing(logger, "Sophiensæle performance", url = baseUrl, ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val title =
            row
                .selectFirst("h3")
                ?.text()
                ?.replace(SPACE_BEFORE_COLON, ":")
                .blankToNull()
        val page = row.selectFirst("h3 a[href]")?.absUrl("href").blankToNull()
        val id = RECORD_ID.find(row.attr("aria-labelledby"))?.groupValues?.get(1)
        val date = row.selectFirst("time[datetime]:not([datetime*=T])")?.attr("datetime")?.let(::parseIsoDate)
        if (title == null || page == null) {
            logger.warn { "Sophiensæle performance without a title or a page ($title, $page), skipping it" }
            return null
        }
        if (id == null || date == null) {
            logger.warn { "Sophiensæle performance $title without an id or a date ($id, $date), skipping it" }
            return null
        }
        val chips =
            row
                .children()
                .lastOrNull()
                ?.children()
                ?.filter { it.tagName() in CHIP_TAGS }
                ?.map { it.text().trim() }
                .orEmpty()
        val format = chips.firstOrNull { chip -> STATUS_CHIPS.none { it.equals(chip, ignoreCase = true) } }
        if (format != null && OUT_OF_SCOPE.containsMatchIn(format)) {
            logger.info { "Skipping Sophiensæle performance $title on $date: ${format.lowercase()} is out of scope" }
            return null
        }
        return ScrapedEvent(
            title = title,
            eventType = eventType(format).name,
            typeIsFallback = format == null,
            eventDate = date,
            startTime = parseTime(row.selectFirst("time[datetime*=T]")?.text()),
            room = room(row),
            sourceUrl = page,
            sourceId = "${EventSource.SOPHIENSAELE.sourceIdPrefix}$id",
            ticketUrl = row.selectFirst("a[href*=reservix]")?.absUrl("href").blankToNull(),
            free = chips.any { it.equals(FREE, ignoreCase = true) },
            soldOut = chips.any { it.equals(SOLD_OUT, ignoreCase = true) },
            status = parseEventStatus(chips.filter { it != format }.joinToString(" "))
        )
    }

    /** The room after the `Ort:` label; a walk names where it starts: `Start: Kantine Sophiensæle; Ende / End: …`. */
    private fun room(row: Element): String? =
        row
            .selectFirst("div:has(> span.sr-only)")
            ?.ownText()
            ?.let { if (it.startsWith(START)) it.removePrefix(START).substringBefore(';') else it }
            ?.trim()
            .blankToNull()

    private fun eventType(format: String?): EventType =
        when {
            format == null -> EventType.SHOW
            TALK.containsMatchIn(format) -> EventType.READING
            GATHERING.containsMatchIn(format) -> EventType.OTHER
            else -> EventType.SHOW
        }

    private companion object {
        val RECORD_ID = Regex("""^programm-(\d+)-title$""")
        val SPACE_BEFORE_COLON = Regex("""\s+:""")
        val CHIP_TAGS = setOf("span", "a")
        const val START = "Start:"
        const val FREE = "Eintritt frei"
        const val SOLD_OUT = "Ausverkauft"
        val STATUS_CHIPS = listOf("Ticket", "Premiere", FREE, SOLD_OUT, "Abgesagt", "Entfällt", "Verlegt", "Restkarten", "Warteliste")
        val OUT_OF_SCOPE = Regex("""(?i)\b(workshop|führung|warm-up)\b""")
        val TALK = Regex("""(?i)\b(diskurs|gespräch|lesung|vortrag|talk)\b""")
        val GATHERING = Regex("""(?i)\b(meet-up|get together|treffen)\b""")
    }
}
