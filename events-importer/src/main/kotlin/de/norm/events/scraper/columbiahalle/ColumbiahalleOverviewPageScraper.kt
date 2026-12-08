package de.norm.events.scraper.columbiahalle

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.parseTextCancellation
import de.norm.events.scraper.performersBilledWith
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure HTML parser for Columbiahalle Berlin's `/veranstaltungen.html` programme.
 *
 * The Contao event list renders the whole programme as one flat, chronological stream of two
 * node kinds inside `.mod_eventlist`: a `.eventlist_monat` heading ("August 2026") then the
 * `.eventlist_event` cards of that month. A card states only weekday and day of month, so the
 * heading supplies month and year — the stream is walked in document order with the current
 * [YearMonth] carried along.
 *
 * Each card is self-contained: the act (`h2`), up to two `h3` lines — a tour name, a support
 * line, or both, the support line second (#1953) — an optional `p.teaser` line, the
 * booking agency (`.veranstalter`), `Einlass`/`Beginn` times (`.zeit`), `VVK`/`AK` prices
 * (`.preis`), a ticket-shop link, a poster, an optional `.stoerer` status sticker ([cardStatus]), and the
 * untruncated blurb in the collapsed `.bandinfo` panel — no detail page is fetched (the
 * "Kalender-Eintrag" links serve an iCal file, not HTML).
 *
 * The listing has no category. A blurb that calls the act comedians types the night COMEDY, and
 * a `Live mit <names>` line then bills those names, not the show's title (`Bratwurst & Baklava`, #3767).
 *
 * **Boxing is dropped** (`docs/EVENT_SCOPE.md` §3.1): a boxing night would default to `CONCERT`. The title, an `h3` line or
 * the teaser naming the sport is the cue ([BOXING], #6179). The blurb is not read, because "Boxen" also means loudspeakers.
 *
 * @see ColumbiahalleWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.columbiahalle.berlin/veranstaltungen.html">Columbiahalle programme</a>
 */
class ColumbiahalleOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all event cards from the programme page, in listing order.
     *
     * @param baseUrl the URL the document was fetched from, for poster paths and the per-event anchor URL.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val nodes = document.select(".mod_eventlist .eventlist_monat, .mod_eventlist .eventlist_event")
        logger.info { "Found ${nodes.count { it.hasClass(EVENT_CLASS) }} event card(s) on Columbiahalle overview" }

        var month: YearMonth? = null
        val events = mutableListOf<ScrapedEvent>()

        @Suppress("TooGenericExceptionCaught") // Intentional: skip individual malformed cards without aborting the whole import
        for (node in nodes) {
            if (node.hasClass(MONTH_HEADING_CLASS)) {
                // A heading that doesn't parse voids the month rather than carrying the previous one forward,
                // which would silently file a whole month under the wrong date.
                month = parseGermanYearMonth(node.text())
                if (month == null) logger.warn { "Unparseable month heading '${node.text()}', skipping its events" }
            } else {
                try {
                    parseCard(node, month, baseUrl)?.let(events::add)
                } catch (e: Exception) {
                    logger.warn(e) { "Failed to parse event card, skipping" }
                }
            }
        }
        return events
    }

    /** Each card's blurb by `sourceId`, in whichever language the page is in. */
    fun descriptions(document: Document): Map<String, String?> =
        document
            .select(".mod_eventlist .eventlist_event")
            .mapNotNull { card -> eventId(card)?.let { "${EventSource.COLUMBIAHALLE.sourceIdPrefix}$it" to card.selectFirst(".bandinfo")?.descriptionText() } }
            .toMap()

    private fun eventId(card: Element): String? = EVENT_ID_PATTERN.find(card.selectFirst("div.event_inhalt")?.id().orEmpty())?.groupValues?.get(1)

    /**
     * Parses one `.eventlist_event` card into a [ScrapedEvent], or `null` without the Contao event
     * id, a title, or a resolvable date, or for a boxing night.
     */
    private fun parseCard(
        card: Element,
        month: YearMonth?,
        baseUrl: String
    ): ScrapedEvent? {
        val eventId = eventId(card)
        if (eventId == null) {
            logger.warn { "Event card without a Contao event id, skipping" }
            return null
        }
        val cleanedTitle = card.textAt("h2")?.let(::cleanEventTitle) ?: return null
        val title = cleanedTitle.text

        val eventDate = month?.let { resolveDayOfMonth(card.textAt(".event_datum_tag"), it) }
        if (eventDate == null) {
            logger.warn { "No date resolved for '$title' (event $eventId), skipping" }
            return null
        }

        // The tour name is the subtitle; the artists read every line, so a support line in the second
        // `h3` is billed (#1953).
        val subtitleLines = card.select("h3").map { it.text().trim() }.filter { it.isNotBlank() }
        val teaser = card.textAt("p.teaser")
        if ((listOf(title) + subtitleLines + listOfNotNull(teaser)).any { BOXING.containsMatchIn(it) }) {
            logger.info { "Skipping boxing night '$title' (event $eventId)" }
            return null
        }
        val subtitle = subtitleLines.firstOrNull()
        val times = card.textAt(".zeit").orEmpty()
        val sticker = card.textAt(".stoerer").orEmpty()
        val description = card.selectFirst(".bandinfo")?.descriptionText()
        val titleType = inferConcertVenueType(title)
        val eventType = if (titleType == EventType.CONCERT.name && description.orEmpty().contains(COMEDIAN_CUE)) EventType.COMEDY.name else titleType
        val (presale, boxOffice, priceNote) = parsePrices(card)

        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            eventType = eventType,
            eventDate = eventDate,
            doorsTime = labelledClock(times, DOORS_LABELS),
            startTime = labelledClock(times, START_LABELS),
            imageUrl = parseImageUrl(card, baseUrl),
            // No per-event page; the venue's own iCal export keys the event on the same Contao id and
            // points back at this listing anchor.
            sourceUrl = resolveUrl(baseUrl, "#$EVENT_ID_PREFIX$eventId"),
            sourceId = "${EventSource.COLUMBIAHALLE.sourceIdPrefix}$eventId",
            ticketUrl = card.hrefAt(".tickets a"),
            pricePresale = presale,
            priceBoxOffice = boxOffice,
            priceNote = priceNote,
            soldOut = sticker.contains(SOLD_OUT_TEXT, ignoreCase = true) || cleanedTitle.soldOut,
            status = cardStatus(sticker, teaser, eventDate),
            // A relocation sticker names the new house: "in das huxleys verlegt".
            statusNote = sticker.ifBlank { null },
            artists = billedArtists(title, subtitleLines, teaser, titleType, eventType),
            promoters = listOfNotNull(card.textAt(".veranstalter a"))
        )
    }

    /**
     * The status the sticker states, else a notice in the teaser line. Bleachers' second night said "nicht
     * stattfinden wird" in its teaser, under a sticker that read only "Zusammengelegt mit dem 09.11." (#5084).
     */
    private fun cardStatus(
        sticker: String,
        teaser: String?,
        eventDate: LocalDate
    ): String =
        parseEventStatus(sticker).takeUnless { it == EventStatus.SCHEDULED.name }
            ?: parseTextCancellation(teaser, eventDate)
            ?: EventStatus.SCHEDULED.name

    /**
     * The acts a card bills. The `p.teaser` line carries a notice, a credit or a billing: a support
     * line in it ("Special Guest: Rogers") is read like the `h3` one, and the shared parser skips
     * the rest. On a card with no `h3`, a teaser that is a bare comma list is the bill itself and
     * the title is the event's name (`Unity` over `VNV Nation, IAMX, Northern Lite, Zeromancer`, #2266).
     * A title that lists its acts after a quoted motto bills that list ([titleBill]).
     * A comedy or show card's `Live mit <names>` line bills those names. Otherwise the [titleType]
     * decides, so a comedy card that names its comedians in the title still bills them.
     */
    private fun billedArtists(
        title: String,
        subtitleLines: List<String>,
        teaser: String?,
        titleType: String,
        eventType: String
    ): List<ScrapedArtist> {
        val listed = if (titleType == EventType.CONCERT.name) titleBill(title) else emptyList()
        val bill = teaser?.takeIf { subtitleLines.isEmpty() && BARE_BILL.matches(it) }
        val billedWith =
            subtitleLines
                .takeIf { eventType == EventType.COMEDY.name || eventType == EventType.SHOW.name }
                ?.firstNotNullOfOrNull { line -> performersBilledWith(line).ifEmpty { null } }
        val artists =
            when {
                billedWith != null -> {
                    billedWith
                }

                bill != null -> {
                    bill
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotBlank() && !isNonArtistName(it) }
                        .map { ScrapedArtist(name = it) }
                }

                listed.isNotEmpty() -> {
                    listed
                }

                else -> {
                    buildArtistsForEventType(title, (subtitleLines + listOfNotNull(teaser)).joinToString("\n"), titleType)
                }
            }
        return artists.distinctBy { it.name.lowercase() }
    }

    /**
     * The acts of a title that lists them after a quoted motto, one per spaced hyphen: `Electric Kingdom! „ORIGINAL PLAYERS“ -
     * Westbam - Mr X & Mr Y - …` (event 15371). A duo keeps its `&`, and a trailing `und vielen mehr!` names nobody.
     */
    private fun titleBill(title: String): List<ScrapedArtist> {
        val acts =
            MOTTO_THEN_LIST
                .find(title)
                ?.groupValues
                ?.get(1)
                ?.replace(AND_MANY_MORE, "")
                ?.split(LIST_SEPARATOR)
                ?.map { it.trim() }
                .orEmpty()
        return if (acts.size <
            MIN_LISTED_ACTS
        ) {
            emptyList()
        } else {
            acts.filterNot { it.isBlank() || isNonArtistName(it) }.map { ScrapedArtist(name = it, titleDerived = true) }
        }
    }

    /** The card's day-of-month text against the month heading, or `null` when not a valid day. */
    private fun resolveDayOfMonth(
        dayText: String?,
        month: YearMonth
    ) = dayText
        ?.trim()
        ?.toIntOrNull()
        ?.takeIf { it in 1..month.lengthOfMonth() }
        ?.let(month::atDay)

    /** The card's poster path (a site-relative `files/BilderCache/…`) against the listing URL. */
    private fun parseImageUrl(
        card: Element,
        baseUrl: String
    ): String? {
        val src =
            card
                .selectFirst(".event_image img")
                ?.attr("src")
                ?.blankToNull() ?: return null
        return runCatching { resolveUrl(baseUrl, src) }.getOrNull()
    }

    /**
     * Splits the `.preis` block into presale, box-office and a free-form note. The amounts are
     * `<br>`-separated `LABEL: <amount> €` lines in the first paragraph — `AK` (Abendkasse) is box
     * office, `VVK` (Vorverkauf) presale. The note captures what the two numbers cannot: the "zzgl.
     * Gebühr" (plus booking fee) footnote in `p.small`, and `ab`-qualified tiered prices where the
     * amount is only the cheapest ticket — `ab 74,99 €` as a flat presale price would read as the
     * actual price. With either qualifier the whole block text is kept verbatim as the note.
     */
    private fun parsePrices(card: Element): Triple<BigDecimal?, BigDecimal?, String?> {
        val block = card.selectFirst(".preis") ?: return Triple(null, null, null)
        val valueLines = block.select("p:not(.small)").flatMap { it.textLines() }
        val prices = parseLabelledPrices(valueLines.joinToString("\n"))

        val feeNote = block.textAt("p.small")
        val hasFromPrice = prices.fromPrice || valueLines.any { FROM_PRICE_TYPO.containsMatchIn(it) }
        val note = block.text().trim().takeIf { it.isNotBlank() && (feeNote != null || hasFromPrice) }

        return Triple(prices.presale, prices.boxOffice, note)
    }

    private companion object {
        /** The blurb's word for a comedy act: "Die beiden Comedians und Freunde …". */
        val COMEDIAN_CUE = Regex("""\bcomedian(?:s|in|innen)?\b""", RegexOption.IGNORE_CASE)

        /** Boxing as a word, out of scope like every sport: "Profi und AMA Boxen in einer Mixfightshow". */
        val BOXING = Regex("""\b(?:boxen|boxing|boxkampf)\b""", RegexOption.IGNORE_CASE)

        /** Two or more names in a comma list, with no label, date or figure among them. */
        val BARE_BILL = Regex("""[^:\d,]+(?:,[^:\d,]+)+""")

        /** A quoted motto, then the list after its spaced hyphen. */
        val MOTTO_THEN_LIST = Regex("""[„“"][^„“”"]+[“”"]\s+-\s+(.+)$""")
        val LIST_SEPARATOR = Regex("""\s+-\s+""")
        val AND_MANY_MORE = Regex("""\s+und\s+viele[n]?\s+mehr\s*!*$""", RegexOption.IGNORE_CASE)

        /** The fewest acts that make a list; a quoted album and a tour name are two parts at most. */
        const val MIN_LISTED_ACTS = 3

        /** Class marking a `.eventlist_monat` month heading in the event stream. */
        private const val MONTH_HEADING_CLASS = "eventlist_monat"

        /** Class marking a `.eventlist_event` card in the event stream. */
        private const val EVENT_CLASS = "eventlist_event"

        /** The `id` prefix Contao puts on each card's content div (`event_9743`). */
        private const val EVENT_ID_PREFIX = "event_"

        /** The Contao event id on `div.event_inhalt` — the event's only stable identity. */
        private val EVENT_ID_PATTERN = Regex("""^$EVENT_ID_PREFIX(\d+)$""")

        /** The `.stoerer` sticker text marking a sold-out show (rendered in either case). */
        private const val SOLD_OUT_TEXT = "ausverkauft"

        /**
         * The venue's own typo for the `ab` (from) qualifier, `VVK: an 15,00 €`. It only decides
         * whether the raw text is kept as a note, so a false match costs a redundant note at most.
         */
        private val FROM_PRICE_TYPO = Regex("""\ban\s*\d""", RegexOption.IGNORE_CASE)
    }
}

/**
 * Parses a German month heading ("August 2026", "März 2027") into a [YearMonth], or `null` —
 * the only place the programme states a month and a year at all.
 */
private fun parseGermanYearMonth(text: String): YearMonth? = dateOrNull { YearMonth.parse(text.trim(), GERMAN_MONTH_HEADING_FORMATTER) }

private val GERMAN_MONTH_HEADING_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMMM yyyy", Locale.GERMAN)
