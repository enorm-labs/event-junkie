package de.norm.events.scraper.delphi

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.billsTradeFairOrConference
import de.norm.events.scraper.billsVarietyShow
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Pure HTML parser for the Theater im Delphi `/programm/` page — the whole upcoming programme
 * in one WordPress page, no pagination, no archive.
 *
 * A run of `h2.month` headings ("August 2026"), each followed by a `table.program_table` whose
 * every `<tr>` is **one performance**: the heading supplies month and year, the row the day,
 * clock, poster, genre labels, a teaser and a link to its production page (`?prod=<id>`), plus
 * its own ticket-shop link where the venue sells one. A production running several nights
 * repeats its row per date, so this parser emits one event per performance, not per production.
 *
 * Prices and the free-entry flag come from [parseDelphiEventRecords] — the page leaks a
 * `var_dump()` of each performance's database row into an HTML comment, the only place either
 * fact appears. Joined on `(production id, start time)` and strictly best-effort: everything
 * load-bearing is read from the rendered markup, so the day the venue fixes the leak these
 * events simply lose their prices.
 *
 * The venue's labels are **formats**, not musical genres — `Tanz`, `Theater`, `Dialog & Lesung`
 * — so they drive the event type. Only the three naming a genre ([MUSIC_GENRE_LABELS]) are also
 * stored as one. A row without a label is typed from its title and teaser ([unlabelledRowType]).
 *
 * A concert bills its line-up from its `p.stabText` credit line, where the row has one: the title there
 * is often the programme (`Kunstlieder aus Lateinamerika`), not the act (#2899). A comedy row bills the
 * performer its title names. Any other row bills nothing. Its title names a production (`Happy Jubilee –
 * Eine Tanzrevue`), not a performer, and its credit line names the company (#3327).
 *
 * @see DelphiProductionPageScraper for the per-production page (full description, bigger poster).
 * @see DelphiWebsiteImporter for the HTTP fetch orchestrator.
 */
class DelphiProgrammePageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every performance row on the programme page.
     *
     * @param baseUrl the URL the document was fetched from, for resolving production links.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val records = parseDelphiEventRecords(document)

        val events =
            document.select("h2.month").flatMap { heading ->
                val month = parseMonthHeading(heading.text())
                if (month == null) {
                    logger.warn { "Delphi month heading '${heading.text()}' is not a month, skipping its rows" }
                    emptyList()
                } else {
                    rowsUnder(heading).mapSkippingFailures(logger, "Delphi performance row") { row ->
                        parseRow(row, month, baseUrl, records)
                    }
                }
            }
        logger.info { "Found ${events.size} performance(s) on the Delphi programme page" }
        return events
    }

    /** The performance rows belonging to a month heading — the next table rendered after it. */
    private fun rowsUnder(heading: Element): List<Element> =
        generateSequence(heading.nextElementSibling()) { it.nextElementSibling() }
            .takeWhile { !it.hasClass(MONTH_HEADING_CLASS) }
            .firstOrNull { it.`is`("table.program_table") }
            ?.select("tr")
            .orEmpty()
            .toList()

    /**
     * Parses one performance row into a [ScrapedEvent], or `null` without a production or title.
     */
    private fun parseRow(
        row: Element,
        month: LocalDate,
        baseUrl: String,
        records: Map<String, DelphiEventRecord>
    ): ScrapedEvent? {
        val href = row.attrAt("h3.eventTitel a", "href") ?: return null
        val productionId = PRODUCTION_ID_PATTERN.find(href)?.groupValues?.get(1) ?: return null
        // The venue links its own `index.php?prod=…`, which redirects; store where it lands.
        val sourceUrl = resolveUrl(baseUrl, "?prod=$productionId")

        val cleanedTitle = row.textAt("h3.eventTitel")?.let { cleanEventTitle(it) }
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Delphi row for production '$productionId' has no title, skipping" }
            return null
        }
        if (billsTradeFairOrConference(title, null)) {
            logger.info { "Skipping Delphi conference '$title': out of scope" }
            return null
        }
        val day = row.textAt(".eventHeader h3 big")?.toIntOrNull() ?: return null
        val eventDate = runCatching { month.withDayOfMonth(day) }.getOrNull() ?: return null
        val startTime = parseTime(row.textAt(".eventHeader p")?.substringBefore(CLOCK_SUFFIX)?.trim())

        val labels = labelsOf(row)
        val teaser = row.textAt("p.teaserText")
        val eventType =
            if (labels.isEmpty()) {
                unlabelledRowType(title, teaser)
            } else {
                labels.firstNotNullOfOrNull { mapEventType(it, DELPHI_CATEGORY_SYNONYMS) }
            }
        // The record dump is keyed by the start time, so a row without a clock cannot be joined.
        val record = startTime?.let { records[delphiPerformanceKey(productionId, LocalDateTime.of(eventDate, it))] }

        return ScrapedEvent(
            title = title,
            description = teaser,
            eventType = eventType,
            eventDate = eventDate,
            startTime = startTime,
            imageUrl = row.imgSrcAt("img.listBild"),
            sourceUrl = sourceUrl,
            // Each row links its own shop (Reservix, Eventim, the act's own site); a free date renders a
            // `.kein-ticket-link` placeholder with no href.
            ticketUrl = row.hrefAt("a.ticket-link"),
            // A production repeats its slug across dates, so the clock is part of the identity: several
            // play a matinee and an evening on the same day.
            sourceId = "${EventSource.THEATER_IM_DELPHI.sourceIdPrefix}$productionId/$eventDate-${startTime ?: NO_CLOCK}",
            genre = labels.filter { it in MUSIC_GENRE_LABELS }.joinToString(", ").takeIf { it.isNotBlank() },
            pricePresale = record?.pricePresale,
            priceNote = record?.priceNote,
            free = record?.free == true,
            soldOut = cleanedTitle.soldOut,
            artists = actsOf(row, title, teaser, eventType)
        )
    }

    /** The acts a row bills: a concert's line-up, or the performer a comedy title names. */
    private fun actsOf(
        row: Element,
        title: String,
        teaser: String?,
        eventType: String?
    ): List<ScrapedArtist> =
        when (eventType) {
            EventType.CONCERT.name -> {
                creditedActs(row, teaser).ifEmpty {
                    if (isCandlelightProgramme(title) || isFilmConcert(teaser)) {
                        emptyList()
                    } else {
                        buildArtistsForEventType(delphiBilledTitle(title), subtitle = null, eventType = eventType) + guestActOf(title)
                    }
                }
            }

            // `Jordan Prince - Royal Highness Comedy Tour 2027` bills Jordan Prince (#5120).
            EventType.COMEDY.name -> {
                buildArtistsForEventType(title, subtitle = null, eventType = eventType, description = teaser)
            }

            else -> {
                emptyList()
            }
        }

    /**
     * The acts a row's `p.stabText` credit line bills, in order: `Ensemble Utak | Hannah Dienes-Williams`.
     * The line also credits the work's authors (`… | Johannes Brahms | F.W. Murnau`), so a name the
     * [teaser] credits as one ([isCreditedAuthor]) is left out.
     */
    private fun creditedActs(
        row: Element,
        teaser: String?
    ): List<ScrapedArtist> =
        row
            .textAt("p.stabText")
            ?.split('|')
            ?.map { it.collapseWhitespace() }
            ?.filter { it.isNotBlank() && !isNonArtistName(it) && !isCreditedAuthor(it, teaser) }
            ?.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
            .orEmpty()

    /**
     * The venue's category labels for a row, `<br>`-separated in a single cell ("Musiktheater",
     * "Musical & Show"). Read as the cell's text nodes, not by splitting markup: the `<br>`s
     * already separate them, and the labels carry HTML entities (`Musical &amp; Show`) that must
     * decode before matching a label table.
     */
    private fun labelsOf(row: Element): List<String> =
        row
            .selectFirst("span.hideOnMobile")
            ?.textNodes()
            ?.map { it.text().trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()

    /**
     * Parses a `"August 2026"` month heading into the first of that month, or `null` when it is
     * not one. German month names are read through their three-letter prefix, the abbreviation
     * the shared parser knows.
     */
    private fun parseMonthHeading(text: String): LocalDate? {
        val parts = text.trim().split(WHITESPACE)
        val month = parts.getOrNull(0)?.take(3)?.let { parseGermanMonthAbbreviation(it) }
        val year = parts.getOrNull(1)?.toIntOrNull()
        return if (month == null || year == null) {
            null
        } else {
            runCatching { LocalDate.of(year, month, 1) }.getOrNull()
        }
    }
}

/**
 * The format labels mapped onto the model's types. No dance or theatre type exists, so a
 * staged performance of either kind is a [EventType.SHOW] — the call the AEG venues make for
 * their ballet — and so are `Varieté`, `Revue` and `Performance`. `Dialog & Lesung` is a talk or
 * reading, and so is a `Talk`, as EVENT_SCOPE.md §2 types a panel (event 19945); `Comedy & Kabarett` is comedy; the
 * three music labels are concerts.
 */
private val DELPHI_CATEGORY_SYNONYMS =
    mapOf(
        "tanz" to EventType.SHOW.name,
        "theater" to EventType.SHOW.name,
        "musiktheater" to EventType.SHOW.name,
        "musical & show" to EventType.SHOW.name,
        "varieté" to EventType.SHOW.name,
        "revue" to EventType.SHOW.name,
        "performance" to EventType.SHOW.name,
        "dialog & lesung" to EventType.READING.name,
        "talk" to EventType.READING.name,
        "comedy & kabarett" to EventType.COMEDY.name,
        "kammermusik" to EventType.CONCERT.name,
        "klassik" to EventType.CONCERT.name,
        "elektronische musik" to EventType.CONCERT.name
    )

/**
 * The type of a row the venue left unlabelled, from the house's own words: [CONCERT_CUES], a variety or
 * drag title, [COMEDY_CUE], a music tour ([billsMusicTour]), then [MUSICAL_CUE]. A drag title goes before the comedy cue
 * because a drag night's text also names comedy. Not the whole shared title classifier: its party and
 * screening keywords are written for club and concert listings, not a theatre's.
 */
private fun unlabelledRowType(
    title: String,
    teaser: String?
): String {
    val haystack = listOfNotNull(title, teaser).joinToString(" ").lowercase()
    return when {
        CONCERT_CUES.any { it in haystack } -> EventType.CONCERT.name
        billsVarietyShow(title) || DRAG_TITLE.containsMatchIn(title) -> EventType.SHOW.name
        COMEDY_CUE.containsMatchIn(haystack) -> EventType.COMEDY.name
        billsMusicTour(haystack) -> EventType.CONCERT.name
        MUSICAL_CUE.containsMatchIn(haystack) -> EventType.SHOW.name
        else -> EventType.OTHER.name
    }
}

/** A tour playing songs or an album is a concert. A bare `Tournee` can be a theatre company's. */
private fun billsMusicTour(haystack: String): Boolean = "tournee" in haystack && ("songs" in haystack || "album" in haystack)

/** The house's words for a concert in an unlabelled row: `Solo-Konzert`, `Songwriterin`, `Folksongs`. */
private val CONCERT_CUES = listOf("konzert", "songwriter", "folk")

/** Matches lower-cased text. `Comedian Harmonists` is a vocal ensemble's name, and its tribute nights are concerts. */
private val COMEDY_CUE = Regex("""\bcomed(?:y|ian(?!\s+harmonists))""")

/** Matches lower-cased text: `Broadway-Musicals`, `das Musical`. Not `musikalisch` (event 20144). */
private val MUSICAL_CUE = Regex("""\bmusicals?\b""")

/** Anchored, because `Imagine Dragons` stands in a concert title (events 12694, 12695). */
private val DRAG_TITLE = Regex("""\bdrag(?:\b|queen|king|show)""", RegexOption.IGNORE_CASE)

/**
 * Whether [teaser] credits [name] as an author of the work, not a performer: `mit Musik von
 * Johannes Brahms`, `(1922, F.W. Murnau)`.
 */
private fun isCreditedAuthor(
    name: String,
    teaser: String?
): Boolean =
    teaser != null &&
        Regex(AUTHOR_CUE + Regex.escape(name) + "(?!\\p{L})", RegexOption.IGNORE_CASE).containsMatchIn(teaser)

/** What precedes an author's name in a teaser: `Musik von`, `by`, or the year in `(1922, F.W. Murnau)`. */
private const val AUTHOR_CUE = """(?:\bvon|\bby|\b\d{4},)\s+"""

/**
 * The labels naming a musical genre rather than a staging format. Only these become genre
 * tags; filing `Tanz` or `Theater` as a genre would put formats into a vocabulary of styles.
 */
private val MUSIC_GENRE_LABELS = setOf("Kammermusik", "Klassik", "Elektronische Musik")

/**
 * The part of [title] that bills an act: `"Delphis Orakel – Stroum"` is the house's bar series presenting
 * Stroum, and only Stroum is billed (#2072). A band's `– All Stars` line-up label goes too: the act is the band, and so
 * does the work after a spaced hyphen: `Patrick Wolf - Yulenite` (event 12693).
 */
internal fun delphiBilledTitle(title: String): String =
    title
        .replaceFirst(HOUSE_SERIES, "")
        .replaceFirst(ALL_STARS_LABEL, "")
        .replaceFirst(WORK_TAIL, "")
        .replaceFirst(GUEST_BRACKET, "")
        .replace(SATELLITES_TYPO) { if (it.value == it.value.uppercase()) "SATELLITES" else "Satellites" }
        .ifBlank { title }

/** The guest a title brackets behind the act: `Mark Eitzel (+ Our Man In The Field)` (event 12700). */
private fun guestActOf(title: String): List<ScrapedArtist> =
    GUEST_BRACKET
        .find(title)
        ?.groupValues
        ?.get(1)
        ?.trim()
        ?.takeUnless { isNonArtistName(it) }
        ?.let { listOf(ScrapedArtist(name = it, role = ArtistRole.SUPPORT)) }
        .orEmpty()

private val GUEST_BRACKET = Regex("""\s*\(\+\s*([^)]+)\)\s*$""")

/**
 * A touring string quartet plays other bands' songs: `Candlelight: Coldplay & Imagine Dragons | Rock-Hymnen`
 * (events 12694, 12695). The names in the title are not on stage, and the quartet goes unnamed.
 */
internal fun isCandlelightProgramme(title: String): Boolean = CANDLELIGHT.containsMatchIn(title)

private val CANDLELIGHT = Regex("""^\s*candlelight\b""", RegexOption.IGNORE_CASE)

/**
 * A film concert's title names the film: `100 Jahre Stan & Ollie` billed "Ollie" (#4795). Its players stand in the
 * credit line where the row has one, and the house's teaser is the only other place that calls the row one.
 */
private fun isFilmConcert(teaser: String?): Boolean = teaser != null && FILM_CONCERT.containsMatchIn(teaser)

private val FILM_CONCERT = Regex("""\bfilmkonzert""", RegexOption.IGNORE_CASE)

/** The hyphen is spaced, and only a hyphen: the house's en dash marks a series or a line-up label above. */
private val WORK_TAIL = Regex("""\s+-\s+.+$""")

/** The house misspells the Savoy Satellites in its titles; the band's own text on the production page does not. */
private val SATELLITES_TYPO = Regex("""\bSattelites\b""", RegexOption.IGNORE_CASE)

/** The formation a band brings, between its name and the guest: `SAVOY SATTELITES – All Stars feat. Emil Wahlgren`. */
private val ALL_STARS_LABEL = Regex("""\s+[–—-]\s*all[\s-]?stars\b""", RegexOption.IGNORE_CASE)

/**
 * The house's own series in front of the act it presents: `"Delphis Orakel – Stroum"`, and since December 2026
 * `"Delphis Orakel x Hedi Yatouji"` (#7146). The `x` needs a space on both sides.
 */
private val HOUSE_SERIES = Regex("""^\s*delphis\s+orakel\s*(?:[–—-]\s*|\s+x\s+)""", RegexOption.IGNORE_CASE)

/** The class marking a month heading, used to bound the search for its table. */
private const val MONTH_HEADING_CLASS = "month"

/** Captures the production id out of a `?prod=<id>` link. */
private val PRODUCTION_ID_PATTERN = Regex("""[?&]prod=(\d+)""")

/** The trailing `Uhr` the venue appends to its start time. */
private const val CLOCK_SUFFIX = "Uhr"

/** Stands in for the clock in a `sourceId` when no start time is announced. */
private const val NO_CLOCK = "tba"
