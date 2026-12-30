package de.norm.events.scraper.crackbellmer

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.B2B_SEPARATOR
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.dropPastEvents
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/**
 * Pure HTML parser for Crack Bellmer's Webflow programme listing.
 *
 * Every night is an `.event-item` in one Finsweet CMS list: a `data-date`, an `h:mm a` start
 * time, the title, a comma-separated genre line, a comma-separated lineup line, and a poster.
 * Its `/events/<slug>` page adds a prose blurb and its doors line, read by [CrackBellmerDetailPageScraper].
 *
 * 1. **`data-date` is the only place the year is written.** The calendar column renders
 * `Fri . 7 . 8 .`; the attribute carries the full `August 7, 2026` — and ADR-007 ranks a
 * `data-*` attribute above a class name anyway.
 * 2. **The list is the whole published programme, not a month.** The `previous-month`,
 * `this-month` and `next-month` tabs serve identical markup filtered client-side, so the
 * listing carries about a month of passed nights. Those are dropped here, before the detail
 * fetch, so no HTTP is wasted on events persistence would discard ([dropPastEvents]).
 * 3. **No event category.** The genre line ("Techno, House", but also "Drag Show", "Concert
 * meets Pub Quiz") is the only cue, so the type is read from the title and then the genre
 * with the shared keyword classifier, defaulting to `PARTY` — a dance bar of DJ nights, so a
 * cue-less night is one of those.
 * 4. **A poster-less night still renders an `<img>`**, pointing at Webflow's placeholder SVG
 * and flagged `w-dyn-bind-empty`; the same flag marks an empty genre or lineup paragraph.
 * 5. **A workshop is skipped** (EVENT_SCOPE.md §3.2), on its title alone. Its lineup field names the
 * panel's collectives, which would otherwise be billed as DJs.
 *
 * @see CRACK_BELLMER_LIMITATIONS for what the venue does not publish.
 * @see CrackBellmerWebsiteImporter for the HTTP fetch orchestrator.
 */
class CrackBellmerOverviewPageScraper(
    /** Clock for the past-event cutoff; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all event items from the programme document.
     *
     * @param sourceUrl the URL the document was fetched from, for the relative `/events/<slug>` links.
     * @return the upcoming [ScrapedEvent] instances (today onward) in listing order.
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val items = document.select("[role=list] .event-item")

        val events =
            items.parseListing(logger, "Crack Bellmer event item") { item ->
                parseItem(item, sourceUrl)
            }

        return events.dropPastEvents(clock) { dropped ->
            logger.info { "Dropped $dropped past event(s) from the Crack Bellmer listing" }
        }
    }

    /** Parses one `.event-item` into a [ScrapedEvent], or `null` when unusable or not an event. */
    private fun parseItem(
        item: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val href = item.attrAt("a[href*=/events/]", "href") ?: error("No event link found")
        val cleanedTitle = item.textAt("[fs-list-field=title]")?.let(::cleanEventTitle) ?: error("No title found")
        val title = cleanedTitle.text
        // Closed days and the bar's opening hours are programme entries that name no event.
        if (title.equals(CLOSED_MARKER, ignoreCase = true) || title.equals(BAR_OPENING, ignoreCase = true)) return null
        if (WORKSHOP_TITLE.containsMatchIn(title)) {
            logger.info { "Skipping Crack Bellmer workshop '$title': out of scope" }
            return null
        }

        val eventDate = parseDate(item)
        if (eventDate == null) {
            logger.warn { "No parseable date for Crack Bellmer event '$title', skipping" }
            return null
        }

        val genre = item.textAt("[fs-list-field=genre]")
        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            eventType = classifyEventType(title, genre),
            eventDate = eventDate,
            startTime = parseTime(item.textAt(".main-heading.is-time"), TIME_FORMATTER),
            imageUrl = item.imgSrcAt(".event-image-wrapper img:not(.w-dyn-bind-empty)"),
            sourceUrl = resolveUrl(sourceUrl, href),
            sourceId = "${EventSource.CRACK_BELLMER.sourceIdPrefix}${href.substringAfter(EVENT_PATH).trimEnd('/')}",
            genre = genre,
            artists = parseArtists(item.textAt("[fs-list-field=lineup]"))
        )
    }

    /** The item's `data-date` (`August 7, 2026`), the only rendering that carries the year. */
    private fun parseDate(item: Element): LocalDate? {
        val text = item.attr(DATE_ATTRIBUTE).takeIf { it.isNotBlank() } ?: return null
        return dateOrNull { LocalDate.parse(text.trim(), DATE_FORMATTER) }
    }

    /**
     * Types an event from its [title] and then its [genre], defaulting to `PARTY`.
     *
     * No category at all, so both go through the shared [inferUnmarkedTitleType] keyword
     * classifier — including the genre line, where this venue names a non-musical format
     * ("Concert meets Pub Quiz" → `QUIZ`) while the title stays a bare event name. The fallback
     * is `PARTY`, not [inferConcertVenueType][de.norm.events.scraper.inferConcertVenueType]'s
     * `CONCERT` or [inferUnmarkedTitleType]'s `OTHER`: a dance bar programming DJ nights, so a
     * night with no cue is one of those, not a gig and not an unknown.
     */
    private fun classifyEventType(
        title: String,
        genre: String?
    ): String {
        val fromTitle = inferUnmarkedTitleType(title)
        if (fromTitle != EventType.OTHER.name) return fromTitle
        val fromGenre = genre?.let(::inferUnmarkedTitleType)
        return fromGenre?.takeIf { it != EventType.OTHER.name } ?: EventType.PARTY.name
    }

    /**
     * The night's acts from its lineup line.
     *
     * A flat, comma-separated billing, so the shared [splitSupportActs] applies — after two venue
     * spellings are normalised: `w/` introduces the acts a host plays with ("hosted by Nicole M
     * Pikole w/ KumKween & Slaxy Lexy"), and `b2b` joins two DJs into one slot; both open a new act.
     * A bullet list flattened onto the line (`Souphlé- jännis- Leevey`, #7700) is cut at each [LINEUP_BULLET], and [LEADING_BULLET] is stripped from each act.
     *
     * Roles come from the venue's annotations, the only distinction it draws: `(live)` / trailing
     * `LIVE` marks a band, `hosted by …` / `(Host)` whoever fronts the night — both `HEADLINER`.
     * Everything else is a `DJ` booking, the closest the three-value role model has to a flat
     * club billing.
     *
     * An act marked `(TBA)` is a placeholder for acts to come, and is dropped. The DJs of one `b2b` slot that stay are marked
     * [ScrapedArtist.b2bWithPrevious] (#5745).
     *
     * An act billed twice would produce two `event_artist` rows for one (event, artist) pair and
     * hit the unique constraint, failing the whole import, so the first billing wins.
     */
    private fun parseArtists(lineup: String?): List<ScrapedArtist> {
        if (lineup == null) return emptyList()
        return splitSupportActs(lineup.replace(LINEUP_BULLET, ", ").replace(WITH_SEPARATOR, ", "))
            .flatMap { slot ->
                slot
                    .split(B2B_SEPARATOR)
                    .map { it.trim().replace(LEADING_BULLET, "") }
                    .filter { it.isNotBlank() && !TO_BE_ANNOUNCED.containsMatchIn(it) }
                    .map { act -> ScrapedArtist(name = cleanActName(act), role = roleOf(act)) }
                    .filter { it.name.isNotBlank() && !isNonArtistName(it.name) && !isProgrammeFiller(it.name) }
                    .mapIndexed { index, act -> act.copy(b2bWithPrevious = index > 0) }
            }.distinctBy { it.name.lowercase() }
    }

    /** Strips the host label and the shared act suffixes (`(live)`, tour tails) from an act name. */
    private fun cleanActName(act: String): String =
        stripArtistSuffix(
            act
                .replaceFirst(HOST_LABEL, "")
                .replace(HOST_ANNOTATION, "")
                .trim()
        )

    /** `HEADLINER` for the host, `LIVE` for an act marked live, `DJ` for the rest of the billing. */
    private fun roleOf(act: String): ArtistRole =
        when {
            HOST_LABEL.containsMatchIn(act) || HOST_ANNOTATION.containsMatchIn(act) -> ArtistRole.HEADLINER
            LIVE_MARKER.containsMatchIn(act) -> ArtistRole.LIVE
            else -> ArtistRole.DJ
        }

    /** True when an act name is really one of the venue's lineup fillers — see [PROGRAMME_FILLER]. */
    private fun isProgrammeFiller(name: String): Boolean = PROGRAMME_FILLER.matches(name.collapseWhitespace())

    private companion object {
        /** The item attribute holding the full date; the rendered calendar column omits the year. */
        const val DATE_ATTRIBUTE = "data-date"

        /** The detail-page path prefix the Webflow slug follows. */
        const val EVENT_PATH = "/events/"

        /** The title the venue gives a closed day, a programme entry but not an event. */
        const val CLOSED_MARKER = "CLOSED"

        /**
         * The title of the bar's 19:00 opening, listed on most Thursdays to Saturdays with no genre and no
         * lineup: opening hours, not programme (EVENT_SCOPE.md §5).
         */
        const val BAR_OPENING = "BELLMER BAR"

        /** A title that names a workshop, a format the visitor takes part in (EVENT_SCOPE.md §3.2). */
        val WORKSHOP_TITLE = Regex("""\bworkshops?\b""", RegexOption.IGNORE_CASE)

        /** The `data-date` rendering, e.g. `August 7, 2026`. */
        val DATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("MMMM d, yyyy")
                .toFormatter(Locale.ENGLISH)

        /** The start-time rendering, e.g. `10:00 pm` — lowercase meridiem, hence case-insensitive. */
        val TIME_FORMATTER: DateTimeFormatter =
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("h:mm a")
                .toFormatter(Locale.ENGLISH)

        /** `Mit Dir Allstars (TBA)`: a crew whose acts the venue has not named yet, so nobody is billed. */
        val TO_BE_ANNOUNCED = Regex("""\(\s*tba\s*\)\s*$""", RegexOption.IGNORE_CASE)

        /**
         * A list bullet between two acts: a `-` or `–` glued to the act before it and followed by a space or the end, or a `•`
         * with any padding. `Jean-Luc` keeps its hyphen, because no space follows it.
         */
        val LINEUP_BULLET = Regex("""(?<=\S)[-–](?:\s+|$)|\s*•\s*""")

        /** The bullet that opens the first act, or an act after an empty bullet (`Souphlé- - jännis`). */
        val LEADING_BULLET = Regex("""^[-–•]\s*""")

        /** The `w/` ("with") marker introducing the acts a host plays with — an act boundary. */
        val WITH_SEPARATOR = Regex("""\s+w/\s*""", RegexOption.IGNORE_CASE)

        /** The "hosted by …" lineup lead-in — a role, not part of the name. */
        val HOST_LABEL = Regex("""^hosted\s+by\s+""", RegexOption.IGNORE_CASE)

        /** The trailing `(Host)` annotation on the act fronting a drag night. */
        val HOST_ANNOTATION = Regex("""\s*\(\s*host\s*\)\s*$""", RegexOption.IGNORE_CASE)

        /** The live-act marker, written `(Live)` or as a trailing shouted `LIVE`. */
        val LIVE_MARKER = Regex("""\(\s*live\s*\)\s*$|\blive\s*$""", RegexOption.IGNORE_CASE)

        /**
         * What the venue writes in the lineup field with no billing to state: activities rather than
         * performers ("Ping Pong, Music And Hangout" for the open-decks nights), an open slot ("open
         * decks slot"), a lineup withheld ("Secret Line-Up", "Spontaneous :)", misspelt "Spntaneous :)"), or the `more`
         * a `… & more` billing leaves once the `&` is split off. The shared [isNonArtistName] denylist covers only the
         * bare `TBA`/`more tba` tokens the venue also uses, and keeps a bare `More`, a band elsewhere.
         *
         * Fully anchored on the whitespace-collapsed value, so a real act whose name merely contains
         * one of these words is untouched. Curated and reactive, like every such list in the
         * scrapers: entries are added as the venue's phrasings surface.
         */
        val PROGRAMME_FILLER =
            Regex(
                """secret\s+$LINE_UP_WORD|$LINE_UP_WORD|spo?ntaneous\b.*|open\s+decks(\s+slot)?|ping\s+pong|music|hangouts?|(?:(?:and|&)\s+)?more""",
                RegexOption.IGNORE_CASE
            )
    }
}
