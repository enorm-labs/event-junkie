package de.norm.events.scraper.festsaal

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.DJ_SET_PARTY_KEYWORDS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.PRESENTED_BY_WORDS
import de.norm.events.scraper.SCRAPER_JSON_SNAKE_CASE
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseRelocation
import de.norm.events.scraper.promoterFromCredit
import de.norm.events.scraper.readTreeOrNull
import de.norm.events.scraper.splitPromoterCredit
import de.norm.events.scraper.splitSupportActs
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate

/** Admin host serving the Wagtail API and CMS-rendered pages; rewritten to the public host for user-facing URLs. */
private const val FESTSAAL_ADMIN_HOST = "admin.festsaal-kreuzberg.de"

/** Public host visitors browse; per-event [ScrapedEvent.sourceUrl] values point here, not at the admin CMS. */
private const val FESTSAAL_PUBLIC_HOST = "festsaal-kreuzberg.de"

/** Public listing base used to reconstruct an event URL when the API omits `meta.html_url`. */
private const val FESTSAAL_PROGRAMM_BASE = "https://$FESTSAAL_PUBLIC_HOST/de/programm/"

/**
 * Pure parser for Festsaal Kreuzberg's event data from its Wagtail headless-CMS JSON REST API
 * (`/api/v2/pages/?type=home.EventPage`).
 *
 * The public site is a Nuxt.js SPA rendering no event data server-side, so HTML scraping
 * needs a headless browser. The Wagtail API behind it exposes every upcoming event as clean
 * JSON — the most stable source possible (ADR-007 §"Selector Strategy" priority 1).
 * [FestsaalWebsiteImporter] fetches the body; this class parses it.
 *
 * Each `items[]` entry carries `title`, `sub_title`, `date`, `doors`, `start`, `ticket`,
 * `price`, a nested `genre.title` and `preview_image.download_url`, a `support` act line, and
 * a `status` code (`sold_out`, `moved_date`, `moved_unknown`, `transferred`, `cancelled`,
 * `custom`, or absent), the `presenters`, the page's text `layouts`, and a moved show's
 * `changed_text` and `new_location` ([relocationNote]). No event-category field, so the type is inferred from title/subtitle like
 * Bi Nuu ([inferEventType]).
 *
 * @see FestsaalWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://festsaal-kreuzberg.de/de/programm/">Festsaal Kreuzberg programme</a>
 */
class FestsaalApiScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every event from the Wagtail API listing response [json].
     *
     * @param json the raw JSON body of the `/api/v2/pages/?type=home.EventPage` response.
     * @return one [ScrapedEvent] per listed event; empty if absent, unparseable or without `items`.
     */
    fun scrape(json: String): List<ScrapedEvent> {
        val items = parseItems(json) ?: return emptyList()
        return items.parseListing(logger, "Festsaal event") { node ->
            val event = SCRAPER_JSON_SNAKE_CASE.treeToValue(node, FestsaalEventNode::class.java)
            if (event.isFoodFair()) {
                logger.info { "Skipping Festsaal event '${event.title}': a food fair, out of scope" }
                null
            } else {
                parseEvent(event)
            }
        }
    }

    /** The response body's `items` array, or null if unparseable or without an array. */
    private fun parseItems(json: String): JsonNode? {
        val root = SCRAPER_JSON_SNAKE_CASE.readTreeOrNull(json, logger) { "Failed to parse Festsaal Wagtail API response" } ?: return null
        val items = root.path("items")
        if (!items.isArray) {
            logger.warn { "Festsaal Wagtail API response has no 'items' array" }
            return null
        }
        return items
    }

    private fun parseEvent(node: FestsaalEventNode): ScrapedEvent? {
        val slug = node.meta?.slug.blankToNull() ?: node.id?.toString()
        if (slug == null) {
            logger.warn { "Festsaal event has no slug or id, skipping" }
            return null
        }

        val title = node.title.blankToNull()
        if (title == null) {
            logger.warn { "Festsaal event '$slug' has no title, skipping" }
            return null
        }

        val statusCode = node.status.blankToNull()
        val postponed = statusCode == STATUS_MOVED_DATE
        val sourceId = "${EventSource.FESTSAAL.sourceIdPrefix}$slug"

        // A postponed event moves to its `changed_*` date/times — when it now actually happens — so
        // those win when present; otherwise the originals stand.
        fun effective(
            changed: String?,
            base: String?
        ): String? = (if (postponed) changed.blankToNull() else null) ?: base.blankToNull()

        val eventDate = parseDate(effective(node.changedDate, node.date))
        if (eventDate == null) {
            logger.warn { "Festsaal event '$slug' has no parseable date, skipping" }
            return null
        }

        val doorsTime = parseClockPrefix(effective(node.changedDoors, node.doors))
        val startTime = parseClockPrefix(effective(node.changedStart, node.start))

        val subtitle = node.subTitle.blankToNull()
        val genreNode = node.genre?.title.blankToNull()
        val kindFromGenre = mapEventType(genreNode)?.takeIf { it != EventType.CONCERT.name }
        val kindWordInGenre = genreNode?.let(::eventKindWordIn)
        val description = parseDescription(node.layouts)
        val eventType =
            kindFromGenre
                ?: inferEventType(title, subtitle, description).takeUnless { it == EventType.CONCERT.name }
                ?: kindWordInGenre
                ?: EventType.CONCERT.name

        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            eventType = eventType,
            eventDate = eventDate,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl =
                node.previewImage
                    ?.downloadUrl
                    .blankToNull()
                    ?.takeIf { it.startsWith("http") },
            sourceUrl = publicEventUrl(node.meta?.htmlUrl.blankToNull(), slug),
            sourceId = sourceId,
            ticketUrl = node.ticket.blankToNull()?.takeIf { it.startsWith("http") },
            genre = genreNode.takeIf { kindFromGenre == null && kindWordInGenre == null },
            pricePresale = parsePrice(node.price.blankToNull()),
            soldOut = statusCode == STATUS_SOLD_OUT,
            // The row already sits on the new date, so the show happens on it.
            status = if (postponed && parseDate(node.changedDate.blankToNull()) != null) "SCHEDULED" else mapStatus(statusCode, sourceId),
            artists = buildArtists(title, subtitle, node.support.blankToNull(), eventType, description),
            description = description,
            statusNote = relocationNote(node.changedText, node.newLocation),
            promoters = promoters(node)
        )
    }

    /**
     * The description from the page's text blocks, a blank line between paragraphs and headings and between the halves of a
     * `<br><br>` inside one (event 1589). List items stay one to a line. A presenter block is dropped: the bare
     * `präsentiert von` heading above a partner logo, and the `präsentiert von <name>` credit line, which [promoters] reads.
     */
    private fun parseDescription(layouts: JsonNode?): String? {
        val out = StringBuilder()
        var lastTag: String? = null
        textElements(layouts).forEach { element ->
            val text = element.descriptionText()?.replace('\u00A0', ' ')?.takeUnless { PRESENTER_BLOCK.matches(it) } ?: return@forEach
            val tag = element.tagName()
            if (out.isNotEmpty()) out.append(if (tag == FESTSAAL_LIST_ITEM && lastTag == FESTSAAL_LIST_ITEM) "\n" else "\n\n")
            out.append(text)
            lastTag = tag
        }
        return out.toString().blankToNull()
    }

    /**
     * The structured `presenters`, then the companies a `präsentiert von <name>` text block credits,
     * deduplicated case-insensitively. Most credits are only text, see #3098.
     */
    private fun promoters(node: FestsaalEventNode): List<String> {
        val credited = textBlocks(node.layouts).flatMap(::creditedPromoters)
        return (node.presenters.mapNotNull { it.name.blankToNull() } + credited).distinctBy { it.lowercase() }
    }

    /**
     * Maps the `status` code to a domain [EventStatus][de.norm.events.event.EventStatus] name.
     * Observed: `moved_date` (postponed to `changed_date`; the caller stores the row there as scheduled), `moved_unknown` (postponed with no new
     * date, so it keeps `date`), `transferred` (relocated), `cancelled`, `sold_out` (captured
     * separately as the `soldOut` flag, so `SCHEDULED` here) and `custom` (a free-text
     * `changed_text` note we cannot classify — `SCHEDULED`). Any other non-blank code is logged
     * with the event's [sourceId] and defaults to `SCHEDULED`, so a new code surfaces rather than
     * being silently mismapped.
     */
    private fun mapStatus(
        code: String?,
        sourceId: String
    ): String =
        when (val normalized = code?.trim()?.lowercase()) {
            null, "", STATUS_SOLD_OUT, STATUS_CUSTOM -> {
                "SCHEDULED"
            }

            STATUS_MOVED_DATE, STATUS_MOVED_UNKNOWN -> {
                "POSTPONED"
            }

            STATUS_TRANSFERRED -> {
                "RELOCATED"
            }

            else -> {
                if (normalized.contains("cancel") || normalized.contains("abgesagt")) {
                    "CANCELLED"
                } else {
                    logger.at(Level.WARN) {
                        message = "Unknown Festsaal status code '$normalized', defaulting to SCHEDULED"
                        payload = mapOf(LogFields.EVENT_SOURCE_ID to sourceId)
                    }
                    "SCHEDULED"
                }
            }
        }

    /**
     * Infers the event type from title/subtitle, since Festsaal exposes no category field
     * (`genre` is a *musical* genre, not an event kind — the exceptions, an event kind filed
     * as the genre, are read around this: see [eventKindWordIn]).
     *
     * A live-music venue, so the shared concert-venue rule with [FESTSAAL_KEYWORDS]; a concert
     * whose title names a festival is a `FESTIVAL`. Flipping away from `CONCERT` also stops a
     * non-artist title being minted as a headliner ([buildArtists]). The event-name markers (a
     * show, a market, an open air) count only in the **title**: in the subtitle they are a format
     * note on a real concert (an act billed "¡Wepa! Bunny" playing an open air). A text that calls
     * the night a quiz or game show makes it a `QUIZ` (#4509).
     */
    private fun inferEventType(
        title: String,
        subtitle: String?,
        description: String?
    ): String {
        val type = inferConcertVenueType(title, subtitle, FESTSAAL_KEYWORDS)
        return when {
            type != EventType.CONCERT.name -> type
            isFestivalTitle(title) -> EventType.FESTIVAL.name
            description != null && QUIZ_SHOW_TEXT.containsMatchIn(description) -> EventType.QUIZ.name
            else -> type
        }
    }

    /**
     * The lineup: for concerts the title carries the headliner(s) (co-bills via
     * [headlinersFromTitle]; a radio format's `ENERGY LIVE mit Lea` bills only the act after `mit`)
     * followed by the acts on the structured `support` line — the API's dedicated field, the
     * authoritative source, split via [splitSupportActs]; a party bills the DJs
     * its subtitle names ([djsOf]); other types (festivals, quizzes) name an event, not an artist, so none. Non-artist noise
     * (placeholders, role labels, festival labels) is filtered by the shared [isNonArtistName].
     * A show of another act's songs names that act in a [SONGS_OF_LINE], and its title is the show, not
     * a band: `ANNA` above "Die Lieder von Rosenstolz & Anna R. live" bills no headliner. A showcase names
     * its acts in the subtitle ([showcaseOf]), and its title is the format.
     */
    private fun buildArtists(
        title: String,
        subtitle: String?,
        support: String?,
        eventType: String,
        description: String?
    ): List<ScrapedArtist> {
        if (eventType == EventType.PARTY.name) return djsOf(subtitle)
        if (eventType != EventType.CONCERT.name) return emptyList()
        showcaseOf(subtitle)?.let { return it }
        val supportActs =
            support
                ?.let(::splitSupportActs)
                .orEmpty()
                .filterNot(::isNonArtistName)
                .map { ScrapedArtist(name = it, role = ArtistRole.SUPPORT) }
        val songsOfAnotherAct = description?.lineSequence()?.any { SONGS_OF_LINE.containsMatchIn(it) } == true
        return headlinersFromTitle(title, unpackWithFrame = true).takeUnless { songsOfAnotherAct }.orEmpty() + supportActs
    }

    /** Rewrites the CMS `html_url` from the admin host to the public host, or rebuilds it from the [slug]. */
    private fun publicEventUrl(
        htmlUrl: String?,
        slug: String
    ): String = htmlUrl?.replace(FESTSAAL_ADMIN_HOST, FESTSAAL_PUBLIC_HOST) ?: "$FESTSAAL_PROGRAMM_BASE$slug/"

    /** Parses an ISO `yyyy-MM-dd` date, null instead of throwing. */
    private fun parseDate(raw: String?): LocalDate? {
        if (raw.isNullOrBlank()) return null
        return dateOrNull { LocalDate.parse(raw.trim()) }
    }

    /**
     * Parses the plain decimal price string (`"51,80"`, German comma, no currency symbol) into a
     * positive [BigDecimal], or null when absent/unparseable.
     */
    private fun parsePrice(raw: String?): BigDecimal? = raw?.trim()?.germanDecimalOrNull()?.takeIf { it.signum() > 0 }

    private companion object {
        const val STATUS_SOLD_OUT = "sold_out"
        const val STATUS_MOVED_DATE = "moved_date"
        const val STATUS_MOVED_UNKNOWN = "moved_unknown"
        const val STATUS_TRANSFERRED = "transferred"
        const val STATUS_CUSTOM = "custom"

        /**
         * Festsaal's own cues beside the shared ones: a DJ set, the Brazilian `festa` ("Festa
         * Junina"), a carnival ("Carnaval Baile da Bossa", #6681) and a subtitle's `legt auf` /
         * `legen auf` ("Arnim legt auf + illvibe", #3006) are parties, an open-air series ("Berlin
         * Indie Open Air") names the event, not an act, and is `OTHER`.
         */
        val FESTSAAL_KEYWORDS =
            DJ_SET_PARTY_KEYWORDS +
                mapOf(
                    "festa" to EventType.PARTY.name,
                    "carnaval" to EventType.PARTY.name,
                    "karneval" to EventType.PARTY.name,
                    "legt auf" to EventType.PARTY.name,
                    "legen auf" to EventType.PARTY.name,
                    "open air" to EventType.OTHER.name
                )
    }
}

/**
 * The event kind a `genre` node names by a whole word, or null for a musical genre. The house files
 * some nights under a kind: `Markt`, `LIVE PODCAST`, `20er Jahre Party`, `Drag Show` (see #3097).
 * An exact label such as `Festival` (#1952) or `Lesung` goes through [mapEventType] first and
 * always wins. A word found here types only a night the title leaves a concert.
 */
private fun eventKindWordIn(genre: String): String? = GENRE_KIND_WORDS.entries.firstOrNull { (pattern, _) -> pattern.containsMatchIn(genre) }?.value

/** `market` stays out of the shared title keywords: `Black Market Karma` is a band. */
private val GENRE_KIND_WORDS: Map<Regex, String> =
    mapOf(
        Regex("""\b(?:markt|market)\b""", RegexOption.IGNORE_CASE) to EventType.OTHER.name,
        Regex("""\bparty\b""", RegexOption.IGNORE_CASE) to EventType.PARTY.name,
        Regex("""\b(?:show|podcast)\b""", RegexOption.IGNORE_CASE) to EventType.SHOW.name
    )

/**
 * The note [parseRelocation] reads a move's destination from: `changed_text`, the sentence under
 * the red `verlegt` label, as plain text. When that sentence names no destination, the structured
 * `new_location` is phrased as one. The note only matters on a `transferred` row;
 * `resolveRelocation` ignores it on any other status, so the stale template text some pages keep
 * in the field is harmless.
 */
private fun relocationNote(
    changedText: String?,
    newLocation: String?
): String? {
    val note = changedText?.let { Jsoup.parseBodyFragment(it).text().trim() }.blankToNull()
    val destination = newLocation.blankToNull() ?: return note
    return note?.takeIf { parseRelocation(it)?.to != null } ?: "verlegt ins $destination"
}

/**
 * One event in the Wagtail listing (`items[]`), mapped by Jackson. Only the fields Festsaal
 * populates are declared; `SNAKE_CASE` maps `sub_title`, `changed_date`, `preview_image` onto
 * these camelCase properties, unknown keys ignored. Every field is nullable/defaulted so a
 * partial or evolving payload deserializes and is validated in [FestsaalApiScraper.parseEvent].
 */
private data class FestsaalEventNode(
    val id: Long? = null,
    val meta: FestsaalMeta? = null,
    val title: String? = null,
    val subTitle: String? = null,
    val status: String? = null,
    val date: String? = null,
    val changedDate: String? = null,
    val doors: String? = null,
    val changedDoors: String? = null,
    val start: String? = null,
    val changedStart: String? = null,
    val genre: FestsaalGenre? = null,
    val previewImage: FestsaalImage? = null,
    val ticket: String? = null,
    val price: String? = null,
    val support: String? = null,
    val presenters: List<FestsaalPresenter> = emptyList(),
    val layouts: JsonNode? = null,
    val changedText: String? = null,
    val newLocation: String? = null
)

/** A presenting promoter (`presenters[]`), e.g. `All Rooms Concerts`; only its [name] is used. */
private data class FestsaalPresenter(
    val name: String? = null
)

/** Wagtail page metadata: the URL [slug] and the CMS-rendered [htmlUrl] (on the admin host). */
private data class FestsaalMeta(
    val slug: String? = null,
    val htmlUrl: String? = null
)

/** The nested musical-genre object (`genre.title`), e.g. "Pop" — not an event category. */
private data class FestsaalGenre(
    val title: String? = null
)

/** The nested preview image; only its absolute [downloadUrl] is used. */
private data class FestsaalImage(
    val downloadUrl: String? = null
)

/** The DJs a party's subtitle names: `Arnim legt auf + RAEDY` is event 7389's two. Any other party bills nobody. */
private fun djsOf(subtitle: String?): List<ScrapedArtist> {
    val (hosts, guests) = subtitle?.let { DJ_LINE.matchEntire(it.trim()) }?.destructured ?: return emptyList()
    return (splitSupportActs(hosts) + guests.takeIf { it.isNotBlank() }?.let(::splitSupportActs).orEmpty())
        .filterNot(::isNonArtistName)
        .mapIndexed { index, name -> ScrapedArtist(name = name, role = if (index == 0) ArtistRole.HEADLINER else ArtistRole.SUPPORT) }
}

/**
 * The acts a showcase's subtitle names, each a headliner: `FritzSessions XXL` over `mit Cordoba78, Lotta, Mika Noé, …`
 * (event 15634). Null below [MIN_SHOWCASE_ACTS], because `mit <act>` under a band's name is its guest.
 */
private fun showcaseOf(subtitle: String?): List<ScrapedArtist>? {
    val list = subtitle?.let { SHOWCASE_LINE.matchEntire(it.trim()) }?.groupValues?.get(1) ?: return null
    return splitSupportActs(list)
        .filterNot(::isNonArtistName)
        .takeIf { it.size >= MIN_SHOWCASE_ACTS }
        ?.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
}

private val SHOWCASE_LINE = Regex("""mit\s+(.+)""", RegexOption.IGNORE_CASE)

private const val MIN_SHOWCASE_ACTS = 3

/** The subtitle of a night whose DJs it names: `Arnim legt auf + RAEDY`, `A & B legen auf`. */
private val DJ_LINE = Regex("""(.+?)\s+(?:legt|legen)\s+auf\b(?:\s*\+\s*(.*))?""", RegexOption.IGNORE_CASE)

/** The text of a quiz or game show that no title or genre names as one: `Eine Quiz- und Gameshow` (#4509). */
private val QUIZ_SHOW_TEXT = Regex("""\b(?:gameshow|game-show|quizshow|quiz-\s+und)\b""", RegexOption.IGNORE_CASE)

/** A description line that opens a show of another act's songs: "Die Lieder von Rosenstolz & Anna R. live". */
private val SONGS_OF_LINE = Regex("""^\s*die\s+lieder\s+von\b""", RegexOption.IGNORE_CASE)

/** The Wagtail block type of a rich-text block inside a layout. */
private const val TEXT_ITEM = "item_text"

/**
 * A food fair has no stage programme, so it is out of scope (EVENT_SCOPE.md §3.2): the Pink Food Festival. A market stays, typed OTHER,
 * and so does an act such as `Black Market Karma`.
 */
private fun FestsaalEventNode.isFoodFair(): Boolean = FOOD_FAIR.containsMatchIn("${title.orEmpty()} ${genre?.title.orEmpty()}")

private val FOOD_FAIR = Regex("""(?<!\p{L})(?:food\s+(?:festival|fair|market)|street\s*food)(?!\p{L})""", RegexOption.IGNORE_CASE)

/**
 * A whole text block that credits a presenter: the bare heading over the partner logos
 * (`präsentiert von`, `wird präsentiert von`), or a credit line whose group 1 names the companies
 * (`präsentiert von Loft, Visions & ByteFM`).
 */
private val PRESENTER_BLOCK = Regex("""(?:wird\s+)?(?:$PRESENTED_BY_WORDS)\s*:?(?:\s+(.+))?""", RegexOption.IGNORE_CASE)

/** The companies a [PRESENTER_BLOCK] credit line names; none for a bare heading or any other block. */
private fun creditedPromoters(block: String): List<String> {
    val credit = PRESENTER_BLOCK.matchEntire(block)?.groupValues?.get(1)
    return promoterFromCredit(credit)?.let(::splitPromoterCredit).orEmpty()
}

/** The page's `item_text` blocks (`layouts[].value.items[]`) as text, one entry per paragraph, heading or list item. */
private fun textBlocks(layouts: JsonNode?): List<String> =
    textElements(layouts)
        .map { it.text().replace('\u00A0', ' ').trim() }
        .filter { it.isNotBlank() }

/** The paragraphs, headings and list items of the page's `item_text` blocks, in page order. */
private fun textElements(layouts: JsonNode?): List<Element> =
    layouts
        ?.flatMap { layout -> layout.path("value").path("items") }
        ?.filter { it.path("type").asString("") == TEXT_ITEM }
        ?.flatMap { item ->
            Jsoup
                .parseBodyFragment(item.path("value").path("text").asString(""))
                .select("p, h1, h2, h3, h4, h5, h6, li")
        }.orEmpty()

private const val FESTSAAL_LIST_ITEM = "li"
