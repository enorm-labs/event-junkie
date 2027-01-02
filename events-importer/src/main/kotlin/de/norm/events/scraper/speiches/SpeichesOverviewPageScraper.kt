package de.norm.events.scraper.speiches

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.genretag.isGenreLabel
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.time.Clock
import java.time.LocalDate
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Whether the date is 1 January, where the table puts an act without a date. */
internal fun LocalDate.isPlaceholderDay(): Boolean = MonthDay.from(this) == MonthDay.of(1, 1)

/**
 * Pure HTML parser for the Speiche programme table that rockradio.de hosts for the pub.
 *
 * Each row has five cells: `Fr 09.10.`, `20.00`, the kind (`Konzert` or `rockradio.de-live`) over
 * `Ort: …`, a poster, and one line of text. Every cell links to `<script>.php?auswahl_lfdnr=<n>`, whose number identifies
 * the event. The script is `veranstaltungen_info.php` for a concert and `sendung_info.php` for a broadcast. The two number
 * separately, so the link keeps the row's own script (#7145). The traps:
 *
 * - **Rows at `Ort: Club23`** are the Kulturbrauerei club, another venue, and are skipped.
 * - **No year.** The row's year is the one within a year of today whose date falls on the printed weekday.
 * - **Acts without a date** stand on placeholder rows dated `01.01.`, which can fit such a year too. A 1 January more than
 * [PLACEHOLDER_HORIZON_DAYS] days ahead is skipped, and [SpeichesWebsiteImporter] checks a nearer one against its event page.
 * - **The text** is `<act> - <style> - Eintritt immer frei`: the first part is the title, the rest the
 * subtitle, and the entry note sets [ScrapedEvent.free]. Entry is free at every concert, and some rows leave the note out,
 * so a `Konzert` row that names no euro amount is free too. A broadcast without the note is not. The house series (`Jazz am Sonntag`,
 * `Speiches Open Stage`) name their act after `mit`, if at all (event 22605); `Jazz am Sonntag` names its band before `spielt`.
 * - **A style list glued with commas** (`Musicians Welcome! Folk,Blues,Soul`) feeds the genre and leaves the subtitle (event 13037).
 * - **`=` joins a band and its line-up in either order.** `The Shallaras = Angela Cory + Mauro Pandolfino` opens on the band.
 * `Pad Schneider u. Wille Borchert = Brother Loui (Pad Schneider & Wille Borchert) Rhythm&Blues` opens on the line-up, repeats it in brackets,
 * and glues its style on with no dash (event 12888).
 * - **A night can open on `mit`** (`mit Roman J Koschuth`, event 17578), which goes: the title and the act are the name after it.
 * - **A `Lesung:` label** opens a reading the table files as `Konzert` (event 12519). It is a [EventType.READING],
 * and the names after the label are its authors.
 * - **`rockradio.de-live`** is the radio's own broadcast from the pub, a talk as often as a band. It is a
 * [EventType.READING] when the text names an interview or `im Gespräch`, else [EventType.OTHER].
 *
 * @see SpeichesWebsiteImporter for the HTTP fetch orchestrator.
 */
class SpeichesOverviewPageScraper(
    /** Clock for the year inference; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val rows = document.select("tr:has(> td a[href*=auswahl_lfdnr])")
        return rows.parseListing(logger, "Speiche programme row") { parseRow(it, baseUrl) }
    }

    private fun parseRow(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val cells = row.select("> td")
        val (link, segments, date) = listingAtPub(row, cells) ?: return null
        val (script, id) = link.destructured
        val title = segments.first().replaceFirst(LEADING_WITH, "")
        val subtitle = segments.drop(1).joinToString(" – ").ifBlank { null }
        val isConcertRow = cells[KIND_CELL].selectFirst("a")?.text() == CONCERT_KIND
        val rowText = cells[TEXT_CELL].text()
        val eventType =
            when {
                READING_LABEL.containsMatchIn(title) -> EventType.READING
                isConcertRow -> EventType.CONCERT
                TALK.containsMatchIn(segments.joinToString(" ")) -> EventType.READING
                else -> EventType.OTHER
            }

        return ScrapedEvent(
            title = title,
            subtitle = subtitle?.replace(GLUED_GENRE_LIST, "")?.trim()?.ifBlank { null },
            eventType = eventType.name,
            eventDate = date,
            startTime = parseTime(cells.getOrNull(TIME_CELL)?.text(), DOTTED_TIME),
            imageUrl =
                row
                    .selectFirst("img[src]")
                    ?.attr("src")
                    ?.takeUnless { it.contains("logo") }
                    ?.let { resolveUrl(baseUrl, it) },
            sourceUrl = resolveUrl(baseUrl, "$script?auswahl_lfdnr=$id"),
            sourceId = "${EventSource.SPEICHES.sourceIdPrefix}$id",
            genre = normalizeGenre(subtitle?.replace(GLUED_RHYTHM_AND_BLUES, "Blues")).filter(::isGenreLabel).joinToString(", ").ifBlank { null },
            free = FREE_ENTRY.containsMatchIn(rowText) || (isConcertRow && euroAmounts(rowText).isEmpty()),
            artists = if (eventType == EventType.CONCERT || READING_LABEL.containsMatchIn(title)) actsOf(title, subtitle) else emptyList()
        )
    }

    /** The row's event link, text segments and date, or `null` for a row at another place, without text, or without a date that fits. */
    private fun listingAtPub(
        row: Element,
        cells: List<Element>
    ): Triple<MatchResult, List<String>, LocalDate>? {
        val link = row.selectFirst("a[href*=auswahl_lfdnr]")?.attr("href")?.let { EVENT_LINK.find(it) }
        val place = cells.getOrNull(KIND_CELL)?.text()?.let { PLACE.find(it)?.groupValues?.get(1) }
        val segments =
            cells
                .getOrNull(TEXT_CELL)
                ?.takeIf { place == HOUSE_PLACE }
                ?.let(::textWithBreaksAsDashes)
                ?.split(SEGMENT_DASH)
                ?.map(::withoutNotes)
                ?.filter { it.isNotBlank() }
                ?.ifEmpty { null }
                ?.let(::withBandFirst)
        val date = cells.getOrNull(DATE_CELL)?.text()?.let(::dateOf)
        if (link == null || segments == null || date == null) {
            logger.debug { "Skipping Speiche row ${link?.groupValues?.get(2) ?: "?"} at '$place' dated '${cells.firstOrNull()?.text()}'" }
            return null
        }
        return Triple(link, segments, date)
    }

    /** [segments] with a first segment that opens on the line-up cut into band and style. The repeated names tell it from `<band> = <line-up>`. */
    private fun withBandFirst(segments: List<String>): List<String> {
        val line = segments.first()
        val (band, repeatedLineUp, style) = BAND_WITH_LINE_UP.matchEntire(line.substringAfter(" = "))?.destructured ?: return segments
        if (namesOf(line.substringBefore(" = ")) != namesOf(repeatedLineUp)) return segments
        return listOf(band, style).filter { it.isNotBlank() } + segments.drop(1)
    }

    private fun namesOf(lineUp: String): Set<String> = lineUp.split(LINE_UP_JOINER).toSet()

    /** [segment] without the entry note, the series reminder and a trailing ellipsis. */
    private fun withoutNotes(segment: String): String =
        listOf(FREE_ENTRY, REPEAT_NOTE, TRAILING_ELLIPSIS).fold(segment) { text, note -> note.replace(text, " ") }.trim()

    /** The text cell with each `<br>` read as a segment dash, as the venue uses it, and its `´` apostrophes folded. */
    private fun textWithBreaksAsDashes(cell: Element): String? {
        val copy = cell.clone()
        copy.select("br").forEach { it.replaceWith(TextNode(" - ")) }
        return copy
            .text()
            .replace('´', '\'')
            .trim()
            .ifBlank { null }
    }

    /** The date in the year within a year of today on which `DD.MM.` falls on the printed weekday, or `null`. A far placeholder is `null` too. */
    private fun dateOf(cell: String): LocalDate? {
        val match = DATE.find(cell.replace('\u00a0', ' '))
        val weekday = match?.let { parseGermanWeekdayAbbreviation(it.groupValues[1]) } ?: return null
        val (day, month) = match.destructured.let { it.component2().toInt() to it.component3().toInt() }
        val today = LocalDate.now(clock)
        return (today.year - 1..today.year + 1)
            .mapNotNull { year -> runCatching { LocalDate.of(year, month, day) }.getOrNull() }
            .filter { it.dayOfWeek == weekday && it >= today.minusMonths(2) && it <= today.plusYears(1) }
            .minByOrNull { abs(it.toEpochDay() - today.toEpochDay()) }
            ?.takeUnless { it.isPlaceholderDay() && it > today.plusDays(PLACEHOLDER_HORIZON_DAYS) }
    }

    /**
     * The acts of a concert or the authors of a reading: the band before `spielt` in a house series, otherwise the title's names
     * without a country tag, an instrument note (`Marcos Coll m-harp`), a band's line-up after `=`, a label before `:`,
     * or a genre list glued on with a dash (`Tom Blacksmith (ITA/D )- Blues, Soul`). A name written all lower case,
     * such as the duo `glass and stone` (event 12518), is one act: it has no instrument note, and its `and` joins no bill.
     * `Van Morrison Tribute Band Madame George` bills the band's own name (event 13039). A Christmas night's label after the last act
     * goes too: `Jürgen Gehrhardt, Carlos Dalelane X-Mas Groove- Blues, Soul, Rock´n´Roll` bills two acts (event 18876).
     * A bracketed instrument note parts the names it follows: `Leo Pogodda (g,voc) Ori Davidson (b)` bills two acts (event 21371).
     */
    private fun actsOf(
        title: String,
        subtitle: String?
    ): List<ScrapedArtist> {
        if (HOUSE_SERIES.containsMatchIn(title)) {
            val act = subtitle?.let(PLAYS::find) ?: SERIES_ACT.find(title) ?: subtitle?.let(SERIES_ACT::find)
            return listOfNotNull(act?.let { ScrapedArtist(name = it.groupValues[1], role = ArtistRole.HEADLINER) })
        }
        val names =
            title
                .replaceFirst(TRIBUTE_BAND_PREFIX, "")
                .substringBefore(" = ")
                .let(::withoutGenreTail)
                .replace(CHRISTMAS_LABEL, "")
                .replace(INSTRUMENT_BRACKET, ", ")
                .trim()
                .removeSuffix(",")
                .replace(COUNTRY_TAG, "")
                .replace(SERIES_LABEL, "")
        return names
            .split(", ")
            .filter { it.isNotBlank() }
            .flatMap { name ->
                if (name.first().isLowerCase()) {
                    listOf(ScrapedArtist(name = name.trim(), role = ArtistRole.HEADLINER))
                } else {
                    headlinersFromTitle(INSTRUMENT_NOTE.replace(name, "").trim())
                }
            }.distinctBy { it.name }
    }

    /** [names] without a `- Blues, Soul` tail, cut only when every part of it is a genre. */
    private fun withoutGenreTail(names: String): String {
        val tail = GENRE_TAIL.find(names) ?: return names
        val genres = tail.groupValues[1].split(",").map { it.trim() }
        return if (genres.all { it.isNotEmpty() && isGenreLabel(it) }) names.substring(0, tail.range.first) else names
    }

    private companion object {
        /** The one real 1 January night measured was listed 8 days ahead, and ordinary concerts up to 23 days ahead. */
        const val PLACEHOLDER_HORIZON_DAYS = 31L

        const val DATE_CELL = 0
        const val TIME_CELL = 1
        const val KIND_CELL = 2
        const val TEXT_CELL = 4
        const val HOUSE_PLACE = "Speiche"
        const val CONCERT_KIND = "Konzert"
        val READING_LABEL = Regex("""^Lesung\s*:""", RegexOption.IGNORE_CASE)

        /** A `mit` before a capitalised name that opens the text; `im Gespräch mit` does not open it. */
        val LEADING_WITH = Regex("""^mit\s+(?=\p{Lu})""")
        val TALK = Regex("""\bim\s+gespräch\b|\binterview\b""", RegexOption.IGNORE_CASE)

        /** The table prints `20.00`. */
        val DOTTED_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH.mm")

        /** The script and the number: `sendung_info.php` and `41240`. The `name_der_seite1` parameter is not needed. */
        val EVENT_LINK = Regex("""([\w-]+\.php)\?auswahl_lfdnr=(\d+)""")
        val PLACE = Regex("""Ort:\s*(\S+)""")
        val DATE = Regex("""([A-Za-z]{2})\s+(\d{1,2})\.(\d{1,2})\.""")

        /** The dash between the parts of the text; `Zigarrenkisten- Gitarren` has no space before its hyphen. */
        val SEGMENT_DASH = Regex("""\s+[-–]\s+""")

        /** `Eintritt immer frei`, `immer Eintritt frei`, and the `Einritt Frei` typo. */
        val FREE_ENTRY = Regex("""(?i)(?:immer\s+)?ein(?:t)?ritt\s+(?:immer\s+)?frei""")

        /** The reminder a series row ends on: `... jeden Sonntag`, `jetzt jeden Montag`. */
        val REPEAT_NOTE = Regex("""(?i)(?:jetzt\s+)?jeden\s+(?:Montag|Sonntag)\s*$""")

        val TRAILING_ELLIPSIS = Regex("""\s*\.{2,}\s*$""")

        /** `Folk,Blues,Soul`: three or more words joined by bare commas at the end of the subtitle. A list of acts has spaces. */
        val GLUED_GENRE_LIST = Regex("""(?:^|\s+)\p{L}+(?:,\p{L}+){2,}\s*$""")

        /** `Rhythm&Blues` hides its `Blues` from the genre lookup, which splits on a spaced `&` only. */
        val GLUED_RHYTHM_AND_BLUES = Regex("""(?i)\brhythm&blues\b""")

        /** The part after the `=` in `<line-up> = <band> (<line-up>) <style>`, with or without the style. */
        val BAND_WITH_LINE_UP = Regex("""(.+?)\s*\(([^)]+)\)\s*(.*)""")
        val LINE_UP_JOINER = Regex("""\s+(?:u\.|und|&|\+)\s+|\s*,\s*""")

        /** The tribute's subject in front of the band's name; the lookahead keeps a title that ends in `Tribute Band`. */
        val TRIBUTE_BAND_PREFIX = Regex("""(?i)^.+?\btribute\s+band\s+(?=\S)""")

        val HOUSE_SERIES = Regex("""(?i)^(?:jazz am sonntag|speiches open stage|beste handgemachte musik)""")

        /** `Speiches Open Stage mit Steffen Siegmund`, `mit Martin Rose + Very Special Guest`: a full name, so `mit Gästen` is none. */
        val SERIES_ACT = Regex("""(?:^|\s)mit\s+(\p{Lu}[\p{L}'’.-]*(?:\s+\p{Lu}[\p{L}'’.-]*){1,3})(?=\s*(?:[+,&]|$))""")
        val PLAYS = Regex("""^(.+?)\s+spielt\b""")
        val COUNTRY_TAG = Regex("""\s*\(\s*[A-Z]{1,3}(?:\s*/\s*[A-Z]{1,3})*\s*\)""")

        /** A dash glued to the last act or its country tag; [SEGMENT_DASH] has already split on a spaced one. */
        val GENRE_TAIL = Regex("""\s*[-–]\s+(.+)$""")

        /** `X-Mas Groove`, `Xmas Special`: the night's label after the last act, not part of its name. */
        val CHRISTMAS_LABEL = Regex("""(?i)\s+x-?mas\b.*$""")
        val SERIES_LABEL = Regex("""^[^:]+:\s+""")

        /** A bracketed instrument note after a name: `(g,voc)`, `(b)`, `(dr)`. Lower case, so a `(USA)` country tag stays. */
        val INSTRUMENT_BRACKET = Regex("""\s*\([a-z][a-z,./ ]*\)""")

        /** Lower-case words after a name, the instrument abbreviations of `Remy Bankyln g. voc`. */
        val INSTRUMENT_NOTE = Regex("""(?:\s+[a-z][\w.-]*)+$""")
    }
}
