package de.norm.events.scraper.showfenster

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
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
 * filing (`/p/konzerte/jazz-blues/…`, `/p/theater-buehne/comedy-kabarett/…`). That path gives the type and a concert's
 * genre. Children's shows (`kinderveranstaltungen`, EVENT_SCOPE.md §3.5) are marked `for-children`. A course
 * (`kurse-seminare`, §3.2) and a `geschlossene Gesellschaft` (a private party) are dropped. The swing night files as a
 * course on Eventfrog and under no category elsewhere, and is a `PARTY` by its text (#7888). A cancellation or a sold-out
 * night is a note in the title, read and then cut from it. A note after the sold-out marker points at another date
 * (`Das Kneipenquiz AUSVERKAUFT - nächstes Quiz am 14.1.`), so it is cut with the marker (#5933).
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
            genre = CONCERT_GENRES[category?.sub]?.takeIf { eventType == EventType.CONCERT },
            soldOut = soldOutNote != null || hasSoldOutMarker(rawTitle),
            priceBoxOffice = price.boxOffice,
            priceNote = price.note,
            free = free,
            status = statusOf(node, cancellation),
            statusNote = cancellation?.value?.trim(' ', '-', '–', '(', ')'),
            artists = actsOf(title, eventType)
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

    /** A concert, comedy or show title names its act before ` - `; the house's formats (`Die Showfenster - Varieté Show`) name none. */
    private fun actsOf(
        title: String,
        eventType: EventType
    ): List<ScrapedArtist> {
        val head = title.substringBefore(" - ", missingDelimiterValue = "").trim()
        val named = eventType in PERFORMER_LED && head.isNotEmpty() && !HOUSE_FORMAT.containsMatchIn(head)
        return if (named) headlinersFromTitle(head) else emptyList()
    }
}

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
