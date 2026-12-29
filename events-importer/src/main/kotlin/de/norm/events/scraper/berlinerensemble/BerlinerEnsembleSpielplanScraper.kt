package de.norm.events.scraper.berlinerensemble

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.endOn
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.performersListed
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Pure HTML parser for one page of the Berliner Ensemble's Spielplan (`/spielplan?page=N`). A day is a
 * `time.s-list-group__date[datetime]`, and each `article.s-performance` under it one performance: the
 * production page, a subtitle, a byline (`Von Max Frisch`), start and end as `time[datetime]`, the
 * stage, a shop link, `Ausverkauft`, and a price line that states an amount (`Preis 22/9 EURO`) or
 * only a seat category (`Preis B`). A reading or a concert bills the people its subtitle, byline or
 * title names ([billedInListing]); its production page's `Besetzung` replaces them.
 *
 * A repertoire theatre, so every performance is a row. A guided tour, the `Einblicke:` sessions
 * for the public and an event `Exklusiv für den BE-Freundeskreis`, for the members only, are out of scope (EVENT_SCOPE.md).
 */
class BerlinerEnsembleSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("li.s-schedule-performance__group-list-item")
            .flatMap { day ->
                val date = day.attrAt("time.s-list-group__date[datetime]", "datetime")?.let(::parseIsoDate)
                day.select("article.s-performance").map { date to it }
            }.parseListing(logger, "Berliner Ensemble performance", url = baseUrl) { (date, row) -> parseRow(date, row) }

    private fun parseRow(
        date: LocalDate?,
        row: Element
    ): ScrapedEvent? {
        val title = row.textAt("h2")
        val page = row.selectFirst("h2 a[href]")?.absUrl("href").blankToNull()
        if (title == null || page == null || date == null) {
            logger.warn { "Berliner Ensemble performance without a title, a page or a date ($title, $page, $date), skipping it" }
            return null
        }
        val byline = row.textAt(".s-performance__body p.s-color--primary")
        val subtitle = row.textAt(".s-performance__body p.s-h4:not(.s-color--primary)")
        if (isOutOfScope(title, listOfNotNull(subtitle, byline))) {
            logger.info { "Skipping Berliner Ensemble performance $title on $date: out of scope" }
            return null
        }
        val times = row.select(".s-performance__time-location-wrapper time[datetime]").map { it.attr("datetime") }
        val start = times.getOrNull(0)?.let(::parseTime)
        val end = times.getOrNull(1)?.let(::parseTime)
        val marks = row.select(".s-performance__characteristic-list__item").map { it.text() }
        val price = row.textAt(".s-performance__price-category")?.removePrefix("Preis")?.trim()
        val footer = row.textAt(".s-performance__footer").orEmpty()
        val type = eventType(title, byline, marks)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle ?: byline,
            eventType = type.name,
            eventDate = date,
            startTime = start,
            endTime = end,
            endDate = end?.let { endOn(date, start, it) },
            room =
                row
                    .select(".s-performance__time-location-wrapper > p")
                    .getOrNull(1)
                    ?.text()
                    .blankToNull(),
            sourceUrl = page,
            sourceId = "${EventSource.BERLINER_ENSEMBLE.sourceIdPrefix}${lastPathSegment(page)}-$date-${start?.toString()?.replace(":", "") ?: "day"}",
            ticketUrl = row.attrAt("a.ticket[href]", "href"),
            pricePresale = price?.let(::amount),
            priceNote = price?.takeIf { EURO.containsMatchIn(it) },
            free = price.equals(FREE, ignoreCase = true) || footer.contains(FREE, ignoreCase = true),
            soldOut = footer.contains("Ausverkauft"),
            artists = if (type == EventType.READING || type == EventType.CONCERT) billedInListing(title, listOfNotNull(subtitle, byline)) else emptyList()
        )
    }

    companion object {
        private const val FREE = "Eintritt frei"
        private val EURO = Regex("""\bEURO\b""", RegexOption.IGNORE_CASE)
        private val FIRST_AMOUNT = Regex("""^(\d+)""")
        private val TOUR = Regex("""\bFührung\b""", RegexOption.IGNORE_CASE)
        private val MEMBERS_ONLY = Regex("""\bexklusiv\s+f(?:ü|ue)r\b[^.]*\b(?:Freundeskreis|Mitglieder)""", RegexOption.IGNORE_CASE)
        private val WITH = Regex("""^(?:(?:Lesung|Konzert)\s+)?[Mm]it\s+(.+)$""")
        private val IN_TALK = Regex("""^(.+?) im Gespräch(?: mit (.+))?$""")
        private val READS = Regex("""^(.+?) liest:""")
        private val TALK = Regex("""\bliest\b|\bLesung\b|Buchpremiere|im Gespräch""", RegexOption.IGNORE_CASE)

        /**
         * A guided tour, and the `Einblicke:` open-space and workshop sessions, are not performances. A listing line
         * `Exklusiv für den BE-Freundeskreis` closes the event to the public: the friends' circle's rehearsal visits and talks (events 21736 to 21739).
         */
        fun isOutOfScope(
            title: String,
            lines: List<String> = emptyList()
        ): Boolean = TOUR.containsMatchIn(title) || title.startsWith("Einblicke:") || lines.any(MEMBERS_ONLY::containsMatchIn)

        fun eventType(
            title: String,
            byline: String?,
            marks: List<String>
        ): EventType =
            when {
                byline?.startsWith("Konzert") == true -> EventType.CONCERT
                "Diskurs" in marks || TALK.containsMatchIn("$title ${byline.orEmpty()}") -> EventType.READING
                else -> EventType.SHOW
            }

        /**
         * The people a reading or a concert bills in its listing lines, for a production page without a `Besetzung`:
         * `Mit Matthias Brandt`, `Lesung mit Sven Regener`, `Konzert mit A, B und C`, `Robert Habeck im Gespräch mit Thomas Zimmer`,
         * `Caterina Lobenstein im Gespräch`, or the title `Christiane Paul liest: …`. A part that is no person's name bills nobody.
         */
        fun billedInListing(
            title: String,
            lines: List<String>
        ): List<ScrapedArtist> {
            val names =
                lines.firstNotNullOfOrNull { WITH.find(it)?.parts(1) }
                    ?: lines.firstNotNullOfOrNull { IN_TALK.find(it)?.parts(1, 2) }
                    ?: READS.find(title)?.parts(1)
                    ?: return emptyList()
            return names.flatMap(::performersListed)
        }

        private fun MatchResult.parts(vararg indices: Int): List<String> = indices.map { groupValues[it] }.filter { it.isNotBlank() }

        /** `22/9 EURO` is 22, the full price; a seat category (`B`) states no amount. */
        private fun amount(price: String): BigDecimal? =
            price
                .takeIf { EURO.containsMatchIn(it) }
                ?.let { FIRST_AMOUNT.find(it) }
                ?.groupValues
                ?.get(1)
                ?.toBigDecimal()
    }
}
