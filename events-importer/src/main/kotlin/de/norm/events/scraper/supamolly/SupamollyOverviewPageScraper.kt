package de.norm.events.scraper.supamolly

import de.norm.events.event.ArtistRole
import de.norm.events.genretag.isGenreLabel
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.COMPACT_DATE
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FOUR_DIGIT_CLOCK
import de.norm.events.scraper.GERMAN_MONTH_NAMES
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.commaListActs
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.stripArtistPrefix
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for Supamolly Berlin's retro hand-coded single-page programme.
 *
 * The whole programme is one `<table>` on `?p=programm` (byte-identical to the homepage). Every night is a
 * `<tr class="event" id="YYYYMMDDHHMM">` whose **`id` is a date+time stamp** — the most stable signal on the page (ADR-007
 * selector priority 4) and the basis for [ScrapedEvent.eventDate] and [ScrapedEvent.sourceId]. Its `td.date` carries a year-less
 * `DD.MM.`, an `HH:MM` time and an optional flyer; its `td.evcont` holds one `div.even` per act: a `.tit` name, a `.beschr` note, a `.lin` link.
 *
 * - **The lineup is the billing.** No separate headline: the venue's own RSS renders a night as
 * its act names joined with ", ", so that joined string is the title and the `.even` names the
 * artist list, first billed the headliner. A block with an empty `.tit` is an extra reference
 * link for the act above, not an act, and dropped.
 * - **Monthly programme posters are rows.** A flyer-only row announces the printed programme, not an event ([isProgrammePoster]).
 * A known wording is one at any stamp ([POSTER_TITLE]: "Januar Programm 2027" at 23:30, #6839). A new wording that opens with
 * the month or `Programm` is one only at 23:59 ([PROGRAMME_POSTER_TITLE]), the stamp every other poster carried.
 * - **Service notes sit in an act slot.** The weekly "Kuchen & Kaffee" social is billed like an act, its time only in
 * `td.date .uhr`. A programme note ([isProgrammeNote]) stays the title but is never an artist, so [inferUnmarkedTitleType]
 * types the night instead of defaulting to a concert. It is the social's name, any name with an inline `HH:MM Uhr`, which no
 * performer states, a party's name ([PARTY_NIGHT_PATTERN]) or an evening's name ([EVENING_NAME_PATTERN], `Klavier Punk Abend`, event 17594).
 * - **A block can frame its act** in a role label (`Lieve:`, `Vorprogram:`, `Aftershow Djs …`), an origin or a festival ([billedActs]).
 * - **A night's name can fill an act slot, its DJ in the note.** [nightDj] bills `DjTerror Wave …` as `DJ Terror Wave` (#3564).
 * - **An act's note is sometimes its style.** `.beschr` holds `Punk Rock` as often as
 * `Kaffee & Kuchen ab 19:30`, so only the genres the vocabulary knows become the night's
 * [ScrapedEvent.genre] ([parseGenre]); the whole note stays the description.
 *
 * @see SUPAMOLLY_LIMITATIONS for what the venue does not publish.
 * @see SupamollyWebsiteImporter for the HTTP fetch orchestrator.
 */
class SupamollyOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events from the programme page.
     *
     * @param baseUrl the URL the document was fetched from, for resolving relative links.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val rows = document.select("tr.event[id]")
        return rows.parseListing(logger, "Supamolly event row") { row ->
            parseEventRow(row, baseUrl)
        }
    }

    /**
     * Parses one `<tr class="event">` row into a [ScrapedEvent], or `null` without a
     * `YYYYMMDDHHMM` id or billed act name, or for a monthly programme poster.
     */
    private fun parseEventRow(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val stamp = row.id().takeIf { STAMP_PATTERN.matches(it) }
        if (stamp == null) {
            logger.warn { "Supamolly event row has no YYYYMMDDHHMM id (got '${row.id()}'), skipping" }
            return null
        }

        val eventDate = parseStampDate(stamp)
        if (eventDate == null) {
            logger.warn { "Could not parse date from Supamolly row id '$stamp', skipping" }
            return null
        }

        val blocks = row.select("td.evcont .even").map { parseActBlock(it) }
        val actNames = blocks.mapNotNull { it.name }
        val rawTitle = actNames.joinToString(", ")
        if (rawTitle.isBlank()) {
            logger.warn { "Supamolly row '$stamp' bills no act, skipping" }
            return null
        }
        if (actNames.all { BAR_OPENING.containsMatchIn(it) }) {
            logger.info { "Skipping Supamolly row '$stamp': it names only the bar's opening ($rawTitle)" }
            return null
        }
        if (isProgrammePoster(stamp, rawTitle)) {
            logger.info { "Skipping Supamolly monthly programme poster row '$stamp' ($rawTitle)" }
            return null
        }

        val cleanedTitle = cleanEventTitle(rawTitle)

        val title = cleanedTitle.text
        val nightDjs = blocks.mapNotNull(::nightDj)
        val artists =
            buildArtists(blocks.filter { nightDj(it) == null }.mapNotNull { it.name }) +
                nightDjs.map { ScrapedArtist(name = it, role = ArtistRole.DJ) }

        return ScrapedEvent(
            title = title,
            description = blocks.mapNotNull { it.description }.joinToString("\n").takeIf { it.isNotBlank() },
            genre = parseGenre(blocks.mapNotNull { it.description }),
            // Artist-less nights are the venue's socials and film/quiz evenings, not gigs — see class KDoc.
            eventType = if (artists.isEmpty()) inferUnmarkedTitleType(title) else inferConcertVenueType(titleWithoutAfterParty(actNames, title)),
            eventDate = eventDate,
            // The `.uhr` cell is the displayed time; the id's trailing HHMM is the same value, used as fallback.
            startTime = parseTime(row.textAt("td.date .uhr")) ?: parseStampTime(stamp),
            imageUrl = parseImageUrl(row, baseUrl),
            sourceUrl = resolveUrl(baseUrl, "#$stamp"),
            sourceId = "${EventSource.SUPAMOLLY.sourceIdPrefix}$stamp",
            status = parseEventStatus(rawTitle),
            soldOut = cleanedTitle.soldOut,
            artists = artists
        )
    }

    /**
     * The known genres in the acts' notes, in billing order. The normalizer keeps an unknown short
     * token as a new genre, so only [isGenreLabel] ones pass, as for Badehaus's subtitle (#2127).
     */
    private fun parseGenre(notes: List<String>): String? =
        notes
            .flatMap { normalizeGenre(it) }
            .filter(::isGenreLabel)
            .distinct()
            .joinToString(", ")
            .ifEmpty { null }

    /**
     * One `div.even` block as act name and note. Both are read off a clone with the block's two
     * non-content children removed — `.progln` (a spacer carrying the reference URL in an `alt`)
     * and `.lin` (the visible copy) — so neither leaks into name or description. Reading `.tit`
     * rather than `.tit b` survives the HTML5 parser restructuring the `<b>` wrapping a nested `<div>`.
     */
    private fun parseActBlock(block: Element): ActBlock {
        val work = block.clone()
        work.select(".progln, .lin").remove()
        return ActBlock(name = work.textAt(".tit"), description = work.textAt(".beschr"))
    }

    /**
     * The DJ of a named night, as `DJ <name>`, when the block's note opens with a `Dj` glued to a capitalised name
     * ([NIGHT_DJ_NOTE]): `DjTerror Wave synth wave …` is `DJ Terror Wave`. The lower-case genre words after the name are dropped.
     */
    private fun nightDj(block: ActBlock): String? {
        if (block.name == null) return null
        return NIGHT_DJ_NOTE.find(block.description.orEmpty())?.let { "DJ ${it.groupValues[1]}" }
    }

    /**
     * The billed act names as artist entries, in billing order ([billedActs]), less the names that
     * are not a performer ([isNonArtistName]) or a programme note ([isProgrammeNote]). An act without
     * a role label is headliner when it is the first such survivor, support otherwise.
     */
    private fun buildArtists(actNames: List<String>): List<ScrapedArtist> {
        val acts =
            actNames
                .flatMap(::billedActs)
                .filter { it.name.isNotBlank() && !isNonArtistName(it.name) && !isProgrammeNote(it.name) }
                .distinctBy { it.name }
        val headliner = acts.firstOrNull { it.role == null }
        return acts.map { act ->
            ScrapedArtist(name = act.name, role = act.role ?: if (act === headliner) ArtistRole.HEADLINER else ArtistRole.SUPPORT)
        }
    }

    /**
     * One block's acts. The name loses a leading co-bill conjunction (`"& Support"` → `"Support"`, so
     * [isNonArtistName] sees the bare role label), a founding tagline ([FOUNDING_TAGLINE]), an origin ([ORIGIN_TAIL]),
     * a named night's lead-in ([NAMED_NIGHT_LEAD_IN]) and a trailing tour/live/format tail ([stripArtistSuffix]).
     * A [DJ_LIST_LABEL] block splits into `DJ` acts, also behind an after-show word ([AFTER_PARTY_DJ_LABEL]),
     * a [LIVE_LABEL] block bills one `LIVE` act, a [SUPPORT_LABEL] block one `SUPPORT` act and an [AFTER_PARTY_LEAD_IN]
     * block one `DJ` or `SUPPORT` act; any other block is one act without a role.
     */
    private fun billedActs(block: String): List<BilledAct> {
        val name =
            block
                .replaceFirst(LEADING_CONJUNCTION, "")
                .replace(FOUNDING_TAGLINE, "")
                .replace(ORIGIN_TAIL, "")
                .replaceFirst(NAMED_NIGHT_LEAD_IN, "")
                .trim()
        AFTER_PARTY_LEAD_IN.find(name)?.let { label ->
            val act = stripArtistSuffix(name.substring(label.range.last + 1))
            return listOf(BilledAct(act, if (DJ_NAME_PREFIX.containsMatchIn(act)) ArtistRole.DJ else ArtistRole.SUPPORT))
        }
        (AFTER_PARTY_DJ_LABEL.find(name) ?: DJ_LIST_LABEL.find(name))?.let { label ->
            val list = name.substring(label.range.last + 1)
            return (commaListActs(list) ?: splitDjList(list)).map { BilledAct(stripArtistSuffix(it.trim().replace(DJ_CREW, "")), ArtistRole.DJ) }
        }
        LIVE_LABEL.find(name)?.let { label ->
            return listOf(BilledAct(stripArtistSuffix(name.substring(label.range.last + 1)), ArtistRole.LIVE))
        }
        val support = SUPPORT_LABEL.find(name)
        val act = support?.let { name.substring(it.range.last + 1) } ?: stripArtistPrefix(name)
        return listOf(BilledAct(stripArtistSuffix(act), role = support?.let { ArtistRole.SUPPORT }))
    }

    /**
     * The flyer URL from the row's thumbnail. The markup links a `flyer/small/<stamp>.jpg`
     * thumbnail (~3 KB); the full-size poster is `flyer/<stamp>.jpg` — the image the row's
     * `index.php?programm=<stamp>` link serves — so the `small/` segment is dropped. A path without
     * that segment is kept as-is; a row without a flyer degrades to `null`.
     */
    private fun parseImageUrl(
        row: Element,
        baseUrl: String
    ): String? {
        val src =
            row
                .selectFirst(".flyer_small_frame img")
                ?.attr("src")
                ?.blankToNull() ?: return null
        return runCatching { resolveUrl(baseUrl, src).replace(FLYER_THUMBNAIL_SEGMENT, "/flyer/") }.getOrNull()
    }

    /** The `YYYYMMDD` date from a row's stamp id, or `null` when not a real calendar date. */
    private fun parseStampDate(stamp: String): LocalDate? = dateOrNull { LocalDate.parse(stamp.take(DATE_LENGTH), COMPACT_DATE) }

    /** The trailing `HHMM` time from a row's stamp id, or `null` when not a real time. */
    private fun parseStampTime(stamp: String): LocalTime? = dateOrNull { LocalTime.parse(stamp.drop(DATE_LENGTH), FOUR_DIGIT_CLOCK) }

    /**
     * True when an act name is a programme note: the café social's name ([CAFE_SOCIAL_PATTERN]), an
     * inline `HH:MM Uhr` schedule, a party's name ([PARTY_NIGHT_PATTERN]) or an evening's name ([EVENING_NAME_PATTERN]).
     * It keeps them out of the artist table.
     */
    private fun isProgrammeNote(name: String): Boolean =
        CAFE_SOCIAL_PATTERN.matches(name.trim()) ||
            SCHEDULE_NOTE_PATTERN.containsMatchIn(name) ||
            PARTY_NIGHT_PATTERN.containsMatchIn(name.trim()) ||
            EVENING_NAME_PATTERN.containsMatchIn(name.trim())

    /** One act of a block, with the role its label states, or `null` when the billing order decides. */
    private data class BilledAct(
        val name: String,
        val role: ArtistRole?
    )

    /** One billed `div.even` block: the act name and its note, either of which may be absent. */
    private data class ActBlock(
        val name: String?,
        val description: String?
    )

    companion object {
        /** A row id is a `YYYYMMDDHHMM` stamp — 12 digits, nothing else. */
        private val STAMP_PATTERN = Regex("""\d{12}""")

        /** A note opening with `Dj` glued to a name of capitalised words; `DJ antiauthoritarian …` is a style, not a name. */
        private val NIGHT_DJ_NOTE = Regex("""^Dj(\p{Lu}\S*(?:\s+\p{Lu}\S*)*)""")

        /** Digits of the stamp that carry the date; the remainder is the `HHmm` time. */
        private const val DATE_LENGTH = 8

        /** A band's founding tagline after its name: `Skarface est.1991 La France` bills Skarface. */
        private val FOUNDING_TAGLINE = Regex("""\s+est\.?\s*(?:19|20)\d{2}\b.*$""", RegexOption.IGNORE_CASE)

        /** An origin after the name: `St Mincer aus Prag`, `Gelbes Pep aus Düsseldorf`. The place is one capitalised word. */
        private val ORIGIN_TAIL = Regex("""(?<=\S)\s+aus\s+\p{Lu}[\p{L}-]+$""")

        /** A named night in front of its band. Named, because `mit` is also part of a band's name. */
        private val NAMED_NIGHT_LEAD_IN = Regex("""^Skanta Klaus\s+mit\s+""", RegexOption.IGNORE_CASE)

        /** A `Vorprogramm:` label, also as the venue's `Vorprogram:`. */
        private val SUPPORT_LABEL = Regex("""^vorprogramm?\s*:\s*""", RegexOption.IGNORE_CASE)

        /** A leading `&` / `+` co-bill conjunction on an act name ("& Support" → "Support"). */
        private val LEADING_CONJUNCTION = Regex("""^\s*[&+]\s*""")

        /**
         * The weekly café social as a whole act name, in either order and however "Kaffee" is spelt:
         * "Kuchen & Kaffee", "Kuchen & Kaffe", "Kaffee und Kuchen". Anchored, so a band name that
         * merely contains the words keeps its artist.
         */
        private val CAFE_SOCIAL_PATTERN =
            Regex("""(?:kuchen\s*(?:&|\+|und)\s*kaff?ee?|kaff?ee?\s*(?:&|\+|und)\s*kuchen)""", RegexOption.IGNORE_CASE)

        /**
         * A party's name: `Soliparty <beneficiary>`, `<crew> Soliparty`, or `<night>: <genre> Party`.
         * A bare trailing `Party` is not enough, because Bloc Party and The Birthday Party are bands.
         */
        private val PARTY_NIGHT_PATTERN =
            Regex("""^soli[- ]?party\b|soli-?party$|^[^:]+:.*\bparty$""", RegexOption.IGNORE_CASE)

        /** An evening's name that ends on a separate `Abend`: `Klavier Punk Abend`. */
        private val EVENING_NAME_PATTERN = Regex("""\sabend$""", RegexOption.IGNORE_CASE)

        /** A `Live:` label, also as the venue's `Lieve:` typo. The act it labels is billed `LIVE`. */
        private val LIVE_LABEL = Regex("""^(?:live|lieve)\s*:\s*""", RegexOption.IGNORE_CASE)

        /** A DJ's crew in a closing bracket: `Antamauna (Soullab)`. */
        private val DJ_CREW = Regex("""(?<=\S)\s*\([^()]+\)$""")

        /** A `DJ` before a single name, as the after-party act carries it. */
        private val DJ_NAME_PREFIX = Regex("""^dj\b""", RegexOption.IGNORE_CASE)

        /** A `Djs` / `DJ's` label in front of a list of DJs: `Djs Bain, Berry T, Kite & Domske`. */
        private val DJ_LIST_LABEL = Regex("""^dj'?s\b\s*:?\s*""", RegexOption.IGNORE_CASE)

        /** An inline `HH:MM Uhr` schedule in an act name — the signature of a programme note, not a performer. */
        private val SCHEDULE_NOTE_PATTERN = Regex("""\d{1,2}[:.]\d{2}\s*uhr""", RegexOption.IGNORE_CASE)

        /** The thumbnail path segment dropped to reach the full-size flyer (`flyer/small/x.jpg` → `flyer/x.jpg`). */
        private const val FLYER_THUMBNAIL_SEGMENT = "/flyer/small/"
    }
}

/** The title the type is read from: an after-party's block follows the concert, so its `DJs` or `Party` types nothing. */
private fun titleWithoutAfterParty(
    actNames: List<String>,
    title: String
): String {
    val mainActs = actNames.filterNot { AFTER_PARTY_LEAD_IN.containsMatchIn(it) || AFTER_PARTY_DJ_LABEL.containsMatchIn(it) }
    return if (mainActs.isEmpty() || mainActs.size == actNames.size) title else cleanEventTitle(mainActs.joinToString(", ")).text
}

/** An after-party lead-in before the act who plays it: `Danach Party mit DJ Spikey Mikey`, `Aftershow mit …`. */
private val AFTER_PARTY_LEAD_IN =
    Regex("""^(?:danach|anschließend|after(?:show)?)(?:[- ]?party)?\s+mit\s+""", RegexOption.IGNORE_CASE)

/** An after-show's DJ list: `Aftershow Djs Antamauna (Soullab) und Bass-T`. */
private val AFTER_PARTY_DJ_LABEL =
    Regex("""^after(?:[- ]?show)?(?:[- ]?party)?\s*:?\s+dj'?s\b\s*:?\s*""", RegexOption.IGNORE_CASE)

/** True when the row announces the month's printed programme: a whole [POSTER_TITLE] at any stamp, or a [PROGRAMME_POSTER_TITLE] at 23:59. */
private fun isProgrammePoster(
    stamp: String,
    title: String
): Boolean = POSTER_TITLE.matches(title.trim()) || (stamp.endsWith(POSTER_STAMP_TIME) && PROGRAMME_POSTER_TITLE.containsMatchIn(title))

/**
 * A title that opens with a German month name or with `Programm`, whatever follows: the net for a wording [POSTER_TITLE]
 * does not know yet. Only a poster together with [POSTER_STAMP_TIME], so a real night named after a month stays an event.
 */
private val PROGRAMME_POSTER_TITLE =
    Regex(
        """^(?:${GERMAN_MONTH_NAMES.joinToString("|") { it.replace("ä", "(?:ä|ae)") }}|programm|prog)\b""",
        RegexOption.IGNORE_CASE
    )

/** A German month name or its abbreviation: `Januar`, `Nov`, `Sept.`, `Maerz`. */
private const val MONTH_WORD = """(?:jan|feb|m(?:ä|ae)r|mrz|apr|mai|jun|jul|aug|sep|okt|nov|dez)\p{L}*\.?"""

/**
 * A whole title in one of the poster's wordings, the year optional: "Januar Programm 2027", "September Prog 2026",
 * "Programm Nov 2026", "Oktober Supamolly". Anchored, so a night whose name merely opens with a month stays an event.
 */
private val POSTER_TITLE =
    Regex("""^(?:$MONTH_WORD\s+(?:programm|prog\.?|supamolly)|(?:programm|prog\.?)\s+$MONTH_WORD)(?:\s+\d{4})?$""", RegexOption.IGNORE_CASE)

/** The `HHMM` tail of every poster row's stamp but one (#6839); no real event has started at 23:59. */
private const val POSTER_STAMP_TIME = "2359"

/**
 * `Kneipe offen heute`, `Bar opens 20:30` (event 21375): the bar is open and nobody plays, and EVENT_SCOPE.md leaves a bar's
 * opening hours out. No bare `open`, which a `Bar Open Jam` could name.
 */
private val BAR_OPENING = Regex("""^\s*(?:Kneipe|Bar)\s+(?:offen|opens|geöffnet)\b""", RegexOption.IGNORE_CASE)
