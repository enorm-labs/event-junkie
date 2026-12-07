package de.norm.events.scraper.radialsystem

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FOUR_DIGIT_CLOCK
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.collapseExhibitionRuns
import de.norm.events.scraper.cssUrlValue
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.forChildren
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate

/**
 * Pure parser for the Radialsystem calendar (`/de/programm/programm/`). The page holds two views of the same programme: the
 * `Produktionen` grid, one `.events-widget-item` per production with its poster, and the `Kalender` list, one `div.wrapper`
 * per performance. Each list row links its production page with `?date=<epoch>`, and carries the date, the start, the room,
 * the venue's format tags, the ticket link and the text in a collapsible block. The date comes from the visible date block;
 * the grid gives the poster by production page.
 */
class RadialsystemOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        url: String
    ): List<ScrapedEvent> {
        val posters = posters(document, url)
        return document
            .select("div.wrapper:has(> div.event-list-entry)")
            .parseListing(logger, "Radialsystem calendar row", url = url) { parseRow(it, posters) }
            .withoutFestivalPointers()
            .collapseExhibitionRuns { "$PREFIX${lastPathSegment(productionPage(it.sourceUrl))}" }
    }

    /**
     * The text of each row of the English calendar (`/en/programm/programm/`), keyed by the `sourceId` the German page gives
     * the same row (#5836). The English page has the same markup, production slugs and date block, so the full parse
     * rebuilds each key; its English format tags change only the type and the scope, which the keys ignore.
     */
    fun descriptions(document: Document): Map<String, String?> = scrape(document, document.location()).associate { it.sourceId to it.description }

    /**
     * A row that links a festival page (`/de/festivals/<slug>/`) points at the festival on each of its days. It drops on a
     * day that lists an event of that festival on its own (EVENT_SCOPE.md §3.6), and stays as the festival on a day that lists none.
     */
    private fun List<ScrapedEvent>.withoutFestivalPointers(): List<ScrapedEvent> {
        val (pointers, events) = partition { isFestivalPage(it.sourceUrl) }
        val kept =
            pointers.filterNot { pointer ->
                val key = festivalKey(pointer.title) ?: return@filterNot false
                events.any { it.eventDate == pointer.eventDate && key in "${it.title} ${it.subtitle.orEmpty()}".lowercase() }
            }
        if (kept.size < pointers.size) logger.info { "Dropped ${pointers.size - kept.size} Radialsystem festival pointer(s) beside the festival's own events" }
        return filter { !isFestivalPage(it.sourceUrl) || it in kept }
    }

    private fun posters(
        document: Document,
        url: String
    ): Map<String, String> =
        document
            .select(".events-widget-item")
            .mapNotNull { item ->
                val page = item.selectFirst("h1 a[href]")?.absUrl("href").blankToNull() ?: return@mapNotNull null
                val poster = cssUrlValue(item.selectFirst(".hover-odd[style]")?.attr("style")) ?: return@mapNotNull null
                productionPage(page) to resolveUrl(url, poster)
            }.toMap()

    private fun parseRow(
        row: Element,
        posters: Map<String, String>
    ): ScrapedEvent? {
        val tags = row.select(".the-format span.tag").map { it.text().trim().lowercase() }
        val title = row.textAt(".the-name h1")
        val subtitle = row.textAt(".the-name h6")
        val page = row.selectFirst(".the-name a[href]")?.absUrl("href").blankToNull()
        val date = row.selectFirst(".the-date .to-desktop")?.let(::date)
        if (title == null || page == null || date == null) {
            logger.warn { "Radialsystem row without a title, page or date ($title, $page), skipping" }
            return null
        }
        val festivalPage = isFestivalPage(page)
        if (isDropped(tags, title, subtitle, festivalPage)) return null
        val start =
            parseTime(
                row
                    .textAt(".the-date .to-desktop .special")
                    ?.replace(CLOCK_SUFFIX, "")
                    ?.replace(CLOCK_PREFIX, "")
                    ?.trim()
            )
        val ticketLine = row.textAt(".the-ticket")
        val formatType = if (festivalPage) null else subtitleType(tags, subtitle)
        val type = if (festivalPage) EventType.FESTIVAL else formatType ?: eventType(tags)
        val event =
            ScrapedEvent(
                title = title,
                subtitle = subtitle,
                description = description(row),
                eventType = type.name,
                typeIsFallback = !festivalPage && formatType == null && tags.none { it in TYPED_TAGS },
                eventDate = date,
                startTime = start,
                room = row.textAt(".the-date .to-desktop .location"),
                imageUrl = posters[productionPage(page)],
                sourceUrl = page,
                sourceId = "$PREFIX${lastPathSegment(productionPage(page))}-$date-${start?.format(FOUR_DIGIT_CLOCK).orEmpty()}",
                ticketUrl =
                    row
                        .selectFirst(".the-ticket a[href]")
                        ?.absUrl("href")
                        .blankToNull()
                        ?.takeIf { TICKET.containsMatchIn(ticketLine.orEmpty()) },
                soldOut = SOLD_OUT.containsMatchIn(ticketLine.orEmpty()),
                free = hasFreeEntryPhrase(ticketLine),
                status =
                    listOfNotNull(ticketLine, row.textAt(".the-date .to-desktop .extra")).map(::parseEventStatus).firstOrNull {
                        it != EventStatus.SCHEDULED.name
                    } ?: EventStatus.SCHEDULED.name,
                artists = artists(type, title, subtitle)
            )
        return if (FAMILY_FORMAT in tags) event.forChildren(FAMILY_FORMAT_LABEL) else event.forChildrenIf(childrensShowPhrase(title, subtitle))
    }

    /** A row out of scope: the Berlinale's talent programme, a series' resting room, or a workshop that is no festival page. */
    private fun isDropped(
        tags: List<String>,
        title: String,
        subtitle: String?,
        festivalPage: Boolean
    ): Boolean =
        TRADE_PROGRAMME.containsMatchIn(title) ||
            COMPANION_ROOM.containsMatchIn(subtitle.orEmpty()) ||
            (!festivalPage && isOutOfScope(tags, title, subtitle))

    /** The visible date block: `<span class="mday">03</span> <span class="month">12</span> <span class="year">2026</span>`. */
    private fun date(block: Element): LocalDate? {
        val day = block.textAt(".mday")?.toIntOrNull()
        val month = block.textAt(".month")?.toIntOrNull()
        val year = block.textAt(".year")?.toIntOrNull()
        if (day == null || month == null || year == null) return null
        return dateOrNull { LocalDate.of(year, month, day) }
    }

    private fun description(row: Element): String? {
        val block = row.selectFirst(".the-icon a[data-trig]")?.attr("data-trig").blankToNull() ?: return null
        return row.selectFirst("[id=$block] .richtext")?.descriptionText()
    }

    /**
     * The acts of a festival concert whose title is a bill split by `//` (`Sarah Davachi // Ellen Arkbro`, subtitle `CTM Festival 2026`).
     * A part of more than [MAX_ACT_WORDS] words describes a set, not an act. Any other title names a work or a programme.
     */
    private fun artists(
        type: EventType,
        title: String,
        subtitle: String?
    ): List<ScrapedArtist> =
        if (type == EventType.CONCERT && isFestivalBill(title, subtitle)) {
            title
                .split(BILL_BREAK)
                .map { it.trim() }
                .filter { it.split(' ').size <= MAX_ACT_WORDS }
                .flatMap { headlinersFromTitle(it, splitOnSlash = false) }
        } else {
            emptyList()
        }

    companion object {
        private val PREFIX = EventSource.RADIALSYSTEM.sourceIdPrefix
        private const val FAMILY_FORMAT = "familienformat"
        private const val FAMILY_FORMAT_LABEL = "Familienformat"
        private const val MAX_ACT_WORDS = 4
        private val BILL_BREAK = Regex("""\s+//\s+""")
        private val TICKET = Regex("""\btickets?\b|abendkasse""", RegexOption.IGNORE_CASE)

        // The start as the German page prints it (`20:00 Uhr`, `ab 20:00 Uhr`) and the English one (`20:00 h`, `from 20:00 h`).
        private val CLOCK_SUFFIX = Regex("""\s*(?:Uhr|h)\s*$""", RegexOption.IGNORE_CASE)
        private val CLOCK_PREFIX = Regex("""^\s*(?:ab|from)\s+""", RegexOption.IGNORE_CASE)
        private val SOLD_OUT = Regex("""ausverkauft""", RegexOption.IGNORE_CASE)
        private val STAGED = setOf("tanz", "performance", "performance / tanz", "musiktheater")
        private val MUSIC = setOf("konzert", "konzerte", "musik")
        private val TALK = setOf("lesung", "gespräch", "panel")
        private val EXHIBITION = setOf("ausstellung", "installation")
        private val TYPED_TAGS = STAGED + MUSIC + TALK + EXHIBITION + setOf("festival", "film", "party")

        /** A lecture performance or a presentation is a talk (EVENT_SCOPE.md §2): `Lecture Performance mit …`, events 16897, 16881. */
        private val TALK_SUBTITLE = Regex("""\blecture\b|\bpräsentationen?\b|\bvortr(?:ag|äge)\b""", RegexOption.IGNORE_CASE)

        /** A listening session plays recordings, so no type fits (event 16901). */
        private val LISTENING_SUBTITLE = Regex("""\blistening session\b""", RegexOption.IGNORE_CASE)

        /** The Berlinale's talent programme for film professionals: talks and workshops, a conference (EVENT_SCOPE.md §3.3, event 16894). */
        private val TRADE_PROGRAMME = Regex("""\bberlinale talents\b""", RegexOption.IGNORE_CASE)

        /** A room open beside a series, for tea and rest, performs nothing (EVENT_SCOPE.md §3.2, `LA PALABRE Space`, event 16870). */
        private val COMPANION_ROOM = Regex("""\bresting room\b""", RegexOption.IGNORE_CASE)

        /** A workshop or an embodied-practice session, taken part in rather than watched. */
        private val PARTICIPATION_TITLE = Regex("""workshop|embodied practice""", RegexOption.IGNORE_CASE)

        private val YEAR = Regex("""\b(?:19|20)\d{2}\b""")
        private val FESTIVAL_WORD = Regex("""\bfestival\b""", RegexOption.IGNORE_CASE)
        private val SPACES = Regex("""\s+""")

        private fun isFestivalPage(url: String): Boolean = "/festivals/" in url

        /**
         * A festival's name as its own events quote it: `CTM Festival 2026` is `ctm`, `Heroines of Sound 2026` is `heroines of sound`.
         * A motto after a colon goes: `CTM Festival 2027: Process...ing` is `ctm` too (event 16880).
         */
        fun festivalKey(title: String): String? =
            title
                .substringBefore(':')
                .replace(YEAR, " ")
                .replace(FESTIVAL_WORD, " ")
                .replace(SPACES, " ")
                .trim()
                .lowercase()
                .blankToNull()

        private fun isFestivalBill(
            title: String,
            subtitle: String?
        ): Boolean = subtitle != null && isFestivalTitle(subtitle) && BILL_BREAK.containsMatchIn(title)

        /** The production page a performance link names, without its `?date=` query. */
        fun productionPage(url: String): String = url.substringBefore('?')

        /**
         * The type a subtitle names, which wins over the tags but not over an explicit `Konzert`: a lecture performance is
         * tagged `Performance`, a listening session `Musik`.
         */
        private fun subtitleType(
            tags: List<String>,
            subtitle: String?
        ): EventType? =
            when {
                subtitle == null || tags.any { it == "konzert" || it == "konzerte" } -> null
                LISTENING_SUBTITLE.containsMatchIn(subtitle) -> EventType.OTHER
                TALK_SUBTITLE.containsMatchIn(subtitle) -> EventType.READING
                else -> null
            }

        /**
         * The venue's tags decide the type (EVENT_SCOPE.md §1). An explicit `Konzert` wins over a staged tag, since
         * `Konzert, Performance` bills a concert; `Musik` beside a staged tag is a piece with live music.
         */
        fun eventType(tags: List<String>): EventType =
            when {
                "festival" in tags -> EventType.FESTIVAL
                tags.any { it == "konzert" || it == "konzerte" } -> EventType.CONCERT
                tags.any { it in STAGED } -> EventType.SHOW
                "musik" in tags -> EventType.CONCERT
                tags.any { it in TALK } -> EventType.READING
                "film" in tags -> EventType.SCREENING
                tags.any { it in EXHIBITION } -> EventType.EXHIBITION
                "party" in tags -> EventType.PARTY
                else -> EventType.SHOW
            }

        /**
         * A workshop drops (EVENT_SCOPE.md §3.2): the `Workshop` tag alone, or beside another tag when the title or the
         * subtitle names a workshop. A festival row keeps its workshops among its other formats.
         */
        fun isOutOfScope(
            tags: List<String>,
            title: String,
            subtitle: String?
        ): Boolean {
            if ("workshop" !in tags || "festival" in tags) return false
            return tags.all { it == "workshop" } || PARTICIPATION_TITLE.containsMatchIn("$title ${subtitle.orEmpty()}")
        }
    }
}
