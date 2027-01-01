package de.norm.events.scraper.madameclaude

import com.fasterxml.jackson.annotation.JsonProperty
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.SCRAPER_JSON_SNAKE_CASE
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WpRestPage
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.collapseBlankLines
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.endsAsSentence
import de.norm.events.scraper.hasLiveMark
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isScreeningTitle
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.splitBackToBack
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stripArtistSuffix
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for Madame Claude's event data from its WordPress REST API (`/wp-json/wp/v2/event`),
 * the venue's `event` custom-post-type endpoint.
 *
 * WordPress with an Advanced Custom Fields (ACF) `event` post type whose REST API exposes every
 * event as clean JSON — the most stable source possible (ADR-007 §"Selector Strategy" priority 1).
 * This replaced a two-page HTML scrape (events grid plus per-event detail pages): one API
 * request yields date, doors time, type, entrance fee, ticket link, genre, description and the
 * featured image (via `_embed`). [MadameClaudeWebsiteImporter] fetches the body; this class
 * parses it.
 *
 * Each entry carries the post `date` (the event's date **and** start time — stored identically
 * to `acf.event_date`), `title.rendered`, `slug`, a canonical `link`, an embedded
 * `wp:featuredmedia[0].source_url`, and an `acf` object with `event_type`, `event_doors_time`,
 * `event_entrance_fee`, `event_tickets_url`, `event_music_genre`, `event_card_subtitle`,
 * `event_description` and `event_status`. Participant fields are always empty, so artists come
 * from the title (as the old HTML scraper did). **No network I/O** — operates on the raw JSON
 * string (Jsoup only to unescape/flatten HTML in text fields), so it tests against a saved
 * API snapshot.
 *
 * The description stays plain on purpose (#6023): its headings and bold are layout, each act's name set as a heading
 * above its bio (`## Peter Cusack`) and a genre line. [withProfileLinks] reads the acts' links from the markup.
 *
 * @see MadameClaudeWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://madameclaude.de/events/">Madame Claude Events</a>
 */
class MadameClaudeApiScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every event from the WP REST API listing response [json].
     *
     * @param json the raw JSON body of the `/wp-json/wp/v2/event` response (a JSON array).
     * @return one [ScrapedEvent] per listed event; empty if absent, unparseable or not an array.
     */
    fun scrape(json: String): List<ScrapedEvent> = scrapePage(json).events

    /** [scrape], with the response's post count, which tells the page walk whether another page follows. */
    fun scrapePage(json: String): MadameClaudePage {
        val root = parseRoot(json) ?: return MadameClaudePage(emptyList(), postCount = 0)

        val events =
            root.parseListing(logger, "Madame Claude event") { node ->
                parseEvent(SCRAPER_JSON_SNAKE_CASE.treeToValue(node, MadameClaudeEventNode::class.java))
            }
        return MadameClaudePage(events, postCount = root.size())
    }

    /** The response body as a JSON array, or null if unparseable or not an array. */
    private fun parseRoot(json: String): JsonNode? {
        val root = SCRAPER_JSON_SNAKE_CASE.readTreeOrNull(json, logger) { "Failed to parse Madame Claude WP REST API response" } ?: return null
        if (!root.isArray) {
            logger.warn { "Madame Claude WP REST API response is not a JSON array" }
            return null
        }
        return root
    }

    private fun parseEvent(node: MadameClaudeEventNode): ScrapedEvent? {
        val acf = node.acf

        val slug = node.slug.blankToNull() ?: node.id?.toString()
        if (slug == null) {
            logger.warn { "Madame Claude event has no slug or id, skipping" }
            return null
        }

        val cleanedTitle =
            node.title
                ?.rendered
                .blankToNull()
                ?.let(::decodeHtmlEntities)
                // The editor leaves a stray double space in some titles ("Adventurous Juan  (DJ-Set)"); the
                // shared cleanup collapses whitespace runs and strips the trailing notes every other scraper
                // routes its title through.
                ?.let(::cleanEventTitle)
        val title = cleanedTitle?.text.blankToNull()
        if (title == null) {
            logger.warn { "Madame Claude event '$slug' has no title, skipping" }
            return null
        }

        val postDate = node.date.blankToNull()
        val eventDate = parseEventDate(postDate, acf?.eventDate.blankToNull())
        if (eventDate == null) {
            logger.warn { "Madame Claude event '$slug' has no parseable date, skipping" }
            return null
        }

        val subtitle = acf?.eventCardSubtitle.blankToNull()
        val eventType =
            if (subtitle != null &&
                TALK_SUBTITLE.containsMatchIn(subtitle)
            ) {
                EventType.READING.name
            } else {
                inferEventType(acf?.eventType.blankToNull(), title)
            }

        // Post date carries the start time; a 00:00 value is the CMS's "unset" sentinel, not midnight.
        val startTime = parseClockPrefix(postDate?.substringAfter('T', "")).takeIf { it != LocalTime.MIDNIGHT }
        val doorsTime = parseClockPrefix(acf?.eventDoorsTime.blankToNull())

        val description = htmlToText(acf?.eventDescription)
        val entranceFee = acf?.eventEntranceFee.blankToNull()
        val free = detectFree(priceNote = entranceFee, title = title)

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle?.soldOut == true,
            subtitle = subtitle,
            description = description,
            eventType = eventType,
            eventDate = eventDate,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl = node.embeddedImageUrl(),
            sourceUrl = node.link.blankToNull() ?: "https://madameclaude.de/event/$slug/",
            sourceId = "${EventSource.MADAME_CLAUDE.sourceIdPrefix}$slug",
            ticketUrl = acf?.eventTicketsUrl.blankToNull()?.takeIf { it.startsWith("http") },
            genre = acf?.eventMusicGenre.blankToNull(),
            pricePresale = parsePriceValue(acf?.eventPrice.blankToNull()),
            // ACF exposes no box-office price; entrance fee is a human label kept as a note.
            priceNote = if (free) null else entranceFee,
            free = free,
            status = mapStatus(acf?.eventStatus.blankToNull()),
            artists = withProfileLinks(buildArtists(title, eventType, description), acf?.eventDescription)
        )
    }

    /**
     * Types the event from the ACF `event_type` label (the authoritative CMS value), falling back
     * to a title-based screening net when the label is unknown — a "SCREENING" title ("SHORTIES
     * FILMS SCREENING #28") should not fall to `OTHER`. `null` when nothing matches so the
     * persistence boundary applies the `OTHER` default.
     */
    private fun inferEventType(
        typeLabel: String?,
        title: String
    ): String? = mapEventType(typeLabel, MADAME_CLAUDE_TYPE_SYNONYMS) ?: if (isScreeningTitle(title)) EventType.SCREENING.name else null

    /**
     * The lineup from the title, keyed off the authoritative [eventType]:
     * - **Concerts** — co-billed acts (`A + B + C`) split into headliners via [headlinersFromTitle]
     * with `splitOnSlash = false` (the venue uses `/` *inside* a single act name — `Morimoto / Wong
     * duo` — so co-bills are delimited only by `+`). The act that closes the night is marked
     * "(DJ-Set)" or named `DJ …`; its marker is stripped and it is billed `DJ` ([concertArtists]).
     * - **Parties** — a "(DJ-Set)" night names its DJs in the title ([djSetArtistsFromTitle], role `DJ`);
     * a party titled as an event ("FLIP-FLAP – Christmas Special") names them under a heading in the
     * description ([partyArtistsFromDescription]), or mints none ("Summer Break Send-Off").
     * - **Everything else** (quiz, screening, festival, a talk) — the title names an event, no artists.
     *
     * A `<SERIES>: ` lead-in before a co-bill (`MUSIK SCOUT: Stirling Trig + Tontom`, event 14977) names the night, not an act,
     * so [withoutSeriesLeadIn] cuts it first.
     */
    private fun buildArtists(
        title: String,
        eventType: String?,
        description: String?
    ): List<ScrapedArtist> {
        val billing = withoutSeriesLeadIn(title)
        return when (eventType) {
            EventType.CONCERT.name -> concertArtists(billing)
            EventType.PARTY.name -> if (isDjSetTitle(billing)) djSetArtistsFromTitle(billing) else partyArtistsFromDescription(description)
            else -> emptyList()
        }
    }

    /**
     * Maps the ACF `event_status` to a domain [EventStatus] name.
     * Every current event is `Scheduled`; cancelled/postponed/relocated codes are mapped
     * defensively so a future status surfaces rather than passing as scheduled.
     */
    private fun mapStatus(code: String?): String =
        when (val normalized = code?.trim()?.lowercase()) {
            null, "", "scheduled" -> {
                "SCHEDULED"
            }

            else -> {
                parseEventStatus(normalized).also {
                    if (it == EventStatus.SCHEDULED.name) logger.warn { "Unknown Madame Claude status '$normalized', defaulting to SCHEDULED" }
                }
            }
        }

    /** The embedded featured-media URL (`_embedded.wp:featuredmedia[0].source_url`), or null. */
    private fun MadameClaudeEventNode.embeddedImageUrl(): String? =
        embedded
            ?.featuredMedia
            ?.firstOrNull()
            ?.sourceUrl
            .blankToNull()
            ?.takeIf { it.startsWith("http") }

    /**
     * The event date from the post `date` (ISO `yyyy-MM-dd'T'HH:mm:ss`), else the ACF `event_date`
     * (space-separated `yyyy-MM-dd HH:mm:ss`). Both encode the same day.
     */
    private fun parseEventDate(
        postDate: String?,
        acfDate: String?
    ): LocalDate? =
        postDate?.let { parseIsoDate(it) }
            ?: acfDate?.substringBefore(' ')?.let { parseIsoDate(it) }

    /**
     * Flattens a WordPress HTML blob (`event_description`) to plain text: Jsoup strips tags while
     * the source's line breaks stay, `&nbsp;` becomes a space, lines are trimmed, blank-line runs
     * collapse. Null when absent or empty. Not [htmlParagraphText], which reads every `</p>` as a blank line where the
     * editor's own line breaks give one (`DJ-Set / Berlin\nDisco, Italo` becomes two paragraphs).
     */
    private fun htmlToText(html: String?): String? {
        if (html.isNullOrBlank()) return null
        return Jsoup
            .parseBodyFragment(html)
            .wholeText()
            .replace('\u00A0', ' ') // normalise &nbsp; to a regular space
            .lines()
            .joinToString("\n") { it.trim() }
            .collapseBlankLines()
            .blankToNull()
    }

    private companion object {
        /**
         * A card subtitle that names a talk, which the venue files under `Live`: `Live Interview` (event 22266). It is a
         * `READING` (EVENT_SCOPE.md §2), and its title names the series and the guest, not an act.
         */
        val TALK_SUBTITLE = Regex("""\b(?:interview|talk|conversation|panel)\b""", RegexOption.IGNORE_CASE)

        /**
         * ACF `event_type` labels mapped to [EventType]. `Live` and `Open Mic` are live-music formats
         * (→ `CONCERT`); `DJ`, `Party` and `Karaoke` are club nights (→ `PARTY`); `Film Night` is a `SCREENING`.
         */
        val MADAME_CLAUDE_TYPE_SYNONYMS: Map<String, String> =
            mapOf(
                "concert" to EventType.CONCERT.name,
                "live" to EventType.CONCERT.name,
                "open mic" to EventType.CONCERT.name,
                "music quiz" to EventType.QUIZ.name,
                "dj" to EventType.PARTY.name,
                "party" to EventType.PARTY.name,
                "karaoke" to EventType.PARTY.name,
                "film night" to EventType.SCREENING.name,
                "festival" to EventType.FESTIVAL.name
            )
    }
}

/**
 * One event in the WP REST API listing, mapped by Jackson. Only the fields the venue populates
 * are declared; `SNAKE_CASE` maps `event_doors_time`, `event_card_subtitle` etc. onto these
 * camelCase properties, unknown keys are ignored. Date **and** start time live in the
 * top-level [date]; the ACF block carries the rest. Every field is nullable/defaulted so a
 * partial or evolving payload deserializes and is validated in
 * [MadameClaudeApiScraper.parseEvent] instead.
 */
private data class MadameClaudeEventNode(
    val id: Long? = null,
    val slug: String? = null,
    val date: String? = null,
    val link: String? = null,
    val title: MadameClaudeTitle? = null,
    val acf: MadameClaudeAcf? = null,
    // WordPress's `_embedded` key (leading underscore) is not derivable from the naming strategy.
    @param:JsonProperty("_embedded") val embedded: MadameClaudeEmbedded? = null
)

/** The WordPress `title` object; only its HTML-`rendered` form is used. */
private data class MadameClaudeTitle(
    val rendered: String? = null
)

/** The Advanced Custom Fields (`acf`) block carrying every non-core event attribute. */
private data class MadameClaudeAcf(
    val eventDate: String? = null,
    val eventDoorsTime: String? = null,
    val eventStatus: String? = null,
    val eventType: String? = null,
    val eventEntranceFee: String? = null,
    val eventPrice: String? = null,
    val eventTicketsUrl: String? = null,
    val eventMusicGenre: String? = null,
    val eventCardSubtitle: String? = null,
    val eventDescription: String? = null
)

/** The `_embedded` expansion block; only the featured-media list is used. */
private data class MadameClaudeEmbedded(
    // The `wp:featuredmedia` key carries a colon the naming strategy cannot derive.
    @param:JsonProperty("wp:featuredmedia") val featuredMedia: List<MadameClaudeMedia>? = null
)

/** A single embedded media item; only its absolute [sourceUrl] is used. */
private data class MadameClaudeMedia(
    val sourceUrl: String? = null
)

/** The "(DJ-Set)" / "(DJ Set)" marker appended to a DJ-night title. */
private val DJ_SET_TITLE_MARKER = Regex("""\(\s*dj[\s-]?set\s*\)""", RegexOption.IGNORE_CASE)

/** A `"<series>: "` lead-in: no colon or `+` inside it, so a colon later in the title is never the cut. */
private val SERIES_LEAD_IN = Regex("""^[^:+]{2,40}:\s+""")

/**
 * [title] without its [SERIES_LEAD_IN] when a `+` co-bill follows it. A colon before a single act stays
 * (`Artist: Album Release`), because there the part before the colon can be the act.
 */
internal fun withoutSeriesLeadIn(title: String): String {
    val rest = title.replaceFirst(SERIES_LEAD_IN, "")
    return if (rest != title && DJ_ACT_SEPARATOR.containsMatchIn(rest)) rest else title
}

/** "+" separator between co-billed DJs (a "/" belongs to a single duo name). */
private val DJ_ACT_SEPARATOR = Regex("""\s*\+\s*""")

/** A `DJ ` prefix on one act of a concert bill: `DJ Troy Mytea`. */
private val DJ_PREFIX = Regex("""^\s*dj\s""", RegexOption.IGNORE_CASE)

/** The format word after a pair the venue writes with a slash: `Morimoto / Wong duo` is the duo `Morimoto / Wong`. */
private val PAIR_FORMAT_TAIL = Regex("""(?<=/\s?\S{1,40})\s+(?:duo|trio)$""", RegexOption.IGNORE_CASE)

/**
 * The format a live night is billed under after the act's name: `343 Labs Live Electronic Showcase` (#3753).
 * The bare `Live Electronic Showcase` is the house night and names no act.
 */
private val SHOWCASE_FORMAT_TAIL = Regex("""(?:^|\s+)(?:live\s+(?:electronic|music)\s+)?showcase$""", RegexOption.IGNORE_CASE)

/**
 * The acts of a concert [title] as headliners, except an act whose `+` segment carries the
 * "(DJ-Set)" marker or a `DJ ` prefix: that one plays the records after the bands, so it is `DJ`.
 * A [SHOWCASE_FORMAT_TAIL] is cut from each name, and a name that was only the format is dropped.
 */
internal fun concertArtists(title: String): List<ScrapedArtist> {
    val djSegments =
        title
            .split(DJ_ACT_SEPARATOR)
            .filter { DJ_SET_TITLE_MARKER.containsMatchIn(it) || DJ_PREFIX.containsMatchIn(it) }
            .map { stripArtistSuffix(it.trim()).lowercase() }
            .flatMap { listOf(it, it.replaceFirst(DJ_PREFIX, "")) }
            .toSet()
    return headlinersFromTitle(title, splitOnSlash = false)
        .map { artist ->
            val billed = if (artist.name.lowercase() in djSegments) artist.copy(role = ArtistRole.DJ) else artist
            billed.copy(
                name =
                    billed.name
                        .replace(SHOWCASE_FORMAT_TAIL, "")
                        .replace(PAIR_FORMAT_TAIL, "")
                        .trim()
            )
        }.filterNot { it.name.isBlank() }
}

/**
 * Whether [title] carries the "(DJ-Set)" marker — a party whose lineup comes from the title
 * (the DJ names) rather than a title that is an event name with no performers.
 */
private fun isDjSetTitle(title: String): Boolean = DJ_SET_TITLE_MARKER.containsMatchIn(title)

/**
 * The DJ lineup from a "(DJ-Set)" [title]. Co-DJs are billed with `+` and `/` sits **inside**
 * a single act name (`Morimoto / Wong duo`), so the suffix is stripped, acts split on `+` then
 * on guarded `&`/`and`/`und` ([splitSegmentOnConjunctions]) — never `/` — per-act tour/format
 * suffixes stripped, non-artists (placeholders, `Open Mic L. J. Fox`, `DJ-Set / Berlin`)
 * dropped. All role `DJ`, in billing order.
 */
internal fun djSetArtistsFromTitle(title: String): List<ScrapedArtist> =
    stripArtistSuffix(title)
        .split(DJ_ACT_SEPARATOR)
        .flatMap { splitSegmentOnConjunctions(it) }
        .map { stripArtistSuffix(it.trim()) }
        .filterNot { it.isBlank() || isNonArtistName(it) }
        .distinct()
        .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }

/**
 * A heading that opens a party's DJ list: `Here's the lineup:`, `DJs sets from:`, or a floor such as `Main Room (house)`
 * or `Concert Room (electronic, melodic house)` (event 16916).
 */
private val LINEUP_HEADING =
    Regex(
        """^(?:(?:here['’]?s\s+the\s+)?$LINE_UP_WORD|djs?(?:\s+sets?)?(?:\s+from)?|[\p{L}-]+(?:\s+[\p{L}-]+)?\s+room(?:\s*\([^)]*\))?)\s*:?$""",
        RegexOption.IGNORE_CASE
    )

/** A line that closes a DJ list: a link, or the photo credit under a floor's picture. */
private val LIST_END = Regex("""^(?:https?://|photo\s+by\b)""", RegexOption.IGNORE_CASE)

/** The set time before an act (`20:00 Folgewert (live)`) and the `Then` that opens the next line (`Then La Baronne, …`). */
private val LINE_LEAD = Regex("""^(?:\d{1,2}[:.]\d{2}\s+|then\s+)""", RegexOption.IGNORE_CASE)

/** The zero-width characters the venue's editor leaves inside a name (`_\u200Biwana\u200B_`). */
private val ZERO_WIDTH = Regex("""[\u200B\u200C\u2060\uFEFF]""")

/**
 * The DJs a party [description] lists under a [LINEUP_HEADING], until a [LIST_END] or a sentence line. A line holds one
 * act, or a list ([splitDjList]), and a `b2b` pair splits ([splitBackToBack]). An act marked `(live)` is billed `LIVE`,
 * every other `DJ`. Empty when the description has no such heading.
 */
private fun partyArtistsFromDescription(description: String?): List<ScrapedArtist> {
    if (description == null) return emptyList()
    val artists = mutableListOf<ScrapedArtist>()
    var inList = false
    for (raw in description.lines()) {
        val line = raw.replace(ZERO_WIDTH, "").trim()
        when {
            LINEUP_HEADING.matches(line) -> inList = true
            !inList || line.isEmpty() -> Unit
            LIST_END.containsMatchIn(line) || isProse(line) -> inList = false
            else -> artists += listedActs(line.replaceFirst(LINE_LEAD, "").removeSuffix("."))
        }
    }
    return artists.distinctBy { it.name.lowercase() }
}

/** The acts of one line of a DJ list: each a `DJ`, or `LIVE` when marked so, with its own [ScrapedArtist.b2bWithPrevious]. */
private fun listedActs(line: String): List<ScrapedArtist> =
    splitDjList(line).flatMap { entry ->
        val role = if (hasLiveMark(entry)) ArtistRole.LIVE else ArtistRole.DJ
        splitBackToBack(entry).mapIndexedNotNull { index, part ->
            stripArtistSuffix(part).trim().takeIf { it.isNotBlank() && !isNonArtistName(it) }?.let {
                ScrapedArtist(name = it, role = role, b2bWithPrevious = index > 0)
            }
        }
    }

/**
 * Whether [line] is a sentence, not a list that ends in a full stop: one of its list entries runs to [PROSE_WORDS] words.
 * "The night starts with warm, groovy house …" is prose; "___iwana___, VO227, doctor doms, Arthus and guaYarôn." is not.
 */
private fun isProse(line: String): Boolean = endsAsSentence(line, minWords = PROSE_WORDS) && splitDjList(line).any { it.split(' ').size >= PROSE_WORDS }

private const val PROSE_WORDS = 5

/** One page of the `event` listing: its events, and how many posts the response held. */
data class MadameClaudePage(
    val events: List<ScrapedEvent>,
    override val postCount: Int
) : WpRestPage<ScrapedEvent> {
    override val items: List<ScrapedEvent> get() = events
}
