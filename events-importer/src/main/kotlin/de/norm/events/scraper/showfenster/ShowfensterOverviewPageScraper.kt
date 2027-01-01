package de.norm.events.scraper.showfenster

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.genretag.descriptionGenres
import de.norm.events.genretag.isGenreLabel
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.CONCESSION_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.WixEventsWarmupData
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.hasSoldOutMarker
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.mapWixEventStatus
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseWixSchedule
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.stripSoldOutMarker
import de.norm.events.scraper.wixFitImage
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/**
 * Parser for the Showfenster Theater calendar (`/übersichtskalender`), a Wix Events widget read from its warmup JSON.
 *
 * The payload names no category, but every event sold elsewhere links its Eventfrog page, whose path is the venue's own
 * filing (`/p/konzerte/jazz-blues/…`, `/p/theater-buehne/comedy-kabarett/…`, and `/p/comedy/comedy-kabarett/…` for the
 * same nights). That path gives the type, and a concert's genre where the text names none. Children's shows
 * (`kinderveranstaltungen`, EVENT_SCOPE.md §3.5) are marked `for-children`. A course (`kurse-seminare`, §3.2) and a
 * `geschlossene Gesellschaft` (a private party) are dropped. The swing night files as a course on Eventfrog and under
 * no category elsewhere, and is a `PARTY` by its text (#7888). A cancellation or a sold-out night is a note in the
 * title, read and then cut from it. A note after the sold-out marker points at another date (`Das Kneipenquiz
 * AUSVERKAUFT - nächstes Quiz am 14.1.`), so it is cut with the marker (#5933).
 */
class ShowfensterOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val events = WixEventsWarmupData.events(document, EventSource.SHOWFENSTER) ?: return emptyList()
        return scrapeEvents(events.toList(), baseUrl)
    }

    /** The in-scope rows of [events], Wix event nodes from the page's payload or from the calendar's month endpoint. */
    fun scrapeEvents(
        events: List<JsonNode>,
        baseUrl: String
    ): List<ScrapedEvent> {
        val inScope = events.filterNot(::isOutOfScope)
        logger.info { "Found ${events.size} Showfenster event(s), ${inScope.size} in scope" }
        return inScope.mapSkippingFailures(logger, "Showfenster event") { parseEvent(it, baseUrl) }
    }

    private fun parseEvent(
        node: JsonNode,
        baseUrl: String
    ): ScrapedEvent? {
        val id = node.stringOrNull("id")
        val slug = node.stringOrNull("slug")
        val rawTitle = node.stringOrNull("title")
        if (id == null || slug == null || rawTitle == null) {
            logger.warn { "Showfenster event without an id, a slug or a title, skipping" }
            return null
        }
        val ticketUrl = ticketUrlOf(node)
        val category = eventfrogCategory(ticketUrl)
        val cancellation = CANCELLATION_NOTE.find(rawTitle)
        val uncancelled = rawTitle.removeRange(cancellation?.range ?: IntRange.EMPTY)
        val soldOutNote = SOLD_OUT_NOTE.find(uncancelled)
        val title = stripSoldOutMarker(uncancelled.removeRange(soldOutNote?.range ?: IntRange.EMPTY)).replace(WHITESPACE, " ")
        val description = node.stringOrNull("description")
        val eventType = eventTypeOf(category, title, description)
        // The phrase only: the description is prose, where a bare "frei" is "frei nach dem Märchen".
        val free = hasFreeEntryPhrase(description)
        val price = if (free) TextPrice() else textPrice(description)
        val schedule = parseWixSchedule(node.path("scheduling").path("config"))
        return ScrapedEvent(
            title = title,
            description = description,
            eventType = eventType.name,
            eventDate = schedule.date ?: UNRESOLVED_EVENT_DATE,
            startTime = schedule.startTime,
            endDate = schedule.endDate,
            endTime = schedule.endTime,
            imageUrl = node.path("mainImage").stringOrNull("url")?.let(::wixFitImage),
            sourceUrl = resolveUrl(baseUrl, "/event-details/$slug"),
            // The slug follows the title, a cancellation note included, so the id is the stable key.
            sourceId = "${EventSource.SHOWFENSTER.sourceIdPrefix}$id",
            ticketUrl = ticketUrl,
            genre = concertGenre(category, description).takeIf { eventType == EventType.CONCERT },
            soldOut = soldOutNote != null || hasSoldOutMarker(rawTitle),
            priceBoxOffice = price.boxOffice,
            priceNote = price.note,
            free = free,
            status = statusOf(node, cancellation),
            statusNote = cancellation?.value?.trim(' ', '-', '–', '(', ')'),
            artists = actsOf(title, description, eventType)
        ).forChildrenIf(childrensPhrase(category, rawTitle, description))
    }

    /** The Eventfrog category `kinderveranstaltungen`, or [childrensShowPhrase] on the title and the description. */
    private fun childrensPhrase(
        category: EventfrogCategory?,
        title: String,
        description: String?
    ): String? = CHILDRENS_CATEGORY.takeIf { category?.main == it } ?: childrensShowPhrase(title, description)

    private fun isOutOfScope(node: JsonNode): Boolean {
        val course = eventfrogCategory(ticketUrlOf(node))?.main in OUT_OF_SCOPE_CATEGORIES && !isDanceForAll(node.stringOrNull("description"))
        return course || PRIVATE_PARTY.containsMatchIn(node.stringOrNull("title").orEmpty())
    }

    private fun ticketUrlOf(node: JsonNode): String? = node.path("registration").path("external").stringOrNull("registration")

    private fun statusOf(
        node: JsonNode,
        cancellation: MatchResult?
    ): String {
        val wixStatus = mapWixEventStatus(node.path("status"))
        return if (wixStatus == EventStatus.SCHEDULED.name && cancellation != null) parseEventStatus(cancellation.value) else wixStatus
    }

    /**
     * The acts of a concert, a comedy night or a show, from the first of these that names one:
     *
     * - the title's `mit <name>`, with or without `und Gästen`;
     * - for the house's own formats (`Die Showfenster - Varieté Show`), the bill in the text ([billOf]);
     * - the title before ` - `;
     * - the whole title of a concert or a comedy night (`Die Brauseboys`). A show's is a phrase (`… feiern Frauentag`).
     */
    private fun actsOf(
        title: String,
        description: String?,
        eventType: EventType
    ): List<ScrapedArtist> {
        if (eventType !in PERFORMER_LED) return emptyList()
        val guestOfTitle = TITLE_ACT.find(title)?.groupValues?.get(1)
        val head = title.substringBefore(" - ", missingDelimiterValue = "").trim()
        return when {
            guestOfTitle != null -> listOf(ScrapedArtist(name = guestOfTitle, role = ArtistRole.HEADLINER))
            HOUSE_FORMAT.containsMatchIn(head.ifEmpty { title }) -> billOf(description)
            head.isNotEmpty() -> headlinersFromTitle(head)
            eventType != EventType.SHOW -> headlinersFromTitle(title)
            else -> emptyList()
        }
    }
}

/**
 * The bill a house format's text gives after `mit`: `mit Lina Lärche & Gerd Normann, Mira (Bauchtanz) und Thilo Bock von den
 * Brauseboys`. Every item has to be a name and the first a full one, so `mit Geschenktauschbörse` bills nobody. The
 * `Moderation` is a guest.
 */
private fun billOf(description: String?): List<ScrapedArtist> {
    val text = description.orEmpty().replace(AND_OTHERS, "")
    val acts =
        BILL
            .findAll(text)
            .map { match -> match.groupValues[1].split(BILL_JOINER).map { it.replace(BILL_ITEM_NOTE, "").trim() } }
            .firstOrNull { names -> names.all(ACT_NAME::matches) && ' ' in names.first() }
            .orEmpty()
    val host = HOST.find(text)?.groupValues?.get(1)
    return acts.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) } +
        listOfNotNull(host?.takeUnless { it in acts }?.let { ScrapedArtist(name = it, role = ArtistRole.GUEST) })
}

/**
 * The genres a concert's text names, else its Eventfrog category's. A text of a few words is a style line
 * (`American Swing & Italienische Klassiker`), where `Swing` is a genre; [descriptionGenres] skips that word in prose.
 */
private fun concertGenre(
    category: EventfrogCategory?,
    description: String?
): String? {
    val text = description.orEmpty().trim()
    val styleLine = text.length <= STYLE_LINE_MAX_LENGTH && '.' !in text && '\n' !in text
    val named = if (styleLine) normalizeGenre(text, logUnknown = false).filter(::isGenreLabel) else descriptionGenres(text)
    return named.joinToString(", ").ifEmpty { CONCERT_GENRES[category?.sub] }
}

private const val STYLE_LINE_MAX_LENGTH = 60

/** What a calendar text says about the price: the lowest full-price amount, and the lines that price when they name several. */
private data class TextPrice(
    val boxOffice: BigDecimal? = null,
    val note: String? = null
)

/**
 * The prices in a calendar text: `Teilnahmegebühr 5 €`, `Ab 18.30 Uhr mit Anleitung (10€)`, `Eintritt 18 €, ermäßigt 15 €`.
 * The venue puts no presale label on them, so they are box-office prices.
 */
private fun textPrice(description: String?): TextPrice {
    val lines = description.orEmpty().lines().filter { euroAmounts(it).isNotEmpty() }
    return TextPrice(
        boxOffice = lines.flatMap(::fullPriceAmounts).minOrNull(),
        note = lines.joinToString("; ") { it.trim() }.takeIf { lines.flatMap(::euroAmounts).distinct().size > 1 }
    )
}

/** The amounts of [line] without the first one after each concession word. */
private fun fullPriceAmounts(line: String): List<BigDecimal> {
    val segments = line.split(CONCESSION).map(::euroAmounts)
    return segments.first() + segments.drop(1).flatMap { it.drop(1) }
}

/** The two segments of an Eventfrog event path, `/p/<main>/<sub>/<event>`. */
private data class EventfrogCategory(
    val main: String,
    val sub: String
)

private fun eventfrogCategory(ticketUrl: String?): EventfrogCategory? =
    ticketUrl?.let(EVENTFROG_PATH::find)?.let { EventfrogCategory(it.groupValues[1], it.groupValues[2]) }

private fun eventTypeOf(
    category: EventfrogCategory?,
    title: String,
    description: String?
): EventType =
    when (category?.main) {
        "konzerte" -> EventType.CONCERT
        "comedy" -> if (VARIETY.containsMatchIn(title)) EventType.SHOW else EventType.COMEDY
        "theater-buehne" -> THEATRE_TYPES[category.sub] ?: EventType.SHOW
        "musicals-shows" -> EventType.SHOW
        "kunst-ausstellungen" -> EventType.EXHIBITION
        CHILDRENS_CATEGORY -> titleType(title).takeUnless { it == EventType.OTHER } ?: EventType.SHOW
        else -> titleType(title).takeUnless { it == EventType.OTHER && isDanceForAll(description) } ?: EventType.PARTY
    }

/** A class that opens into a dance for everyone is a dance night, as a milonga is (EVENT_SCOPE.md §2). */
private fun isDanceForAll(description: String?): Boolean = DANCE_FOR_ALL.containsMatchIn(description.orEmpty())

/**
 * The quiz files under `freizeit-ausfluege`, and the open stage, the show with food and the house's parties
 * (`Weihnachtsparty im Showfenster`, `Silvesterparty`, #6853) link no Eventfrog page.
 */
private fun titleType(title: String): EventType =
    when {
        QUIZ_WORD.containsMatchIn(title) -> EventType.QUIZ
        SHOW_WORD.containsMatchIn(title) -> EventType.SHOW
        OPEN_STAGE.containsMatchIn(title) -> EventType.CONCERT
        PARTY_WORD.containsMatchIn(title) -> EventType.PARTY
        else -> EventType.OTHER
    }

private val CONCESSION = Regex("""(?<!\p{L})(?:$CONCESSION_LABELS)(?!\p{L})""", RegexOption.IGNORE_CASE)

private val EVENTFROG_PATH = Regex("""eventfrog\.[a-z]+/[a-z]{2}/p/([^/]+)/([^/]+)/""")

/** Courses, a participation format (EVENT_SCOPE.md §3.2), unless [DANCE_FOR_ALL] says otherwise. */
private val OUT_OF_SCOPE_CATEGORIES = setOf("kurse-seminare")

/** `Ab 19.30 Uhr tanzen für alle (5€)`, after the class at 18:30. */
private val DANCE_FOR_ALL = Regex("""tanzen\s+für\s+alle""", RegexOption.IGNORE_CASE)

/** `Gönnerparty (geschlossene Gesellschaft)`: a private party for the theatre's patrons, closed to the public. */
private val PRIVATE_PARTY = Regex("""geschlossene\s+(?:gesellschaft|veranstaltung)""", RegexOption.IGNORE_CASE)

/** Children's shows (EVENT_SCOPE.md §3.5): imported, marked `for-children`. */
private const val CHILDRENS_CATEGORY = "kinderveranstaltungen"

private val THEATRE_TYPES = mapOf("comedy-kabarett" to EventType.COMEDY, "lesung" to EventType.READING)

private val CONCERT_GENRES = mapOf("jazz-blues" to "Jazz, Blues", "pop-rock" to "Pop, Rock", "folk" to "Folk")

private val PERFORMER_LED = setOf(EventType.CONCERT, EventType.COMEDY, EventType.SHOW)

/** The house's variety show, which the venue files under comedy on some dates and under variety on others. */
private val VARIETY = Regex("""varieté""", RegexOption.IGNORE_CASE)

/** A full name: two to five capitalised words. */
private const val FULL_NAME = """\p{Lu}[\p{L}'’.-]*(?:\s+\p{Lu}[\p{L}'’.-]*){1,4}"""

/** `Wunschkonzert mit Rian Es`, `… - mit Johanna Zeul, und Gästen`. One word is no name: `Show mit Imbiss`. */
private val TITLE_ACT = Regex("""\bmit\s+($FULL_NAME)(?:,?\s+und\s+Gästen)?$""")

private val BILL = Regex("""\bmit\s+([^.]+)""", RegexOption.IGNORE_CASE)

private val BILL_JOINER = Regex("""\s*,\s*(?:sowie\s+|und\s+)?|\s+(?:&|und|sowie)\s+""")

/** What stands around a name on the bill: its article, a discipline in brackets, and the group it comes from. */
private val BILL_ITEM_NOTE = Regex("""^(?:den|dem|der)\s+|\s*\([^)]*\)|\s+vo[nm]\s+.*$""")

private val AND_OTHERS = Regex(""",?\s*\bu\.\s?a\.""")

private val ACT_NAME = Regex("""\p{Lu}[\p{L}'’-]*(?:\s+\p{Lu}[\p{L}'’-]*){0,4}""")

private val HOST = Regex("""\bModeration:?\s+($FULL_NAME)""")

private val HOUSE_FORMAT = Regex("""show|quiz|theater|offene\s+bühne""", RegexOption.IGNORE_CASE)

/** The open stage: live music with no billed act, so a concert that names nobody (#2992). */
private val OPEN_STAGE = Regex("""offene\s+bühne""", RegexOption.IGNORE_CASE)

private val QUIZ_WORD = Regex("""quiz""", RegexOption.IGNORE_CASE)

private val SHOW_WORD = Regex("""\bshow\b""", RegexOption.IGNORE_CASE)

/** A word that ends in `party`. [PRIVATE_PARTY] has dropped the patrons' `Gönnerparty` before this is read. */
private val PARTY_WORD = Regex("""\p{L}*party\b""", RegexOption.IGNORE_CASE)

/**
 * `AUSVERKAUFT - nächstes Quiz am 14.1.` after the title: the shared marker shapes end at the marker, so this one is
 * read here. The note names the next date, which is an event of its own.
 */
private val SOLD_OUT_NOTE = Regex("""(?<=\S)\s+ausverkauft\s+[-–]\s+\S.*$""", RegexOption.IGNORE_CASE)

/** `(fällt aus, nächster Termin am 23.10.)`, `- (fällt leider aus)`, `- fällt leider aus wegen …`, always at the end. */
private val CANCELLATION_NOTE = Regex("""\s*[-–]?\s*\(?\s*f(?:ä|ae)llt\s+(?:leider\s+)?aus\b[^()]*\)?\s*$""", RegexOption.IGNORE_CASE)
