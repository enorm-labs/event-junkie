package de.norm.events.scraper.deutschestheater

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.endOn
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parser for the Deutsches Theater's Spielplan (`/programm/spielplan`). A
 * `li.singleEntryWrapper--event` is one performance. The calendar link carries its record id
 * (`?do=downloadEvent&uid=3355`), which is the identity, because every performance of a
 * production links the same page.
 *
 * The button is a shop link, or a plain label: `Ausverkauft`, `Eintritt frei`, `Vorverkauf hat
 * noch nicht begonnen`. A row on the stage `Mobil` is a visit to a school, so it is out of scope.
 */
class DeutschesTheaterSpielplanScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select("li.singleEntryWrapper--event")
            .filterNot(::isSchoolVisit)
            .parseListing(logger, "Deutsches Theater performance", url = baseUrl, ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val title = row.textAt("h3")
        if (title == null) {
            logger.warn { "Deutsches Theater row without a title, skipping it" }
            return null
        }
        val page = row.selectFirst("h3 a[href]")?.absUrl("href").blankToNull()
        val date = parseGermanDate(row.textAt("p.date"))
        val id =
            row
                .attrAt("a.downloadEvent[href]", "href")
                ?.let { RECORD_ID.find(it) }
                ?.groupValues
                ?.get(1)
        if (page == null || date == null || id == null) {
            logger.warn { "Deutsches Theater row without a page, a date or an id ($title, $page, $date, $id), skipping it" }
            return null
        }
        val stage = row.textAt("p.place")
        if (isOutOfScope(title, stage)) {
            logger.info { "Skipping Deutsches Theater performance $id: out of scope ($title, $stage)" }
            return null
        }
        val credits = row.textAt("p.description")
        val tags = row.select("ul.list--tags > li").map { it.text() }
        val hints = row.select(".dtb-tooltip-list__item").map { it.attr("data-bs-title") }
        val button = row.textAt("p.button")
        val clock = row.textAt("p.time").orEmpty()
        val startTime = parseClockPrefix(clock.substringBefore(UNTIL))
        val endTime = parseClockPrefix(clock.substringAfter(UNTIL, ""))
        val type = eventType(title, credits, tags)
        return ScrapedEvent(
            title = title,
            subtitle = (listOfNotNull(credits?.let(::readableCredits)) + hints.filter { it.endsWith(SURTITLES) }).joinToString(" · ").blankToNull(),
            eventType = type.name,
            eventDate = date,
            startTime = startTime,
            endDate = endTime?.let { endOn(date, startTime, it) },
            endTime = endTime,
            room = stage,
            sourceUrl = page,
            sourceId = "${EventSource.DEUTSCHES_THEATER.sourceIdPrefix}$id",
            ticketUrl = row.attrAt("a.button--extrapadding[href]", "href"),
            soldOut = button.equals("Ausverkauft", ignoreCase = true),
            free = hasFreeEntryPhrase(button),
            status = parseEventStatus((tags + listOfNotNull(button)).joinToString(" ")),
            artists = if (type == EventType.CONCERT) concertAct(title) else emptyList()
        ).forChildrenIf(childrensPhrase(title, credits, hints))
    }

    private companion object {
        const val UNTIL = "→"
        const val SURTITLES = "Übertitel"

        /** The highest school year that marks a show for children: a fourth grader is nine or ten (EVENT_SCOPE.md §3.5). */
        const val LAST_PRIMARY_YEAR = 4
        val RECORD_ID = Regex("""[?&]uid=(\d+)""")
        val SCHOOL_YEAR = Regex("""ab Klasse (\d+)""")

        /** The house's three stages and the rooms it opens for talks and concerts. */
        val HOUSE_ROOM =
            Regex("""DT Bühne|Kammer(?:spiele)?|Box|Bar|Lounge|Saal|\p{L}*foyer|\p{L}+zimmer|(?:Große |Kleine )?Probebühne.*""", RegexOption.IGNORE_CASE)
        val PARTICIPATION = Regex("""\bführung\b|theaterführung|\bworkshop\b""", RegexOption.IGNORE_CASE)

        /** A credit label, printed in capitals inside the line: `von Noah Haidle REGIE Anna Bergmann`. */
        val CREDIT_LABEL = Regex("""\s*\b(REGIE|MODERATION)\s+""")
        val TALK = Regex("""\b(?:lesung|vortrag|debatte|buchpremiere|buchpräsentation|liest)\b|\bim gespräch\b|\bmoderation\b""", RegexOption.IGNORE_CASE)
        val TALK_TAGS = setOf("Vortrag", "Gespräch", "Lesung", "Diskussion", "Buchpremiere")

        /** `Weihnachtskonzert: Nichtseattle`: the act follows the label. */
        val LABELLED_CONCERT = Regex("""^[^:]*konzert:\s+(.+)$""", RegexOption.IGNORE_CASE)

        fun isSchoolVisit(row: Element): Boolean = row.textAt("p.place") == "Mobil"

        /** A guest performance in another house, or a tour or workshop (EVENT_SCOPE.md §3.2). A row that names no stage is at the house. */
        fun isOutOfScope(
            title: String,
            stage: String?
        ): Boolean = (stage != null && !HOUSE_ROOM.matches(stage)) || PARTICIPATION.containsMatchIn(title)

        /** `von Noah Haidle · Regie: Anna Bergmann`. */
        fun readableCredits(credits: String): String =
            CREDIT_LABEL.replace(credits) { label -> " · ${label.groupValues[1].lowercase().replaceFirstChar(Char::uppercase)}: " }.removePrefix(" · ")

        /**
         * The row's own format tag decides. Without one, a staged work names its director (`REGIE`), so only a row with no
         * director is read for the words of a talk or a reading.
         */
        fun eventType(
            title: String,
            credits: String?,
            tags: List<String>
        ): EventType =
            when {
                "Konzert" in tags -> EventType.CONCERT
                "Party" in tags -> EventType.PARTY
                tags.any(TALK_TAGS::contains) -> EventType.READING
                credits?.contains("REGIE") == true -> EventType.SHOW
                TALK.containsMatchIn("$title ${credits.orEmpty()}") -> EventType.READING
                else -> EventType.SHOW
            }

        fun concertAct(title: String): List<ScrapedArtist> =
            LABELLED_CONCERT
                .find(title)
                ?.let { listOf(ScrapedArtist(name = it.groupValues[1], role = ArtistRole.HEADLINER)) }
                .orEmpty()

        fun childrensPhrase(
            title: String,
            credits: String?,
            hints: List<String>
        ): String? =
            hints.firstNotNullOfOrNull { hint -> SCHOOL_YEAR.find(hint)?.takeIf { it.groupValues[1].toInt() <= LAST_PRIMARY_YEAR }?.value }
                ?: childrensShowPhrase(title, credits)
    }
}
