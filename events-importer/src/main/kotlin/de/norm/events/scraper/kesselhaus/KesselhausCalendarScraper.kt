package de.norm.events.scraper.kesselhaus

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.LINE_BREAK_TAG
import de.norm.events.scraper.LabelledPrices
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cssUrlValue
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.descriptionTextOf
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.movedHere
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseRelocation
import de.norm.events.scraper.resolveRelocation
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.stripFriendsTail
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.text.Normalizer
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Pure parser for the Kesselhaus calendar, an Angular app that server-renders a window of months per page.
 *
 * `/de/calendar?part=2027-02` shows the months around its centre, January to March (#7375). Each card is a
 * `div.item[data-id]` with the category label and the cover. Everything else is in the page's `serverApp-state` transfer state:
 * one `events/content$query` result per month, whose events carry the room, the start in UTC, the notes, the topics and the
 * `{}`-prefixed titles per language. The event's own page adds the tickets, from its `meta:base` document, the text, as
 * `text` blocks in its `body:de` document, and the promoter a `Website <promoter>` link names.
 * Past cards are dropped here, sparing their event pages, and so is a night closed to the public.
 */
class KesselhausCalendarScraper(
    private val room: KesselhausRoom,
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val state = TransferState.of(document)
        if (state == null) {
            logger.warn { "Kesselhaus calendar page has no transfer state, skipping it" }
            return emptyList()
        }
        val today = LocalDate.now(clock)
        val cards = document.select(CARD).distinctBy { it.attr("data-id") }
        if (cards.isNotEmpty() && cards.none { state.meta(it.attr("data-id"), "base") != null }) {
            logger.warn { "Kesselhaus calendar shows ${cards.size} card(s) and its transfer state holds none of them, so the page layout changed" }
        }
        return cards
            .mapSkippingFailures(logger, "Kesselhaus calendar card") { card -> parseCard(card, state, baseUrl) }
            .filterNot { it.eventDate.isBefore(today) }
    }

    /**
     * The page after [document]: the window centred half the span of its cards' months past its last one. A page showed five
     * months and now shows three (#7375), so the span gives the step: a five-month span steps three, a
     * three-month span two. A month without cards only shortens the step, and the walk drops the events two windows share.
     * Null once a page shows no card at all, which is where the programme ends.
     */
    fun nextPage(
        document: Document,
        url: String
    ): String? {
        val months =
            document
                .select(CARD)
                .mapNotNull { runCatching { YearMonth.parse(it.attr("data-part")) }.getOrNull() }
        val first = months.minOrNull() ?: return null
        val last = months.max()
        val span = first.until(last, ChronoUnit.MONTHS) + 1
        return "${url.substringBefore('?')}?part=${last.plusMonths(span / 2 + 1)}"
    }

    /**
     * The event's own page read onto [event]; null when it adds nothing. The page's tickets give the prices and the ticket
     * link, which the calendar no longer carries (#7375), and mark a gala for invited guests only (#4422).
     */
    fun readKesselhausEventPage(
        event: ScrapedEvent,
        document: Document
    ): KesselhausEventPage? {
        val tickets =
            TransferState
                .of(document)
                ?.meta(eventId(event), "base")
                ?.path("tickets")
                ?.toList()
                .orEmpty()
        val enriched = enrich(event, document)
        if (enriched == null && tickets.isEmpty()) return null
        val base = enriched ?: event
        return KesselhausEventPage(
            event =
                base.copy(
                    ticketUrl = ticketUrlOf(tickets) ?: base.ticketUrl,
                    pricePresale = TicketPrices.presale(tickets) ?: base.pricePresale,
                    priceBoxOffice = TicketPrices.boxOffice(tickets) ?: base.priceBoxOffice
                ),
            closedToPublic = isInvitationOnly(tickets, subtitle = null, pretitle = null)
        )
    }

    /**
     * The event's own text and the doors time it states, with the image from the page's JSON-LD; null when it has neither.
     * An untyped night whose text names a party is one: FITRIX's "Daytime Workout Party" (#4007).
     */
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val id = eventId(event)
        val state = TransferState.of(document)
        val texts = state?.bodyTexts(id).orEmpty().mapNotNull(::plainText)
        val promoters = state?.linkTitles(id).orEmpty().mapNotNull { creditedPromoter(it, event) }
        val image = document.jsonLdEvents().firstNotNullOfOrNull { it.schemaImageUrl() }
        if (texts.isEmpty() && image == null && promoters.isEmpty()) return null
        val text = texts.joinToString("\n\n").ifBlank { null }
        val doors = labelledClock(text, DOORS_LABELS)?.takeIf { start -> event.startTime?.let { start < it } == true }
        return event.copy(
            description = text ?: event.description,
            eventType = if (event.eventType == EventType.OTHER.name && PARTY_PROSE.containsMatchIn(text.orEmpty())) EventType.PARTY.name else event.eventType,
            imageUrl = image ?: event.imageUrl,
            doorsTime = doors ?: event.doorsTime,
            promoters = (event.promoters + promoters).distinct()
        )
    }

    private fun parseCard(
        card: Element,
        state: TransferState,
        baseUrl: String
    ): ScrapedEvent? {
        val id = card.attr("data-id")
        val base = state.meta(id, "base") ?: return null
        val venueSlug = base.stringOrNull("venue")?.substringAfterLast("//")
        if (venueSlug !in room.venueSlugs || base.path("active").asBoolean(true).not()) return null
        val text = state.meta(id, "de")
        val title = text?.stringOrNull("title")
        val start = base.stringOrNull("start")?.let(::berlinTime)
        if (title == null || start == null) {
            logger.warn { "Kesselhaus event $id has no title or start, skipping" }
            return null
        }
        val subtitle = text.stringOrNull("subtitle")
        val tickets = base.path("tickets").toList()
        if (isInvitationOnly(tickets, subtitle, text.stringOrNull("pretitle"))) {
            logger.debug { "Kesselhaus event $id ('$title') is closed to the public, skipping" }
            return null
        }
        val notes = base.path("notes").mapNotNull { it.asString("").substringAfterLast("//") }.toSet()
        val topics = base.path("topics").mapNotNull { it.asString("").substringAfterLast("//") }.toSet()
        val statusNote = subtitle?.takeIf { RELOCATED in notes || POSTPONED in notes }
        val category = card.textAt(".category")
        val ceilidh = CEILIDH.containsMatchIn(title)
        val eventType = if (ceilidh) EventType.CONCERT.name else eventTypeOf(title, category, topics)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle?.takeUnless { statusNote != null && leftRoom(statusNote, start.toLocalDate(), room) } ?: text.stringOrNull("pretitle"),
            eventType = eventType,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            imageUrl = card.selectFirst(".section-cover [style*=background-image]")?.attr("style")?.let { cssUrlValue(it, "background-image") },
            sourceUrl = "${baseUrl.substringBefore("/calendar")}/calendar/$id",
            sourceId = "${room.eventSource.sourceIdPrefix}$id",
            ticketUrl = ticketUrlOf(tickets),
            pricePresale = TicketPrices.presale(tickets),
            priceBoxOffice = TicketPrices.boxOffice(tickets),
            genre = genreOf(topics, eventType),
            soldOut = SOLD_OUT in notes,
            status = statusOf(notes),
            statusNote = statusNote,
            artists =
                if (ceilidh) {
                    ceilidhBand(subtitle)
                } else {
                    (
                        tributeBand(title, eventType)
                            ?: titleBill(title, subtitle, eventType).ifEmpty { subtitleBill(title, subtitle, eventType) }
                    ) + plusSupport(subtitle, eventType)
                }
        ).forChildrenIf(category?.takeIf { it.equals(CHILDRENS_CATEGORY, ignoreCase = true) })
    }

    /**
     * The acts a concert's subtitle bills when the title names none: the list after `mit` (#2851), or the one act before a
     * trailing `& Gäste` (#2888). `Tribute concert: In memory of Lemmy` is billed by `mit Motörblast & Nitrogods`. Only for
     * an empty bill, because beside a named act the same `mit` introduces a guest. A festival's line-up stays unbilled.
     */
    private fun subtitleBill(
        title: String,
        subtitle: String?,
        eventType: String
    ): List<ScrapedArtist> {
        val line = subtitle?.trim()
        if (eventType != EventType.CONCERT.name || line == null || isFestivalTitle(title)) return emptyList()
        val acts =
            SUBTITLE_BILL.find(line)?.let { splitSupportActs(it.groupValues[1]) }
                ?: SUBTITLE_ACT_AND_GUESTS.find(line)?.let { listOf(it.groupValues[1]) }
        return acts
            .orEmpty()
            .map(::stripArtistSuffix)
            .filterNot(::isNonArtistName)
            .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
    }

    /** The support acts of a subtitle that only lists them: `+ Dreamwake + Vianova` (event 7055), `+ Gouge Away`. */
    private fun plusSupport(
        subtitle: String?,
        eventType: String
    ): List<ScrapedArtist> {
        val line = subtitle?.trim().orEmpty()
        if (eventType != EventType.CONCERT.name || !line.startsWith("+")) return emptyList()
        return line
            .split('+')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isNonArtistName(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.SUPPORT) }
    }

    /**
     * A night filed as a concert but tagged as a party and not as a concert is a DJ night. A title that names a singer and
     * his band is a concert wherever it is filed: the calendar files `Boris Grebenshchikov und die Band Aquarium` under
     * `Party` and tags it `party` (event 17754, #6881). A night filed under `Weitere`
     * and tagged `spoken-word` is a talk, which EVENT_SCOPE.md §2 types a reading: Christoph Strasser's `Multimedia Vortrag`
     * (event 15052). So is a night filed under `Spoken Word` (event 21189). A musical under `Weitere` is a show (event 15290).
     */
    private fun eventTypeOf(
        title: String,
        category: String?,
        topics: Set<String>
    ): String {
        val type = mapEventType(category, CATEGORY_SYNONYMS) ?: EventType.OTHER.name
        return when {
            type in BAND_NIGHT_TYPES && NAMED_BAND_TITLE.containsMatchIn(title.trim()) -> EventType.CONCERT.name
            type == EventType.CONCERT.name && PARTY_TOPIC in topics && CONCERT_TOPIC !in topics -> EventType.PARTY.name
            type == EventType.OTHER.name && MUSICAL.containsMatchIn(title) -> EventType.SHOW.name
            type == EventType.OTHER.name && SPOKEN_WORD_TOPIC in topics -> EventType.READING.name
            else -> type
        }
    }

    /**
     * One text block as plain text. The CMS writes Markdown with a few HTML tags, and a block often ends in a
     * `#### Präsentiert von` heading over the sponsors' logos, which says nothing without them. Only the tags
     * it uses are removed, because a title such as `<Art of BLUE BLOOD>` is text in angle brackets. Not [htmlParagraphText] or
     * [descriptionTextOf]: they keep the `#### Präsentiert von` heading or join the Markdown's single line breaks into one line.
     */
    private fun plainText(raw: String): String? =
        decodeHtmlEntities(raw.replace(LINE_BREAK_TAG, "\n").replace(MARKUP_TAG, "").replace(BOLD, ""))
            .lines()
            .dropLastWhile { it.isBlank() || HEADING.containsMatchIn(it) }
            .joinToString("\n") { it.replaceFirst(HEADING, "") }
            .trim()
            .ifBlank { null }

    private fun statusOf(notes: Set<String>): String =
        when {
            CANCELLED in notes -> EventStatus.CANCELLED.name

            RELOCATED in notes -> EventStatus.RELOCATED.name

            // The note sits on the new date's row too, and the import's resolvePostponement turns that row back (#5099).
            POSTPONED in notes -> EventStatus.POSTPONED.name

            else -> EventStatus.SCHEDULED.name
        }

    private fun berlinTime(utc: String) = dateOrNull { Instant.parse(utc).atZone(BERLIN).toLocalDateTime() }

    /**
     * The calendar's prices. Each ticket entry has an amount `A` and a label `alt`, and the label is read when the amount is
     * empty (#3284). A labelled `alt` gives the price of its own kind, so `AK: 18 Euro | erm. 16 Euro` gives none for a
     * presale entry. An unlabelled one, `35,20 Euro inkl. Gebühren`, is the entry's own price. The presale entry's `AK:`
     * label is the box-office price when no box-office entry names one.
     */
    private object TicketPrices {
        fun presale(tickets: List<JsonNode>): BigDecimal? = tickets.price(PRESALE)

        fun boxOffice(tickets: List<JsonNode>): BigDecimal? = tickets.price(BOX_OFFICE) ?: tickets.ticket(PRESALE)?.altPrices()?.boxOffice

        private fun List<JsonNode>.ticket(type: String) = firstOrNull { it.stringOrNull("type")?.endsWith("//$type") == true }

        private fun List<JsonNode>.price(type: String): BigDecimal? =
            ticket(type)?.let { ticket -> ticket.stringOrNull("A")?.let { parsePriceValue("$it €") } ?: ticket.altPrice(type) }

        private fun JsonNode.altPrice(type: String): BigDecimal? {
            val labelled = altPrices() ?: return null
            return when {
                labelled.presale == null && labelled.boxOffice == null -> parsePriceValue(altText())
                type == BOX_OFFICE -> labelled.boxOffice
                else -> labelled.presale
            }
        }

        private fun JsonNode.altPrices(): LabelledPrices? = altText()?.let(::parseLabelledPrices)

        /** The `alt` label with a bare amount read as euros: `VVK: 39,90 inkl. Gebühren`. */
        private fun JsonNode.altText(): String? = stringOrNull("alt")?.replace(BARE_AMOUNT, "$1 €")
    }

    /**
     * Angular's serialised transfer state, JSON keyed by the store's document paths (`s:/events//<id>/meta:base/<stamp>`), which
     * older pages `&q;`-escape. The calendar holds the events as `events/content$query` results instead, one per month.
     */
    private class TransferState(
        private val documents: Map<String, JsonNode>
    ) {
        private val listed: Map<String, JsonNode> =
            documents
                .filterKeys { LISTING_QUERY in it }
                .values
                .flatMap { it.path("results").toList() }
                .associate { it.path("id").asString("") to it.path("doc") }

        /** The event's `meta:<part>` document: `base`, or a language such as `de`, from its own document or the calendar's result. */
        fun meta(
            id: String,
            part: String
        ): JsonNode? =
            documents.entries.firstOrNull { (key, _) -> key.contains("/events//$id/meta:$part/") }?.value
                ?: listed[id]?.let { doc -> if (part == "base") doc else localised(doc, part) }

        /** A result's `{}title`, `{}subtitle` and `{}pretitle` in [language], as the fields of one document. */
        private fun localised(
            doc: JsonNode,
            language: String
        ): JsonNode? {
            val fields =
                doc
                    .properties()
                    .filter { (key, value) -> key.startsWith(LOCALISED) && value.path(language).isString }
                    .associate { (key, value) -> key.removePrefix(LOCALISED) to value.path(language) }
            if (fields.isEmpty()) return null
            return SCRAPER_JSON.createObjectNode().apply { fields.forEach { (key, value) -> set(key, value) } }
        }

        /** The titles of the links on the event's page, such as `Website Landstreicher Konzerte` or `Facebook Event`. */
        fun linkTitles(id: String): List<String> =
            documents.entries
                .filter { (key, _) -> key.contains("/events//$id//links//") && key.contains("/meta:de/") }
                .mapNotNull { (_, meta) -> meta.stringOrNull("title") }

        fun bodyTexts(id: String): List<String> =
            documents.entries
                .filter { (key, _) -> key.contains("/events//$id/body:de/") }
                .flatMap { (_, body) -> body.findParents("type").filter { it.path("type").asString("") == "text" } }
                .mapNotNull { it.path("data").stringOrNull("desc") }

        companion object {
            private const val LISTING_QUERY = "/events/content\$query/"
            private const val LOCALISED = "{}"
            private val ESCAPE = Regex("&[aqslg];")
            private val UNESCAPED = mapOf("&a;" to "&", "&q;" to "\"", "&s;" to "'", "&l;" to "<", "&g;" to ">")

            fun of(document: Document): TransferState? {
                val root = document.selectFirst("script#serverApp-state")?.data()?.let(::parse) ?: return null
                return TransferState(
                    root.properties().associate { (key, value) ->
                        key to if (value.isString) SCRAPER_JSON.readTree(value.asString()) else value
                    }
                )
            }

            private fun parse(raw: String): JsonNode? =
                try {
                    SCRAPER_JSON.readTree(ESCAPE.replace(raw) { UNESCAPED.getValue(it.value) })
                } catch (_: JacksonException) {
                    null
                }
        }
    }

    companion object {
        /** An event card; a month's first card also has a `separator` twin with the same id and no content. */
        private const val CARD = "div.item[data-id][data-use=default]"
        private const val PARTY_TOPIC = "party"
        private val MUSICAL = Regex("""\bmusical\b""", RegexOption.IGNORE_CASE)
        private val PARTY_PROSE = Regex("""\bparty\b""", RegexOption.IGNORE_CASE)
        private const val CONCERT_TOPIC = "concerts"

        private const val SPOKEN_WORD_TOPIC = "spoken-word"
        private const val PRESALE = "ticket"
        private const val BOX_OFFICE = "box-office"
        private const val SOLD_OUT = "sold-out"
        private const val CANCELLED = "cancelled"
        private const val RELOCATED = "relocated"
        private const val POSTPONED = "postponed"

        private val MARKUP_TAG = Regex("""</?(?:h[1-6]|p|span|strong|em|b|i|u|div)(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE)
        private val BOLD = Regex("""\*\*""")
        private val HEADING = Regex("""^#{1,6}\s+""")

        /** An amount with cents in a ticket label that no currency follows; a whole number may be a date or a time. */
        private val BARE_AMOUNT = Regex("""(?<![\d.,])(\d+,\d{2})(?![\d.,]|\s*(?:€|eur))""", RegexOption.IGNORE_CASE)

        private val CEILIDH = Regex("""(?<!\p{L})ceilidh(?!\p{L})""", RegexOption.IGNORE_CASE)

        private val SUBTITLE_BILL = Regex("""^mit\s+(.+)""", RegexOption.IGNORE_CASE)

        /** One act and its unnamed guests, `Jonathan Blues Band & Gäste`; unsplit, because the act's own name can hold an `&`. */
        private val SUBTITLE_ACT_AND_GUESTS = Regex("""^(.+?)\s+(?:&|und)\s+(?:Gäste|Gaeste|Friends)$""", RegexOption.IGNORE_CASE)

        /** The calendar's category for children's shows, which are marked `for-children` (EVENT_SCOPE.md §3.5). */
        private const val CHILDRENS_CATEGORY = "Kinder"

        /** The calendar's category labels beyond the shared ones. */
        private val CATEGORY_SYNONYMS =
            mapOf(
                "kinder" to EventType.SHOW.name,
                "spoken word" to EventType.READING.name,
                "tanz" to EventType.SHOW.name,
                "theater" to EventType.SHOW.name,
                "weitere" to EventType.OTHER.name
            )
    }
}

private fun eventId(event: ScrapedEvent) = event.sourceUrl.substringAfterLast('/')

/** An event page read by [KesselhausCalendarScraper.readKesselhausEventPage]: the row it gives, and whether the night is closed to the public. */
class KesselhausEventPage(
    val event: ScrapedEvent,
    val closedToPublic: Boolean
)

/**
 * Whether [note] says the show left this row: it carries a move word and names neither this date nor [room] as where the show
 * went. The page shows its own notice there, so only [ScrapedEvent.statusNote] keeps the note (#5553). The import reads the
 * status by the same rules. A strapline beside a `postponed` mark is no notice and stays: moé's (event 7145).
 */
private fun leftRoom(
    note: String,
    eventDate: LocalDate,
    room: KesselhausRoom
): Boolean =
    MOVE_NOTICE.containsMatchIn(note) &&
        !movedHere(note, eventDate) &&
        resolveRelocation(EventStatus.RELOCATED.name, parseRelocation(note), room.venueName).first != EventStatus.SCHEDULED.name

/** A move notice's words; `verlegt` also matches inside `HOCHVERLEGT`. */
private val MOVE_NOTICE = Regex("""verschoben|verlegt|verlegung|postponed|relocated|moved""", RegexOption.IGNORE_CASE)

/**
 * The band of a ceilidh, which the subtitle names: `feat. Nightlark`. A ceilidh is a concert although the calendar files it
 * under `Tanz`: a band plays and the audience dances to it, as the audience sings at a sing-along (EVENT_SCOPE.md §2).
 * Its title names the night, so no act comes from it.
 */
private fun ceilidhBand(subtitle: String?): List<ScrapedArtist> =
    subtitle
        ?.trim()
        ?.let { CEILIDH_BAND.find(it) }
        ?.let { splitSupportActs(it.groupValues[1]) }
        .orEmpty()
        .filterNot(::isNonArtistName)
        .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }

private val CEILIDH_BAND = Regex("""^(?:feat\.?|featuring|mit)\s+(.+)""", RegexOption.IGNORE_CASE)

/**
 * The band a tribute concert's `<act> - <band>` title names, when the band's name holds an `&`: `Queen - Thunderbolt &
 * Lightning` bills `Thunderbolt & Lightning`, not `Queen - Thunderbolt` and `Lightning`. One word before the dash is the
 * act paid tribute to. A longer head is left to the shared split: `BAD COMPANY LEGACY – Dave Colwell & Robert Hart`.
 */
private fun tributeBand(
    title: String,
    eventType: String
): List<ScrapedArtist>? =
    TRIBUTE_BAND_TITLE
        .find(title.trim())
        ?.takeIf { eventType == EventType.CONCERT.name }
        ?.let { listOf(ScrapedArtist(name = it.groupValues[1], role = ArtistRole.HEADLINER)) }

/** `<act> - <band>`, one word before the dash and an `&` after it, which [tributeBand] bills unsplit. */
private val TRIBUTE_BAND_TITLE = Regex("""^\S+\s[-–]\s([^-–+,]+\s&\s[^-–+,]+)$""")

/**
 * The acts the title bills. A `Tribute to <act>` title names the act paid tribute to, not one on stage, so it bills none, and
 * the subtitle `mit Motörblast & Nitrogods` bills them (#6245).
 */
private fun titleBill(
    title: String,
    subtitle: String?,
    eventType: String
): List<ScrapedArtist> =
    when {
        TRIBUTE_TO_TITLE.containsMatchIn(title) -> emptyList()
        eventType == EventType.PARTY.name -> friendsHost(title)
        eventType == EventType.CONCERT.name && NAMED_BAND_TITLE.containsMatchIn(title.trim()) -> namedBand(title)
        else -> buildArtistsForEventType(stripFriendsTail(title), subtitle, eventType)
    }

private val TRIBUTE_TO_TITLE = Regex("""^\s*tribute\s+to\s+\S""", RegexOption.IGNORE_CASE)

/** The two acts of a `<act> und die Band <band>` title, the singer and his band, both headliners (#6881). */
private fun namedBand(title: String): List<ScrapedArtist> =
    NAMED_BAND_TITLE
        .find(title.trim())
        ?.destructured
        ?.let { (act, band) -> listOf(act, band) }
        .orEmpty()
        .map { ScrapedArtist(name = it.trim(), role = ArtistRole.HEADLINER) }

/**
 * `<act> und die Band <band>`, `<act> and his band <band>`: a band named after the word `band`. A bare `& Band` names no band,
 * and `the Band` can be a band's name, so neither matches.
 */
private val NAMED_BAND_TITLE =
    Regex("""^(\S.*?)\s+(?:und\s+(?:die|seine|ihre)|&\s+(?:die|seine|ihre|his|her)|and\s+(?:his|her))\s+band\s+(\S.*)$""", RegexOption.IGNORE_CASE)

/** The types a [NAMED_BAND_TITLE] retypes to a concert; a show or a reading with a band stays what it is. */
private val BAND_NIGHT_TYPES = setOf(EventType.CONCERT.name, EventType.PARTY.name)

/**
 * The act a party's `<act> & Friends …` title names: `NEELIX & Friends Showcase Berlin` bills `NEELIX` (#6852). Any other
 * party title bills none, because the calendar does not tell an act from a party series: `AVAION`, `Ständige Vertretung`.
 * The head stays unsplit, as an act's name can hold an `&`.
 */
private fun friendsHost(title: String): List<ScrapedArtist> =
    FRIENDS_HOST_TITLE
        .find(title.trim())
        ?.groupValues
        ?.get(1)
        ?.takeUnless(::isNonArtistName)
        ?.let { listOf(ScrapedArtist(name = it, role = ArtistRole.HEADLINER)) }
        .orEmpty()

private val FRIENDS_HOST_TITLE = Regex("""^(.+?)\s+(?:&|and|und)\s+Friends\b""", RegexOption.IGNORE_CASE)

/**
 * The styles a concert's or a festival's topics name. The venue tags other formats loosely: a book premiere carries
 * `world` beside `international` (event 13352, #4832), so a reading takes no genre from its topics.
 */
private fun genreOf(
    topics: Set<String>,
    eventType: String
): String? =
    topics
        .takeIf { eventType in MUSIC_TYPES }
        .orEmpty()
        .mapNotNull { GENRE_TOPICS[it] }
        .distinct()
        .joinToString(", ")
        .ifBlank { null }

private val MUSIC_TYPES = setOf(EventType.CONCERT.name, EventType.FESTIVAL.name)

/** The topics that name a style; the others name a format or a highlight. */
private val GENRE_TOPICS =
    mapOf(
        "blues" to "Blues",
        "world" to "World",
        "hip-hop" to "Hip-Hop",
        "rock-and-pop" to "Rock, Pop",
        "metal" to "Metal",
        "jazz" to "Jazz"
    )

/**
 * The promoter a `Website <name>` link names, when the name is no billed act of [event]: the page of a night a promoter books
 * links its site, `Website Landstreicher Konzerte` (event 7077), while `Website Nitrogods` is an act's.
 */
private fun creditedPromoter(
    linkTitle: String,
    event: ScrapedEvent
): String? {
    val name =
        WEBSITE_LINK
            .matchEntire(linkTitle.trim())
            ?.groupValues
            ?.get(1)
            ?.trim() ?: return null
    return name.takeUnless { candidate -> event.artists.any { actKey(it.name) == actKey(candidate) } }
}

/** A name folded for comparison: no case, accents or punctuation, and `oe` read as `o`, so `Motoerblast` is `Motörblast`. */
private fun actKey(name: String): String =
    Normalizer
        .normalize(name.lowercase(), Normalizer.Form.NFD)
        .replace(UMLAUT_SPELLING, "$1")
        .filter(Char::isLetterOrDigit)

private val WEBSITE_LINK = Regex("""(?i)website\s+(\S.*)""")

private val UMLAUT_SPELLING = Regex("""([aou])e""")
