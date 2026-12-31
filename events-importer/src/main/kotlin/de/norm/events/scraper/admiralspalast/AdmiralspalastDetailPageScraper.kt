package de.norm.events.scraper.admiralspalast

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.CONJUNCTION_TAIL_MARKERS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FOUR_DIGIT_CLOCK
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.time.LocalDate

/**
 * Pure HTML parser for an Admiralspalast production page (`/veranstaltung/<slug>.html`).
 *
 * This is where the schedule lives. `#eventlist` renders one `.item` row **per performance**,
 * so a production playing four nights yields four events:
 *
 * ```html
 * <div class="item first even">
 * <div class="field date-time">
 * <span class="value eventdate evDay">25</span>
 * <span class="value eventdate evMJ">Jan 2027</span>
 * <span class="value eventdate evWdT">Mo, 19:30</span>
 * </div>
 * <div class="field eventname"><img src="assets/images/8/…"></div>
 * <div class="field city-venue"><span class="value eventname"><h2>ABBA Gold</h2></span>
 * <span class="value eventzusatz"><h4>verlegt vom 15.09.2026</h4></span></div>
 * <div class="field eventtix"><a href="https://www.eventim.de/…">Tickets</a></div>
 * </div>
 * ```
 *
 * The date is split across two spans with a German month abbreviation, so it is assembled; the weekday span carries the start time.
 *
 * [billedActs] reads the act from the title alone. Two show titles carry no cue and bill a wrong act:
 * `Kosmos & Orchester` (performers only in prose) and `Jahresausklang - Wo die Lerche singt` (#3150).
 *
 * The blurb keeps its bold and italic (#6023), as in `das **Crown Ballet®**`; the act reading takes [stripMarkupOrNull] of it.
 *
 * @see AdmiralspalastListingPageScraper for discovery and the genre categories.
 * @see AdmiralspalastWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.admiralspalast.theater/veranstaltung/abba-gold-the-concert-show-emotion.html">Example production</a>
 */
class AdmiralspalastDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every performance the production page lists.
     *
     * @param sourceUrl the production's URL: [ScrapedEvent.sourceUrl] and the slug half of each
     * [ScrapedEvent.sourceId].
     * @param category the category the venue files this production under, or `null` when it is on
     * no filter page. Drives [ScrapedEvent.eventType] only — see [parsePerformance] for why it is
     * not stored as the genre.
     */
    fun scrape(
        document: Document,
        sourceUrl: String,
        category: String?
    ): List<ScrapedEvent> {
        val slug = extractEventSlug(sourceUrl, PRODUCTION_PATH_PREFIX).removeSuffix(PAGE_SUFFIX)
        val rows = document.select("$EVENT_LIST .item")
        // The credit is the production's, printed once beside the description, so every night shares it (#1532).
        val promoters =
            listOfNotNull(
                document
                    .textAt(PROMOTER)
                    ?.replaceFirst(PROMOTER_LABEL, "")
                    ?.let(::promoterName)
                    ?.blankToNull()
            )
        // The blurb is the production's too (#4032). Not `.field.apzusatz` above it: that is the house's admission notice.
        val description = prose(document)
        val plainDescription = stripMarkupOrNull(description)

        return rows.mapSkippingFailures(logger, "an Admiralspalast performance on $sourceUrl") { row ->
            parsePerformance(row, sourceUrl, slug, category, promoters)?.let { event ->
                event.copy(
                    description = description,
                    artists =
                        actPerformingWork(event.title)
                            ?: billedActs(event.title, event.eventType ?: EventType.SHOW.name, plainDescription)
                )
            }
        }
    }

    /** The production's blurb with its bold and italic, a blank line between its block children; `null` when it has none. */
    internal fun prose(document: Document): String? =
        document
            .select("$DESCRIPTION > *")
            .mapNotNull { it.descriptionText(keepMarkup = true) }
            .joinToString("\n\n")
            .ifBlank { null }

    /**
     * Parses one `.item` performance row, or `null` without a title or usable date.
     *
     * The [category] drives [ScrapedEvent.eventType] and is deliberately **not** the genre. The
     * `eventkategorie` vocabulary names a staging format, not a musical style — `Konzert`, `Show`,
     * `Lesung`, `Podcast`, `Comedy`, `Tanz`, `Ballett`, `Diskussion`, `Kultur` — so filing it as
     * genre made 96 events read as genre-tagged while carrying no style ("Konzert" as the genre of
     * a concert) and pushed format labels into the genre-tag vocabulary. The category is already
     * the event *type*; the house publishes no genre, so none is stored.
     */
    private fun parsePerformance(
        row: Element,
        sourceUrl: String,
        slug: String,
        category: String?,
        promoters: List<String>
    ): ScrapedEvent? {
        val cleanedTitle = row.textAt(TITLE)?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        if (title == null) {
            logger.warn { "Performance row on $sourceUrl has no title, skipping" }
            return null
        }

        val eventDate = parsePerformanceDate(row)
        if (eventDate == null) {
            logger.warn { "Performance row '$title' on $sourceUrl has no parseable date, skipping" }
            return null
        }

        val note = row.textAt(RESCHEDULE_NOTE)
        // The house files a biopical under `Konzert`, and its title still names a staged show (#7818).
        val eventType =
            if (STAGED_FORMAT.containsMatchIn(title)) EventType.SHOW.name else mapEventType(category, GENRE_EVENT_TYPES) ?: EventType.SHOW.name

        val startTime = parseTime(row.textAt(WEEKDAY_AND_TIME)?.substringAfter(',')?.trim())

        return ScrapedEvent(
            title = title,
            subtitle = note,
            eventType = eventType,
            eventDate = eventDate,
            startTime = startTime,
            imageUrl = row.attrAt("img", "src")?.let { resolveUrl(siteRoot(sourceUrl), it) },
            ticketUrl = row.hrefAt("$TICKET_CELL a"),
            soldOut = row.textAt(TICKET_CELL)?.let { SOLD_OUT.containsMatchIn(it) } == true || cleanedTitle.soldOut,
            status = parseScheduleNote(note),
            sourceUrl = sourceUrl,
            // One production, many nights — and on a matinee day, two performances in one night's slot.
            // The date alone is no identity: this house plays *Mamma Mia* at 14:30 and 19:30 on the same
            // Saturday, each with its own ticket link, and both would arrive under one `sourceId`.
            // `event.source_id` is `UNIQUE`, so the second is dropped before the database
            // (EventUpsertService.deduplicateScrapedEvents) — the matinee never existed as far as the app
            // knew. Appending the start time makes each performance its own event; no colon so the id
            // reads as one token, matching the Uber and Heimathafen scrapers.
            sourceId =
                "${EventSource.ADMIRALSPALAST.sourceIdPrefix}$slug-$eventDate" +
                    startTime?.format(FOUR_DIGIT_CLOCK)?.let { "-$it" }.orEmpty(),
            promoters = promoters
        )
    }

    /**
     * The acts a production title bills. The subtitle is not a support-act source: it only ever
     * carries the reschedule note, which would be minted as a performer.
     *
     * A concert title bills its act before the dash, without the house's act tails, and a tribute
     * or score frame bills none but an ensemble named after it. A programme part that ends `mit der <ensemble>` bills only the
     * ensemble. An act part `<headliner> with <guest>` bills the guest as a guest. A ballet names its work before the
     * dash and bills only a company named after it: `Der Nussknacker - Imperial Ballet & Live Orchestra`. A work followed by
     * `– Performed by <act>` bills only the act ([actPerformingWork]). A musical or a biopical bills nobody: its head is the work.
     * These rules stay here and out of the shared lists, which other venues read (#3150).
     */
    private fun billedActs(
        title: String,
        eventType: String,
        description: String?
    ): List<ScrapedArtist> {
        if (SLAM.containsMatchIn(title) || STAGED_FORMAT.containsMatchIn(title)) return emptyList()
        if (BALLET_AFTER_WORK.containsMatchIn(title)) return balletCompany(title)
        val actTitle = if (eventType == EventType.READING.name) title.replaceFirst(READER, ": ") else title
        if (eventType != EventType.CONCERT.name) return buildArtistsForEventType(actTitle, subtitle = null, eventType = eventType, description = description)
        ensembleAfterMit(title)?.let { return listOf(it) }
        TRIBUTE_FRAME.find(title)?.let { frame -> return ensembleAfter(title.substring(frame.range.last + 1)) }
        // The shared builder still decides on the whole title whether it bills anyone: `Top Gun: Maverick – in Concert`.
        val asWritten = buildArtistsForEventType(title, subtitle = null, eventType = eventType)
        if (asWritten.isEmpty() || LEADING_FRAME.containsMatchIn(title)) return asWritten
        val act =
            title
                .split(PROGRAMME_DASH, limit = 2)
                .first()
                .replace(ACT_TAIL, "")
                .trim()
        return actWithGuest(act) ?: if (act == title) asWritten else buildArtistsForEventType(act, subtitle = null, eventType = eventType)
    }

    /**
     * The headliner and the guest of `Nick Cave with Colin Greenwood` (events 17268, 17269). The guest plays in the
     * headliner's set, so it is a guest, not a support (#5359). `with the Band` or `with Orchestra` names no act.
     */
    private fun actWithGuest(act: String): List<ScrapedArtist>? {
        val (headliner, guest) = WITH_GUEST.matchEntire(act)?.destructured ?: return null
        val firstWord = guest.substringBefore(' ').lowercase()
        if (firstWord in CONJUNCTION_TAIL_MARKERS || ENSEMBLE.containsMatchIn(guest)) return null
        return listOf(
            ScrapedArtist(name = headliner.trim(), role = ArtistRole.HEADLINER, titleDerived = true),
            ScrapedArtist(name = guest.trim(), role = ArtistRole.GUEST, titleDerived = true)
        )
    }

    /** The company a ballet's title names after its work, before any `&` or `mit`; `Ballett mit Orchester` names none. */
    private fun balletCompany(title: String): List<ScrapedArtist> =
        title
            .split(PROGRAMME_DASH)
            .drop(1)
            .map { it.substringBefore(" & ").substringBefore(" mit ").trim() }
            .filter { BALLET_COMPANY.matches(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }

    /**
     * The ensemble a concert's last programme part names after `mit der`, `mit dem` or `mit den`: `Deutschland von oben - Vivaldi:
     * Die Vier Jahreszeiten - Live Konzert mit der Philharmonie Leipzig` (event 13320). The part before the first dash is a film.
     */
    private fun ensembleAfterMit(title: String): ScrapedArtist? =
        ENSEMBLE_AFTER_MIT
            .find(title)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.takeIf { ENSEMBLE.containsMatchIn(it) }
            ?.let { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }

    /** The ensemble a tribute frame names after a closing `&`: `… to Billy Joel & St. Konrad Gospelchor Berlin`. */
    private fun ensembleAfter(rest: String): List<ScrapedArtist> =
        listOfNotNull(
            rest
                .substringAfterLast(" & ", missingDelimiterValue = "")
                .trim()
                .takeIf { ENSEMBLE.containsMatchIn(it) }
                ?.let { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }
        )

    /**
     * The site root a poster path is relative to. Contao writes every asset path relative
     * (`assets/images/8/…`) and declares a page-wide
     * `<base href="https://www.admiralspalast.theater/">` — but emits that tag **unterminated**,
     * so it cannot be trusted to survive parsing. Resolving against the root reproduces what the
     * tag intends; against the production URL it would yield `/veranstaltung/assets/…`, which 404s.
     */
    private fun siteRoot(url: String): String = URI(url).resolve("/").toString()

    /**
     * Assembles the performance date from the day and `MMM yyyy` spans rendered separately.
     */
    private fun parsePerformanceDate(row: Element): LocalDate? {
        val day = row.textAt(DAY)?.toIntOrNull()
        val monthAndYear = row.textAt(MONTH_AND_YEAR)?.split(WHITESPACE).orEmpty()
        val month = parseGermanMonthAbbreviation(monthAndYear.firstOrNull())
        val year = monthAndYear.getOrNull(1)?.toIntOrNull()
        if (day == null || month == null || year == null) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    /**
     * The reschedule note, whose two idioms mean opposite things. `verschoben auf <date>` sits on
     * the **original** date, which is postponed. `verlegt vom <date>` sits on the **replacement**
     * date, going ahead as printed — the shared [parseEventStatus] reads any "verlegt" as
     * `RELOCATED`, which would mark the one date that is definitely happening as moved. Everything
     * else is left to the shared vocabulary.
     */
    private fun parseScheduleNote(note: String?): String =
        when {
            note.isNullOrBlank() -> EventStatus.SCHEDULED.name
            MOVED_FROM.containsMatchIn(note) -> EventStatus.SCHEDULED.name
            else -> parseEventStatus(note)
        }

    private companion object {
        /** Contao renders every page with a `.html` suffix, which is not part of the identity. */
        const val PAGE_SUFFIX = ".html"

        /** The container holding one `.item` per performance. */
        const val EVENT_LIST = "#eventlist"

        const val DAY = ".evDay"
        const val MONTH_AND_YEAR = ".evMJ"
        const val WEEKDAY_AND_TIME = ".evWdT"
        const val TITLE = ".value.eventname"
        const val RESCHEDULE_NOTE = ".value.eventzusatz"
        const val TICKET_CELL = ".field.eventtix"

        /** The production's promoter, once per page: `Veranstalter: d2m berlin GmbH`. */
        const val PROMOTER = ".field.promap .value .text"

        /** The production's blurb, once per page; its block children are its paragraphs. */
        const val DESCRIPTION = ".field.description .value .text"

        /** The label in front of the promoter's name. */
        val PROMOTER_LABEL = Regex("""^\s*Veranstalter(?:\*in)?\s*:\s*""", RegexOption.IGNORE_CASE)

        /** A slam names a format, not a performer: `Comedy Champions Slam - Kiezpoeten Berlin`. */
        val SLAM = Regex("""\bslam\b""", RegexOption.IGNORE_CASE)

        /**
         * A staged format after the dash: `Rocket Man - Das Elton John Biopical`, `MAMMA MIA! - Das Original-Musical`.
         * A capitalised word after it makes it part of another noun: `Die größten Musical Hits aller Zeiten`.
         */
        val STAGED_FORMAT = Regex("""\s[-–—]\s.*\b(?:Musical|MUSICAL|Biopical|BIOPICAL)\b(?!\s+\p{Lu})""")

        /**
         * A tribute or score production: `The Sounds of Vangelis`, `The Magic of Hans Zimmer`, `A Tribute
         * Concert to Billy Joel`, `The Robbie Williams Show`, or a `- Das Konzert` / `- Ein Konzert` tail. A bare `A Tribute to
         * <X>` tail stays an act's, as in the shared suffix list: `THREE SIDES – A Tribute to Genesis`.
         */
        val TRIBUTE_FRAME =
            Regex(
                """\bthe\s+(?:sounds?|music|magic)\s+of\b|\btribute\s+(?:concert|show)\b|\bthe\s+(?:\S+\s+){1,3}?show\b""" +
                    """|\s[-–—]\s+(?:the|das|ein)\s+(?:concert|konzert)\s*$""",
                RegexOption.IGNORE_CASE
            )

        /** A word that names a performing group, so the name after a tribute frame's `&` is an act. */
        val ENSEMBLE = Regex("""chor\b|choir|orchest|ensemble|philharmon|\bband\b""", RegexOption.IGNORE_CASE)

        /** A programme part after a dash that ends `mit der <ensemble>`, with no dash after it. */
        val ENSEMBLE_AFTER_MIT = Regex("""\s[-–—]\s.*\bmit\s+(?:der|dem|den)\s+([^-–—]+)$""", RegexOption.IGNORE_CASE)

        /** The dash between the act and its programme: `Soweto Gospel Choir - JOY!`. */
        val PROGRAMME_DASH = Regex("""\s+[-–—]\s+""")

        /** `Ben Becker liest: <work>`: the reader opens the title (event 15250). */
        val READER = Regex("""\s+liest\s*:\s+""", RegexOption.IGNORE_CASE)

        /** A dash, then `Ballet` or `Ballett`: the title opens with the work, not the company. */
        val BALLET_AFTER_WORK = Regex("""\s[-–—]\s.*\bballett?\b""", RegexOption.IGNORE_CASE)

        /** `Imperial Ballet`, `International Festival Ballet`: capitalised words ending in the noun. */
        val BALLET_COMPANY = Regex("""(?:\p{Lu}[\p{L}.'-]*\s+)+Ballett?""")

        /** The house's act tails: `Helmut Lotti goes Classic`, `Alexander Eder Unplugged`, `Karat 50+1`. */
        val ACT_TAIL = Regex("""\s+(?:goes\s+classic|unplugged|\d+\+\d+)\s*$""", RegexOption.IGNORE_CASE)

        /** `<headliner> with <guest>`: the act part of a concert title. */
        val WITH_GUEST = Regex("""^(.+?)\s+with\s+(.+)$""", RegexOption.IGNORE_CASE)

        /** A frame whose acts follow the dash, which the shared builder already reads: `Celebrating Meat Loaf' - …`. */
        val LEADING_FRAME = Regex("""^celebrating\s""", RegexOption.IGNORE_CASE)

        /** What the ticket cell says instead of a link once a performance has sold out. */
        val SOLD_OUT = Regex("""\bausverkauft\b""", RegexOption.IGNORE_CASE)

        /** "verlegt vom <date>" — this row is the replacement date, not the abandoned one. */
        val MOVED_FROM = Regex("""\bverlegt\s+vom\b""", RegexOption.IGNORE_CASE)

        /**
         * The venue's categories mapped onto the model's types. A variety theatre, so anything staged
         * rather than played — musical, dance, magic, theatre — is a [SHOW][EventType.SHOW], comedy is
         * [COMEDY][EventType.COMEDY], and the music categories collapse onto [CONCERT][EventType.CONCERT]. `Kultur`, `Diskussion` and
         * `Podcast` are deliberately absent: they name a framing, not a form, and fall through to
         * the theatre default.
         */
        val GENRE_EVENT_TYPES: Map<String, String> =
            mapOf(
                "ausstellung" to EventType.EXHIBITION.name,
                "comedy" to EventType.COMEDY.name,
                "elektro" to EventType.CONCERT.name,
                "hardrock" to EventType.CONCERT.name,
                "jazz" to EventType.CONCERT.name,
                "klassik" to EventType.CONCERT.name,
                "konzert" to EventType.CONCERT.name,
                "lesung" to EventType.READING.name,
                "musical" to EventType.SHOW.name,
                "open air" to EventType.CONCERT.name,
                "party" to EventType.PARTY.name,
                "rock/pop" to EventType.CONCERT.name,
                "schlager" to EventType.CONCERT.name,
                "show" to EventType.SHOW.name,
                "tanz/ballett" to EventType.SHOW.name,
                "theater" to EventType.SHOW.name,
                "zaubershow" to EventType.SHOW.name
            )
    }
}

/** A work, then the act that plays it: `The Wall and The Dark Side of the Moon – Performed by Friends of Floyd` (#7592). */
private val PERFORMED_BY = Regex("""\s[-–—]\s+performed\s+by\s+(.+)$""", RegexOption.IGNORE_CASE)

/** The act a title names after `Performed by`, or `null` when the title names none. */
private fun actPerformingWork(title: String): List<ScrapedArtist>? =
    PERFORMED_BY.find(title)?.let { listOf(ScrapedArtist(name = it.groupValues[1].trim(), role = ArtistRole.HEADLINER, titleDerived = true)) }

/**
 * The company name of a credit that goes on with its address: `Culture Nation Nordic, <street> 12, 39232 Kalmar, Schweden`.
 * The cut is at the first comma, and only when a later part holds a house number or a postcode.
 */
private fun promoterName(credit: String): String {
    val parts = credit.split(',')
    return if (parts.drop(1).any { part -> part.any(Char::isDigit) }) parts.first().trim() else credit
}
