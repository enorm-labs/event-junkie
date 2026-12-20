package de.norm.events.scraper.saalchen

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.CONCESSION_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.MYSQL_DATE_TIME
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.dropping
import de.norm.events.scraper.endOn
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseGermanShortDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitOnEmoji
import de.norm.events.scraper.splitSupportParts
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * Pure HTML parser for Säälchen's programme, from the Holzmarkt site's shared `/kalender` page.
 *
 * The calendar covers **the whole Holzmarkt site** — the Marktplatz flea markets and the
 * Holzmarkt 25 grounds too — so rows are filtered on the `.location` span and only `Säälchen`
 * is kept. Month tabs are in-page anchors, so one fetch carries the whole programme.
 *
 * Each `.views-row` embeds an **AddToCalendar** widget whose `<var class="atc_*">` values are
 * the machine-readable part. `atc_date_start` is a **UTC** timestamp, converted to
 * `Europe/Berlin`. `atc_description` holds a hand-typed `Datum / Einlass / Beginn / Ende /
 * Eintritt / Tickets` block then the prose — the source for times, price, and the ticket link
 * on a row without the `a.link-ticket` button (#2792). A dotted `Datum` (`23.11.2026`,
 * `10.03.27`) wins over `atc_date_start` when the two disagree, because the widget can name the
 * wrong day (see #3621). A `Datum` in any other shape (`19.-20. September 2026`,
 * `October 5, 2026`) leaves the widget's date in place. The row's
 * `.body-content` renders the same prose in full where `atc_description` holds only its first
 * paragraph, so the description comes from there; a festival names its acts there in one
 * sentence ending `mit: <acts>.` (`Das diesjährige Line-up verspricht musikalische Vielfalt
 * mit: Catch The Young, Bongjeingan, kimseungjoo und Chang Kiha.`), read as the line-up (#1584). A party
 * lists its acts under `Live:` and `DJs:` heading lines instead, one emoji bullet each. An emoji frame
 * around the title goes. A row whose title links no `/veranstaltung/` page, such as a programme PDF, keeps the calendar as its
 * link and is keyed on its date and title (#6095).
 *
 * @see SaalchenWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.holzmarkt.com/kalender">Holzmarkt calendar</a>
 */
class SaalchenOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every Säälchen row from the shared calendar, one [ScrapedEvent] per row.
     *
     * @param baseUrl the URL the document was fetched from, for the `/veranstaltung/<slug>` links
     * and the relative poster paths, and the source link of a row that links no event page.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val rows = document.select(".views-row:has(article.node-event)")
        val ours = rows.filter { it.textAt(".location")?.equals(VENUE_LOCATION, ignoreCase = true) == true }
        logger.info { "Found ${ours.size} Säälchen row(s) among ${rows.size} on the Holzmarkt calendar" }

        return ours.mapSkippingFailures(logger, "Säälchen calendar row") { row ->
            parseRow(row, baseUrl)
        }
    }

    /** Parses one `.views-row` into a [ScrapedEvent], or `null` without link, title or date. */
    private fun parseRow(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val href = row.hrefAt("h2 a") ?: row.selectFirst("h2 a[href]")?.attr("abs:href")
        if (href.isNullOrBlank()) return null
        val linkedUrl = resolveUrl(baseUrl, href)
        val slug = eventPageSlug(linkedUrl, baseUrl)
        val rowLabel = slug ?: linkedUrl

        val cleanedTitle = row.textAt("h2 a span")?.let { cleanEventTitle(it) }
        // `🖤 ☠️ 🌼 CUMBIA FEST BERLIN - DÍA DE LOS MUERTOS 🌼 ☠️ 🖤`: the emoji frame decorates the name.
        val title = cleanedTitle?.text?.replace(EMOJI_FRAME, "")?.ifBlank { cleanedTitle.text }
        if (title.isNullOrBlank()) {
            logger.warn { "Säälchen row '$rowLabel' has no title, skipping" }
            return null
        }
        val notice = parseNotice(row)
        val eventDate = resolveDate(rowLabel, parseUtcStartDate(row.textAt("var.atc_date_start")), parseLabelledDate(notice[DATE_LABEL]))
        if (eventDate == null) {
            logger.warn { "Säälchen row '$rowLabel' has no parseable start date, skipping" }
            return null
        }
        val (sourceUrl, sourceId) = rowLink(slug, linkedUrl, baseUrl, eventDate, title)

        val category = row.textAt(".event-category")
        val eventType = mapEventType(category) ?: inferConcertVenueType(title)
        val entrance = notice[ENTRANCE_LABEL]
        val description = parseDescription(row)
        val startTime = parseNoticeTime(notice[START_LABEL])
        val endTime = parseNoticeTime(notice[END_LABEL])

        return ScrapedEvent(
            title = title,
            description = description,
            eventType = eventType,
            eventDate = eventDate,
            // The labelled prose wins: the single `.doors` CMS field is filled inconsistently, the Einlass
            // on some nights and the Beginn on others.
            doorsTime = parseNoticeTime(notice[DOORS_LABEL]) ?: parseTime(row.textAt(".doors")?.substringBefore(" Uhr")),
            startTime = startTime,
            endTime = endTime,
            endDate = endTime?.let { endOn(eventDate, startTime, it) },
            // Drupal serves the poster as a site-relative path, which imgSrcAt rejects as non-absolute.
            imageUrl = row.imgSrcAt(".image img") ?: row.attrAt(".image img", "src")?.let { resolveUrl(baseUrl, it) },
            sourceUrl = sourceUrl,
            sourceId = sourceId,
            // Rows without the ticket button link the shop from the notice block instead (#2792).
            ticketUrl = row.hrefAt("a.link-ticket") ?: noticeTicketUrl(row),
            // `.event-category` names a staging format (`Konzert`, `Kultur`, `Kunst`), not a style, so it
            // drives the event type only and is not stored as the genre — Admiralspalast's call. The venue
            // publishes no genre field.
            pricePresale = parseSinglePrice(entrance),
            // The Eintritt line is free-form (tiered prices, "+ fees", a bare "30,00"), so the venue's own
            // wording is kept whenever it names one.
            priceNote = entrance,
            soldOut = cleanedTitle.soldOut,
            artists =
                (
                    buildArtistsForEventType(saalchenActs(title), subtitle = null, eventType = eventType) +
                        parseLineupSentence(row) +
                        parseLineupSections(row, eventType)
                ).distinctBy { it.name.lowercase() }
        )
    }

    /**
     * The row's `sourceUrl` and `sourceId`: its event page and [slug], or, for a row that links no event page such as a
     * programme PDF (#6095), the calendar and its date and title, because the calendar is then the only page that shows it.
     */
    private fun rowLink(
        slug: String?,
        linkedUrl: String,
        calendarUrl: String,
        eventDate: LocalDate,
        title: String
    ): Pair<String, String> {
        if (slug != null) return linkedUrl to "${EventSource.SAALCHEN.sourceIdPrefix}$slug"
        val sourceId = EventSource.SAALCHEN.dateTitleId(eventDate, title)
        logger.info { "Säälchen row '$title' on $eventDate links $linkedUrl, not an event page; keyed as '$sourceId'" }
        return calendarUrl to sourceId
    }

    /** The labelled `Datum` when it parses, else the widget's date; a disagreement is logged. */
    private fun resolveDate(
        slug: String,
        widgetDate: LocalDate?,
        labelledDate: LocalDate?
    ): LocalDate? {
        if (labelledDate != null && widgetDate != null && labelledDate != widgetDate) {
            logger.warn { "Säälchen row '$slug' labels Datum $labelledDate but atc_date_start gives $widgetDate, using Datum" }
        }
        return labelledDate ?: widgetDate
    }

    /**
     * The AddToCalendar `atc_date_start` UTC timestamp (`2026-11-14 19:00:00`) as the Berlin
     * calendar date. `null` when missing or unparseable.
     */
    private fun parseUtcStartDate(text: String?): LocalDate? {
        if (text.isNullOrBlank()) return null
        return try {
            LocalDateTime
                .parse(text.trim(), MYSQL_DATE_TIME)
                .atZone(ZoneId.of("UTC"))
                .withZoneSameInstant(BERLIN)
                .toLocalDate()
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /**
     * The AddToCalendar description's leading metadata block as labelled lines (`Einlass`,
     * `Beginn`, `Eintritt`, …). The value is double-escaped HTML, unescaped and re-parsed before
     * the `<br>`-separated lines are read.
     */
    private fun parseNotice(row: Element): Map<String, String> =
        noticeLines(row)
            .mapNotNull { line ->
                val label = line.substringBefore(':', "").trim().lowercase()
                val value = line.substringAfter(':', "").trim()
                if (label in NOTICE_LABELS && value.isNotBlank()) label to value else null
            }.toMap()

    /**
     * The event's own prose — every line of the rendered `.body-content` that is *not* one of the
     * [NOTICE_LABELS] metadata lines (#1647). The AddToCalendar description holds the same text cut
     * to its first paragraph and is the fallback for a row with no body.
     */
    private fun parseDescription(row: Element): String? =
        (bodyLines(row).ifEmpty { noticeLines(row) })
            .filterNot { it.substringBefore(':', "").trim().lowercase() in NOTICE_LABELS || it.isTicketLine() }
            .joinToString("\n\n")
            .blankToNull()

    /**
     * The rendered `.body-content` split into lines, as [noticeLines] splits the escaped copy. The
     * widget and the ticket button sit inside the same div, so they are cut from a copy first —
     * their `<var>` values would otherwise read as prose.
     */
    private fun bodyLines(row: Element): List<String> = rawBodyLines(row).filter { it.isNotBlank() }

    /**
     * The AddToCalendar description split into rendered lines. Double-escaped HTML, re-parsed
     * before splitting on `<br>` and paragraph boundaries. Splitting rather than selecting `<p>`
     * matters: the block is wrapped in a paragraph on most events but bare on others (`Jimmy
     * Sax`, `Main Event`), where a `<p>`-scoped lookup finds nothing.
     */
    private fun noticeLines(row: Element): List<String> = noticeLineElements(row).map { it.text().trim() }.filter { it.isNotBlank() }

    /**
     * The first absolute link on the notice's `Tickets` line — a bare `<a>Tickets</a>` or a
     * labelled `Tickets: <a>…</a>`. Only that line counts: the prose under the block links
     * Facebook and promoters, which are not ticket shops. A shortener URL is kept as published.
     */
    private fun noticeTicketUrl(row: Element): String? =
        noticeLineElements(row)
            .firstOrNull { it.text().trim().isTicketLine() }
            ?.selectFirst("a[href]")
            ?.attr("href")
            ?.trim()
            ?.takeIf { TICKET_URL_PATTERN.matches(it) }

    /** The AddToCalendar description's lines as parsed fragments, so a line's links survive. */
    private fun noticeLineElements(row: Element): List<Element> {
        val raw = row.textAt("var.atc_description") ?: return emptyList()
        return Jsoup
            .parse(raw)
            .body()
            .html()
            .split(LINE_BREAK_PATTERN)
            .map { Jsoup.parse(it).body() }
    }
}

/**
 * The title without a numbered programme after a dash: `"Stegreif Orchester – freeEroica #1"` bills
 * the orchestra, not `freeEroica #1` fused to it (#3415).
 */
internal fun saalchenActs(title: String): String = title.replace(NUMBERED_WORK_TAIL, "").trim().ifBlank { title }

/** A spaced dash, then a work and its `#<n>` instalment, at the end of a title. */
private val NUMBERED_WORK_TAIL = Regex("""\s+[–—-]\s+[^–—]+?\s*#\s*\d+\s*$""")

/** A notice line naming the ticket shop: `Tickets` alone, or `Tickets: <link>`. */
private fun String.isTicketLine(): Boolean = equals(TICKETS_LABEL, ignoreCase = true) || startsWith("$TICKETS_LABEL:", ignoreCase = true)

/**
 * An `HH:mm`-ish time out of a hand-typed notice value, in every spelling: `"20:00"`, `"19
 * Uhr"`, `"18:00 Uhr"`, and a trailing aside (`"18:00 Uhr (Beginn der Vorentscheidung um 15:30
 * Uhr)"` → 18:00). `null` when the value names no time.
 */
private fun parseNoticeTime(text: String?): LocalTime? =
    NOTICE_TIME_PATTERN.find(text.orEmpty())?.let { match ->
        // Branch 1 is "HH:mm", branch 2 the bare-hour "N Uhr" spelling.
        val hour = match.groupValues[1].ifEmpty { match.groupValues[3] }.toIntOrNull()
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        hour?.let { runCatching { LocalTime.of(it, minute) }.getOrNull() }
    }

/**
 * The free-form `Eintritt:` line as a number. A line that names exactly one amount resolves to it:
 * `"17,00 €"`, `"€40 + fees"`, `"30,00"` and `"36,95€"`. So does `"Tagesticket: 13 € / 2-Tagesticket:
 * 20 €"`, where the `Tagesticket` figure is one day's cost (#1584). A sale-phase tariff such as
 * `"Early Bird: 15€, Reguläres Ticket: 27,50€"` resolves to its lowest tier, the "from" price
 * (#2083), when a sale-phase label leads every amount and no concession is named. The three-tier
 * `"15€ ermäßigt … 25€ Normalpreis … 35€ Förderticket"` deliberately does not: the lowest of three
 * would store the concession as the ticket price. The raw line is kept in [ScrapedEvent.priceNote]
 * either way.
 */
internal fun parseSinglePrice(text: String?): BigDecimal? {
    val value = text?.trim().orEmpty()
    val amount =
        DAY_TICKET_PATTERN.find(value)?.groupValues?.get(1)
            ?: BARE_AMOUNT_PATTERN.matchEntire(value)?.groupValues?.get(1)
    return amount?.germanDecimalOrNull() ?: euroAmounts(value).singleOrNull() ?: salePhaseFromPrice(value)
}

/** The lowest tier of a tariff whose every amount follows a [SALE_PHASE_TIER] label; `null` beside a [CONCESSION] word. */
private fun salePhaseFromPrice(value: String): BigDecimal? {
    val amounts = euroAmounts(value)
    if (amounts.size < 2 || CONCESSION.containsMatchIn(value)) return null
    val tiers = SALE_PHASE_TIER.findAll(value).mapNotNull { euroAmounts(it.groupValues[1]).singleOrNull() }.toList()
    return if (tiers.size == amounts.size) tiers.min() else null
}

/** A sale-phase label and the one amount it prices: `Early Bird: 15€`, `Reguläres Ticket: 27,50€`, `VVK 20 €`. */
private val SALE_PHASE_TIER =
    Regex(
        """(?<!\p{L})(?:$SALE_PHASE_LABELS)(?:[\s-]*tickets?)?\s*:?\s*(€\s*$AMOUNT|$AMOUNT\s*€)""",
        RegexOption.IGNORE_CASE
    )

/** The words that name a sale phase rather than a kind of guest: early, regular, last, or presale. */
private const val SALE_PHASE_LABELS = """early[\s-]*bird|regul(?:ä|ae)r\p{L}*|standard|last[\s-]*call|vorverkauf|vvk"""

/** A number with an optional one- or two-digit decimal part, either separator. */
private const val AMOUNT = """\d+(?:[.,]\d{1,2})?"""

/** A concession or support tier, whose amount is not the ticket price: the shared words plus `Förder…` and `Soli…`. */
private val CONCESSION = Regex("""(?<!\p{L})(?:$CONCESSION_LABELS|f(?:ö|oe)rder|soli)""", RegexOption.IGNORE_CASE)

/** The `.location` value identifying this venue among the Holzmarkt site's shared calendar rows. */
private const val VENUE_LOCATION = "Säälchen"

/**
 * The `<slug>` of [url] when it is a `/veranstaltung/<slug>` page on [calendarUrl]'s host, `www.` ignored.
 * `null` for any other link, such as a programme PDF under `/sites/default/files/` or another site.
 */
private fun eventPageSlug(
    url: String,
    calendarUrl: String
): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val sameHost = uri.host?.lowercase()?.removePrefix("www.") == URI(calendarUrl).host?.lowercase()?.removePrefix("www.")
    if (!sameHost || uri.path?.startsWith(EVENT_PAGE_PATH) != true) return null
    return extractEventSlug(url, EVENT_PAGE_PATH).ifBlank { null }
}

private const val EVENT_PAGE_PATH = "/veranstaltung/"

/**
 * The notice's `Datum` value as a date, in either dotted spelling: `23.11.2026` or `10.03.27`.
 * `null` for any other shape, such as a range or an English date.
 */
private fun parseLabelledDate(text: String?): LocalDate? =
    LABELLED_DATE_PATTERN.find(text?.trim().orEmpty())?.value?.let { parseGermanDate(it) ?: parseGermanShortDate(it) }

/** A dotted date at the start of a `Datum` value, with a four- or two-digit year. */
private val LABELLED_DATE_PATTERN = Regex("""^\d{1,2}\.\d{1,2}\.(?:\d{4}|\d{2})(?!\d)""")

/** Notice label for the event date. */
private const val DATE_LABEL = "datum"

/** Notice label for the doors time. */
private const val DOORS_LABEL = "einlass"

/** Notice label for the start time. */
private const val START_LABEL = "beginn"

/** Notice label for the end time. */
private const val END_LABEL = "ende"

/** Notice label for the admission price. */
private const val ENTRANCE_LABEL = "eintritt"

/** Notice label for the ticket shop link. */
private const val TICKETS_LABEL = "tickets"

/** An absolute web URL, the only kind a notice ticket link is stored as. */
private val TICKET_URL_PATTERN = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

/** The `Tagesticket: 13 €` figure of a tiered festival tariff — the day's own price, not a concession. */
private val DAY_TICKET_PATTERN = Regex("""(?<!\d-)\btagesticket:?\s*(\d+(?:[.,]\d{1,2})?)\s*€""", RegexOption.IGNORE_CASE)

/** A heading line that opens a list of acts: `Live:` or `DJs:`. */
private val SECTION_HEADING = Regex("""(live|djs?)\s*:""", RegexOption.IGNORE_CASE)

/** An origin in brackets at the end of a line-up line: `(Mexiko/Frankreich)`, `(Berlin)`. */
private val TRAILING_BRACKET = Regex("""\s*\([^()]*\)\s*$""")

/** A run of emoji and spaces at either end of a title. */
private val EMOJI_FRAME = Regex("""^[\p{IsExtended_Pictographic}\x{FE0F}\x{200D}\s]+|[\p{IsExtended_Pictographic}\x{FE0F}\x{200D}\s]+$""")

/** The prose sentence that names a festival's line-up, up to its full stop. */
private val LINEUP_SENTENCE = Regex("""$LINE_UP_WORD\b[^.:]*\bmit:\s*([^.]+)\.""", RegexOption.IGNORE_CASE)

/**
 * Every label the venue uses in its AddToCalendar metadata block. A line starting with one is
 * metadata; anything else is the event's own prose.
 */
private val NOTICE_LABELS = setOf(DATE_LABEL, DOORS_LABEL, START_LABEL, END_LABEL, ENTRANCE_LABEL, TICKETS_LABEL)

/** Splits the description on `<br>` and on paragraph boundaries. */
private val LINE_BREAK_PATTERN = Regex("""<br\s*/?>|</p>\s*<p[^>]*>""", RegexOption.IGNORE_CASE)

/** The first time in a notice value: `"20:00"` (branch 1) or the bare-hour `"19 Uhr"` (branch 2). */
private val NOTICE_TIME_PATTERN = Regex("""(\d{1,2}):(\d{2})|(\d{1,2})\s*Uhr""", RegexOption.IGNORE_CASE)

/** A whole value that is nothing but a bare amount, the venue's `"30,00"` spelling. */
private val BARE_AMOUNT_PATTERN = Regex("""(\d+(?:[.,]\d{1,2})?)""")

/** The acts a `… mit: A, B und C.` sentence in the row's rendered prose names, as headliners. */
private fun parseLineupSentence(row: Element): List<ScrapedArtist> =
    LINEUP_SENTENCE
        .find(row.textAt(".body-content").orEmpty())
        ?.groupValues
        ?.get(1)
        ?.let(::splitSupportParts)
        .orEmpty()
        .dropping { isNonArtistName(it.text) }
        .map { ScrapedArtist(name = it.text, role = ArtistRole.HEADLINER, featuredWithPrevious = it.featuredWithPrevious) }

/**
 * The acts under a `Live:` or `DJs:` heading line in the row's prose, up to the next blank line. Each line
 * opens with an emoji bullet and can end in an origin (`❤️‍🔥 KUMBIA BORUKA (Mexiko/Frankreich)`); a DJ line
 * can list several. On a party night the live acts play beside the DJs, so they bill as [ArtistRole.LIVE].
 */
private fun parseLineupSections(
    row: Element,
    eventType: String
): List<ScrapedArtist> {
    val liveRole = if (eventType == EventType.PARTY.name) ArtistRole.LIVE else ArtistRole.HEADLINER
    var role: ArtistRole? = null
    return rawBodyLines(row).flatMap { line ->
        val heading = SECTION_HEADING.matchEntire(line)
        when {
            heading != null -> {
                role = if (heading.groupValues[1].startsWith("dj", ignoreCase = true)) ArtistRole.DJ else liveRole
                emptyList()
            }

            line.isBlank() -> {
                role = null
                emptyList()
            }

            else -> {
                role
                    ?.let { sectionRole ->
                        splitOnEmoji(line)
                            .flatMap { splitSupportParts(it.replace(TRAILING_BRACKET, "")) }
                            .dropping { isNonArtistName(it.text) }
                            .map { ScrapedArtist(name = it.text, role = sectionRole, featuredWithPrevious = it.featuredWithPrevious) }
                    }.orEmpty()
            }
        }
    }
}

/** [SaalchenOverviewPageScraper.bodyLines] with the blank lines kept, which end a [parseLineupSections] section. */
private fun rawBodyLines(row: Element): List<String> =
    row
        .selectFirst(".body-content")
        ?.clone()
        ?.also { it.select(".service-links, .addtocalendar, var, a.link-ticket").remove() }
        ?.html()
        ?.split(LINE_BREAK_PATTERN)
        ?.map { Jsoup.parse(it).text().trim() }
        .orEmpty()
