package de.norm.events.scraper.wildatheart

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay

/**
 * Pure HTML parser for Wild at Heart's retro `concerts.php` programme page.
 *
 * A hand-coded frameset (`wah.htm`); the programme is one `/concerts.php` page reached from the
 * `topics.htm` nav frame. Every event is a `<tr>` with a leading `.datum` cell (`Weekday DD.MM.`,
 * **no year**), a `.band` headliner and any number of `.supportband` acts (each tagged with a
 * `.stil-country` `(Genre - Country)` label), an optional `.dj` (a bandless banner can name it instead), a flyer under `/uploads/img/…`,
 * and an optional `.headlines` banner that may embed a presale link (`Tickets:<url>` or `Tickets
 * unter <url>`), a `Beginn HH:MM` start time, or an `Eintritt frei` note. No per-event URLs — one
 * page.
 *
 * A row without a banner time stores the house doors instead of nothing: `info.htm` states
 * "Geöffnet ist für Konzerte und Events von 20 Uhr bis Open End", and the one per-event time
 * the listing prints, Wild Wednesday's `Beginn 21:00`, is an hour after it (#1403).
 *
 * Dates carry a weekday but no year, so the year comes from the weekday via
 * [inferYearForWeekday]: among nearby candidate years the one whose `DD.MM.` lands on the
 * stated weekday and falls closest to today. Recently-passed events stay listed and are dropped
 * centrally at persistence (`EventUpsertService`), so this parser returns every dated row as-is.
 *
 * @see WildAtHeartWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.wildatheartberlin.de/concerts.php">Wild at Heart programme</a>
 */
class WildAtHeartOverviewPageScraper(
    /** Clock for year inference; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events from the programme page, one per dated `<tr>` row.
     *
     * @param baseUrl the URL the document was fetched from, each event's `sourceUrl`.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val rows = document.select("tr:has(.datum)")
        return rows.parseListing(logger, "Wild at Heart event row") { row ->
            parseRow(row, baseUrl)
        }
    }

    /** Parses one event `<tr>` row into a [ScrapedEvent]. */
    private fun parseRow(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val eventDate =
            parseDatum(row.textAt(".datum")) ?: run {
                logger.warn { "Could not parse Wild at Heart date from '${row.textAt(".datum")}', skipping row" }
                return null
            }

        // The headliner is the `.band`; a bandless row (e.g. a flea market) falls back to its banner headline.
        val bandName = row.selectFirst(".band")?.text()?.let(::stripQuotes)
        val headline = row.textAt(".headlines")
        val title = (bandName ?: headline)?.takeIf { it.isNotBlank() }
        if (title == null) {
            logger.warn { "Wild at Heart event on $eventDate has no title, skipping" }
            return null
        }

        val genre = parseGenre(row.textAt(".stil-country"))
        val supportNames = row.select(".supportband").map { stripQuotes(it.text()) }.filter { it.isNotBlank() }
        val djNames =
            row
                .select(".dj")
                .map { it.text().trim() }
                .filter { it.isNotBlank() }
                .ifEmpty { listOfNotNull(headline?.takeIf { bandName == null }?.let { BANNER_DJ.find(it)?.groupValues?.get(1) }) }
                .flatMap(::splitDjs)

        // A `.headlines` banner only decorates a real event (band present); when it *is* the title
        // (bandless row) it is not repeated as a subtitle.
        val subtitle = if (bandName != null) cleanBanner(headline) else null
        val description = row.select(".beschreibung").joinToString("\n") { it.text().trim() }.takeIf { it.isNotBlank() }

        val ticketUrl = headline?.let { TICKETS_PATTERN.find(it)?.groupValues?.get(1) }
        val startTime = headline?.let { parseBannerStart(it) }
        // A banner time is the venue's specific statement for that row — the flea market's `ab 14 Uhr`
        // contradicts the house rule — so the house doors apply only where the row states nothing.
        val doorsTime = HOUSE_DOORS.takeIf { startTime == null }
        val free = hasFreeEntryPhrase(headline)

        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            // No category field; infer from the title (concert by default for this live-music venue,
            // flipping only on an unambiguous keyword — a "Flohmarkt" → OTHER).
            eventType = inferConcertVenueType(title),
            eventDate = eventDate,
            startTime = startTime,
            doorsTime = doorsTime,
            imageUrl = row.selectFirst("img[src]")?.absUrl("src")?.takeIf { it.isNotBlank() },
            // No per-event URLs on this single-page site — the programme page is the source.
            sourceUrl = baseUrl,
            sourceId = EventSource.WILD_AT_HEART.dateTitleId(eventDate, title),
            ticketUrl = ticketUrl,
            genre = genre,
            free = free,
            artists = buildArtists(bandName, supportNames, djNames)
        )
    }

    /**
     * The lineup: the `.band` headliner(s) first, then support acts and DJs in listing order. A
     * bandless row (title from the banner) contributes no headliner — its title is an event name.
     * Non-artist labels (placeholders, "+Guest", segment labels) are dropped.
     */
    private fun buildArtists(
        bandName: String?,
        supportNames: List<String>,
        djNames: List<String>
    ): List<ScrapedArtist> =
        buildList {
            if (bandName != null) addAll(headlinersFromTitle(bandName))
            supportNames.filterNot { isNonArtistName(it) }.forEach { add(ScrapedArtist(name = it, role = ArtistRole.SUPPORT)) }
            djNames.filterNot { isNonArtistName(it) }.forEach { add(ScrapedArtist(name = it, role = ArtistRole.DJ)) }
        }

    /**
     * Parses a `.datum` cell like "Mi 15.07." into a [LocalDate]: weekday abbreviation and
     * `DD.MM.` from the text, year [inferred][inferYearForWeekday] from the weekday. `null`
     * without a parseable date.
     */
    private fun parseDatum(text: String?): LocalDate? {
        if (text == null) return null
        val match = DATUM_PATTERN.find(text) ?: return null
        val (weekdayAbbrev, day, month) = match.destructured
        val weekday = parseGermanWeekdayAbbreviation(weekdayAbbrev)
        val monthDay = runCatching { MonthDay.of(month.toInt(), day.toInt()) }.getOrNull() ?: return null
        return inferYearForWeekday(monthDay, weekday, clock)
    }

    /**
     * The genre from a `.stil-country` label like "(Punk - USA)" → "Punk". The label packs style
     * and country as "(Style - Country)"; only the part before " - " is kept. An empty "( - )"
     * yields `null`.
     */
    private fun parseGenre(stilCountry: String?): String? {
        if (stilCountry == null) return null
        val inner = stilCountry.trim().removeSurrounding("(", ")").trim()
        return inner
            .substringBefore(" - ")
            .trim()
            .trim('-')
            .blankToNull()
    }

    /**
     * The start time a `.headlines` banner states — "Beginn 21:00", or the flea market's "ab 14
     * Uhr" (#1142). `null` when the banner names no time, which most rows do not (see
     * [WILD_AT_HEART_LIMITATIONS]).
     */
    private fun parseBannerStart(headline: String): LocalTime? =
        labelledClock(headline, START_LABELS)
            ?: AB_UHR_PATTERN.find(headline)?.let { match ->
                val minute = match.groupValues[2].toIntOrNull() ?: 0
                runCatching { LocalTime.of(match.groupValues[1].toInt(), minute) }.getOrNull()
            }

    /** Strips the decorative surrounding double-quotes and whitespace a band/support name is wrapped in. */
    private fun stripQuotes(text: String): String = text.trim().trim('"').trim()

    /**
     * Cleans a `.headlines` banner for use as a subtitle — drops any embedded presale link. The weekly
     * Wild Wednesday banner is series boilerplate, so it is no subtitle; its free entry and start are read off it.
     */
    private fun cleanBanner(headline: String?): String? =
        headline
            ?.takeUnless { WILD_WEDNESDAY_BANNER.containsMatchIn(it) }
            ?.replace(TICKETS_PATTERN, "")
            .blankToNull()

    companion object {
        /** The doors the venue's `info.htm` states for concerts and events: "von 20 Uhr bis Open End". */
        private val HOUSE_DOORS: LocalTime = LocalTime.of(20, 0)

        /** A `.datum` cell "Weekday DD.MM.", capturing the German weekday abbreviation, day and month. */
        private val DATUM_PATTERN = Regex("""(Mo|Di|Mi|Do|Fr|Sa|So)\s*(\d{1,2})\.(\d{1,2})\.""", RegexOption.IGNORE_CASE)

        /**
         * A presale link in a `.headlines` banner: `Tickets:<url>`, `Tickets unter <url>` or `Tickets unter: <url>` (#3283), or `Online: <url>`
         * after a line that names the shops (event 12047).
         */
        private val TICKETS_PATTERN = Regex("""(?:Tickets(?:\s+unter)?:?|Online:)\s*(https?://\S+)""", RegexOption.IGNORE_CASE)

        /** The weekly series banner: `WILD WEDNESDAY! DISCOVER NEWCOMER BANDS FOR FREE! … Eintritt frei! Beginn 21:00`. */
        private val WILD_WEDNESDAY_BANNER = Regex("""^\s*WILD WEDNESDAY\b""", RegexOption.IGNORE_CASE)

        /** The DJ a bandless banner names at its end: `HANG-OVER BERLIN, die Party zum Nachgluehen mit DJ Leo Catrileo` (event 15994). */
        private val BANNER_DJ = Regex("""\bmit\s+(DJs?\s+[^,.!?]+?)\s*[.!]?$""", RegexOption.IGNORE_CASE)

        /** An "ab HH Uhr" / "ab HH:MM Uhr" start time in a `.headlines` banner. */
        private val AB_UHR_PATTERN = Regex("""\bab\s+(\d{1,2})(?:[:.](\d{2}))?\s*Uhr\b""", RegexOption.IGNORE_CASE)
    }
}

/**
 * A `DJs` line names each of its DJs: `DJs Peter + Louie Wray` is `DJ Peter` and `Louie Wray`. A one-word name keeps the
 * `DJ` the line gave it, which tells it apart from every other Peter.
 */
internal fun splitDjs(line: String): List<String> {
    val names = DJS_LINE.matchEntire(line)?.groupValues?.get(1) ?: return listOf(line)
    return names
        .split(DJS_SEPARATOR)
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .map { if (' ' in it) it else "DJ $it" }
}

private val DJS_LINE = Regex("""djs\s+(.+)""", RegexOption.IGNORE_CASE)

private val DJS_SEPARATOR = Regex("""\s+[+&]\s+|\s*,\s*""")
