package de.norm.events.scraper.privatclub

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.SUPPORT_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.encodeForUri
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.lazyImgSrcAt
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanDayMonth
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaOffers
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.textAt
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for Privatclub Berlin's WordPress event overview page.
 *
 * One page (`/`) lists every upcoming event with its details expanded inline
 * (description, prices, ticket link, promoter). Each event links to a detail page
 * (e.g. `/event/sean-rowe-2/`), but nothing there is missing here, so none is fetched.
 *
 * A `<script type="application/ld+json">` block with schema.org `MusicEvent` data
 * follows each event. JSON-LD is the primary source for the structured fields
 * (`startDate`, `doorTime`, `image`, `url`, ticket `offers`); HTML is the fallback
 * and the only source of genre, subtitle, description, prices, status and promoter.
 *
 * @see PrivatclubWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://privatclub-berlin.de/">Privatclub Berlin</a>
 */
class PrivatclubOverviewPageScraper(
    /** Clock for the year-rollover fallback; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events: each lives in `.event_wrapper.skewed`, followed by its JSON-LD script.
     *
     * @param baseUrl the URL the document was fetched from, for resolving relative links.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val eventWrappers = document.select(".event_wrapper.skewed")
        return eventWrappers.parseListing(logger, "event wrapper") { wrapper ->
            parseEventWrapper(wrapper, baseUrl)
        }
    }

    /**
     * Parses one `.event_wrapper` into a [ScrapedEvent]: JSON-LD first (date, doors, image,
     * URL, ticket URL), HTML as fallback and for title, subtitle, genre, description, prices,
     * status, promoter, artists.
     */
    @Suppress("CyclomaticComplexMethod", "LongMethod") // Cohesive single-event parsing with many optional fields
    private fun parseEventWrapper(
        wrapper: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val header = wrapper.selectFirst("a.event_header") ?: return null
        val detail = wrapper.selectFirst(".event_detail")

        // JSON-LD first
        val jsonLd = parseJsonLd(wrapper)

        // Title is required and not reliably clean in JSON-LD
        val title = header.textAt("span.titel")
        if (title.isNullOrBlank()) {
            logger.warn { "Event wrapper has no title, skipping" }
            return null
        }

        val href = header.attr("href")
        val eventUrl =
            jsonLd?.url
                ?: href.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) }
        if (eventUrl.isNullOrBlank()) {
            logger.warn { "Event '$title' has no URL, skipping" }
            return null
        }
        val slug = extractSlug(eventUrl)

        val eventDate = jsonLd?.eventDate ?: parseDateFromHtml(header)
        if (eventDate == null) {
            logger.warn { "Could not parse event date for '$title', skipping" }
            return null
        }

        val (htmlDoorsTime, htmlStartTime) = parseTimes(detail, header)
        val doorsTime = jsonLd?.doorsTime ?: htmlDoorsTime
        val startTime = jsonLd?.startTime ?: htmlStartTime

        // JSON-LD image is full resolution. The theme prints a Cyrillic file name raw, and the host answers 400 to it.
        val imageUrl = (jsonLd?.imageUrl ?: parseImageUrl(detail))?.encodeForUri()

        val htmlTicketUrl = detail?.hrefAt("a.ticketlink")
        val ticketUrl = jsonLd?.ticketUrl ?: htmlTicketUrl

        // HTML-only fields

        // The dedicated row, not the desktop genre line
        val eventTypeText = header.textAt(".event_typ")
        val eventType = mapEventType(eventTypeText, VENUE_EVENT_TYPES)

        // Desktop "typ" div shows the genre; mobile shows the type
        val genre = header.textAt(".typ.typdesktop")

        val subtitle = header.textAt("span.untertitel")?.takeIf { it.isNotBlank() }

        // sold out, rescheduled, cancelled
        val statusLabel = header.textAt(".label.notice")?.lowercase().orEmpty()
        val soldOut =
            statusLabel.contains("ausverkauft") || statusLabel.contains("sold out") ||
                (detail?.selectFirst(".tickets_vkk.soldout") != null)
        val status = parseEventStatus(statusLabel)

        val (pricePresale, priceBoxOffice, priceNote) = parsePrices(detail)

        val description = parseDescription(detail)

        // Concerts: title is the headliner, support from the subtitle's "Support: <name>" or the description ([splitOpeningAct]).
        // A party bills the DJs of its `DJs:` paragraph, else the DJ its subtitle names. A contest night names no act.
        val partyDjs = subtitleDjs(subtitle).takeIf { eventType == EventType.PARTY.name }
        val artists =
            when {
                eventTypeText.equals(SONG_SLAM, ignoreCase = true) || CONTEST_TITLE.containsMatchIn(title) -> emptyList()
                eventType == EventType.PARTY.name -> parseDjs(detail).ifEmpty { partyDjs?.djs.orEmpty() }
                else -> buildArtistsForEventType(title, subtitle, eventType).flatMap { splitOpeningAct(it, description) }
            }

        // "Örtlicher Veranstalter", else the collective a party's subtitle names. A band named as its own promoter is the act, and the
        // #1841 hold-back would bill nobody (#5372).
        val titleActSlugs = artists.filter { it.titleDerived }.map { SlugGenerator.slugify(it.name) }.toSet()
        val promoters =
            listOfNotNull(parsePromoterName(detail) ?: partyDjs?.collective ?: title.takeIf { isCollectiveNight(it, eventType) }).filterNot {
                SlugGenerator.slugify(it) in
                    titleActSlugs
            }

        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            eventType = eventType,
            eventDate = eventDate,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl = imageUrl,
            sourceUrl = eventUrl,
            sourceId = "${EventSource.PRIVATCLUB.sourceIdPrefix}$slug",
            ticketUrl = ticketUrl,
            genre = genre,
            pricePresale = pricePresale,
            priceBoxOffice = priceBoxOffice,
            priceNote = priceNote,
            soldOut = soldOut,
            status = status,
            artists = artists,
            promoters = promoters
        )
    }

    // -- JSON-LD parsing --------------------------------------------------

    /**
     * Reads the schema.org `MusicEvent` from the sibling JSON-LD script: `startDate`
     * (ISO 8601 date+time, e.g. `"2026-05-16T20:00"`), `doorTime` (`"19:00"`), `image`
     * (full resolution), `url` (canonical detail page), `offers[].url` (first ticket shop).
     *
     * Parsed with Jackson, not regex: escaping, whitespace and field order are handled, and
     * the ticket URL comes from `offers[].url` rather than a substring search that could hit
     * the event's own top-level `url`. Null when no block is found or it does not parse.
     */
    private fun parseJsonLd(wrapper: Element): JsonLdData? {
        val jsonLdScript =
            wrapper
                .nextElementSiblings()
                .firstOrNull { it.tagName() == "script" && it.attr("type") == "application/ld+json" }
                ?: return null

        val eventNode = jsonLdEvents(jsonLdScript.data()).firstOrNull() ?: return null

        return JsonLdData(
            eventDate = eventNode.schemaDate("startDate"),
            startTime = eventNode.schemaTime("startDate"),
            doorsTime = eventNode.schemaTime("doorTime"),
            imageUrl = eventNode.schemaImageUrl(),
            url = eventNode.stringOrNull("url")?.takeIf { it.startsWith("http") },
            ticketUrl = extractOfferUrl(eventNode)
        )
    }

    /** First ticket-shop URL from `offers[].url`, or null. */
    private fun extractOfferUrl(eventNode: JsonNode): String? =
        eventNode
            .schemaOffers()
            .asSequence()
            .mapNotNull { it.stringOrNull("url") }
            .firstOrNull { it.startsWith("http") }

    // -- HTML fallback parsers --------------------------------------------

    /**
     * Event slug from the URL path via [URI], so scheme, host and port do not matter.
     */
    private fun extractSlug(url: String): String = URI(url).path.removePrefix("/event/").trimEnd('/')

    /**
     * Fallback date from `.datum`: "Sa. 16." (part1) and "Mai" (part2). Day number by
     * regex, month by [parseGermanDayMonth], year = current or next depending on
     * whether the date has passed. Only used without JSON-LD.
     */
    private fun parseDateFromHtml(header: Element): LocalDate? {
        val datumPart1 = header.textAt(".datum_part1") ?: return null // e.g. "Sa. 16."
        val datumPart2 = header.textAt(".datum_part2") ?: return null // e.g. "Mai"

        val day = DAY_NUMBER_PATTERN.find(datumPart1)?.value ?: return null
        val monthDay = parseGermanDayMonth(day, datumPart2.trim()) ?: return null

        // Nearest future occurrence
        val now = LocalDate.now(clock)
        val candidate = monthDay.atYear(now.year)
        return if (candidate.isBefore(now)) candidate.plusYears(1) else candidate
    }

    /**
     * Doors and start from "Einlass: 19:00 Beginn: 20:00" in `.zeit_einlass`, else the
     * header's `.einlass` span. Fallback when JSON-LD has no times.
     */
    private fun parseTimes(
        detail: Element?,
        header: Element
    ): Pair<LocalTime?, LocalTime?> {
        val zeitText = detail?.textAt(".zeit_einlass").orEmpty()

        val doorsTime =
            labelledClock(zeitText, DOORS_LABELS)
                ?: parseTime(header.textAt(".einlass")) // Fallback: header shows doors time
        val startTime = labelledClock(zeitText, START_LABELS)

        return doorsTime to startTime
    }

    /**
     * Image from the banner's `data-src`: the theme lazy-loads, `src` is a tiny thumbnail.
     * Fallback when JSON-LD has no image.
     */
    private fun parseImageUrl(detail: Element?): String? = detail?.lazyImgSrcAt(".banner img.desktop[data-src]")

    /**
     * Prices from the ticket/entry section:
     * - `"Tickets: 23 € zzgl. Gebühren"` → presale
     * - `"Tickets: Early Bird 25€ / Standard 30€ / Last Call 35€"` → the lowest tier as presale, every tier in priceNote (#2083)
     * - `"AK: 35€"` → box office
     * - `"Eintritt: 4 € / ab 24h 6 €"` → the lowest entry-time tier as box office, every tier in priceNote (#2083)
     * - `"AK: 11€ / 17€ / 22€"`, a concession, standard and supporter door → priceNote only: the lowest is the concession
     *
     * Returns (presale, boxOffice, priceNote).
     */
    private fun parsePrices(detail: Element?): Triple<BigDecimal?, BigDecimal?, String?> {
        if (detail == null) return Triple(null, null, null)

        var pricePresale: BigDecimal? = null
        var priceBoxOffice: BigDecimal? = null
        var priceNote: String? = null

        // ".tickets_ak"
        val akText = detail.textAt(".tickets_ak")
        if (akText != null) {
            val allPrices = euroAmounts(akText)
            if (allPrices.size == 1 && !akText.contains("-") && !akText.contains("ab ")) {
                // Single price ("AK: 35€") → box office
                priceBoxOffice = allPrices.single()
            } else {
                if (allPrices.size > 1 && ENTRY_TIME_TIER.containsMatchIn(akText)) priceBoxOffice = allPrices.min()
                priceNote = akText.replace(PRICE_LABEL, "").trim()
            }
        }

        val vkkDiv = detail.selectFirst(".tickets_vkk")
        if (vkkDiv != null && !vkkDiv.hasClass("soldout")) {
            // Pricing text sits in the linkbar above the ticket links; `.closest()` finds the
            // enclosing .flex_wrapper (vkkDiv is at .linkbar > .flex_wrapper.ticketlinks > .flex > .tickets_vkk).
            val linkbarText = detail.selectFirst(".linkbar")?.ownText().orEmpty()
            val ticketText = vkkDiv.closest(".flex_wrapper")?.text().orEmpty()
            val combinedText = "$linkbarText $ticketText"

            val vkkPrice = euroAmounts(combinedText.substringBefore("AK")).minOrNull()
            if (vkkPrice != null && vkkPrice != priceBoxOffice) {
                pricePresale = vkkPrice
            }

            // Beside a door note, both keep their labels, so a reader can tell the door from the presale.
            val tiers = vkkDiv.text()
            if (euroAmounts(tiers).distinct().size > 1) {
                priceNote = if (priceNote == null) tiers.replace(PRICE_LABEL, "").trim() else "$akText; $tiers"
            }
        }

        return Triple(pricePresale, priceBoxOffice, priceNote)
    }

    /**
     * Description: every `<p>` in `.content` except the `genre` paragraph, the promoter
     * section and status/ticketing notices.
     */
    private fun parseDescription(detail: Element?): String? {
        if (detail == null) return null
        val content = detail.selectFirst(".zeile.content") ?: return null

        val paragraphs =
            content
                .select("p")
                .filter { p ->
                    !p.hasClass("genre") &&
                        !p.hasClass("genremobile") &&
                        p.closest(".veranstaltertext") == null
                }.mapNotNull { it.descriptionText() }

        return paragraphs.joinToString("\n\n").takeIf { it.isNotBlank() }
    }

    /**
     * Promoter: a link inside `.veranstaltertext`, or plain text after "präsentiert von" in the header.
     */
    private fun parsePromoterName(detail: Element?): String? {
        if (detail == null) return null

        // "Örtlicher Veranstalter: <link>" in the content section
        val veranstalterLink = detail.selectFirst(".veranstaltertext a")
        if (veranstalterLink != null) {
            return veranstalterLink.text().blankToNull()
        }

        // Plain text after "Örtlicher Veranstalter:"
        val veranstalterText = detail.textAt(".veranstaltertext")
        if (veranstalterText != null) {
            return veranstalterText
                .removePrefix("Örtlicher Veranstalter:")
                .blankToNull()
        }

        // "präsentiert von" in the header
        val presentedBy = detail.textAt(".presentedbytext")
        if (presentedBy != null) {
            return presentedBy
                .removePrefix("präsentiert von")
                .blankToNull()
        }

        return null
    }

    /**
     * Structured fields from a JSON-LD `MusicEvent` block; HTML is the fallback.
     */
    private data class JsonLdData(
        val eventDate: LocalDate?,
        val startTime: LocalTime?,
        val doorsTime: LocalTime?,
        val imageUrl: String?,
        val url: String?,
        val ticketUrl: String?
    )

    companion object {
        /** The song slam, a singer-songwriter contest: a concert whose title names no act (#2992). */
        private const val SONG_SLAM = "Songslam"

        private val VENUE_EVENT_TYPES = mapOf(SONG_SLAM.lowercase() to EventType.CONCERT.name)

        /** Emergenza, a touring band contest: its title names the contest, and the bands are not published (event 12511). */
        private val CONTEST_TITLE = Regex("""^\s*emergenza\b""", RegexOption.IGNORE_CASE)

        /** The label before a price line's amounts: `AK: `, `Eintritt: `, `Tickets: `. */
        private val PRICE_LABEL = Regex("""^[^:]*:\s*""")

        /** An entry-time tier of a door line, `ab 24h` or `ab 1 Uhr`: the amounts differ by arrival, not by guest (#4582). */
        private val ENTRY_TIME_TIER = Regex("""(?<!\p{L})ab\s+\d{1,2}(?:[:.]\d{2})?\s*(?:h|uhr)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** Day number from "Sa. 16." */
        private val DAY_NUMBER_PATTERN = Regex("""\d+""")
    }
}

/**
 * A title act whose tail after its last `&` the description bills as the opener: `Giant Sand & The Desoto Caucus`, with
 * `The DeSoto Caucus als eigenständiger Opening Act`, is `Giant Sand` and the support `The DeSoto Caucus` (event 16942).
 * Without that sentence the `& The` tail stays a backing band: `Bernd Begemann & Die Befreiung`.
 */
private fun splitOpeningAct(
    act: ScrapedArtist,
    description: String?
): List<ScrapedArtist> {
    val cut = TITLE_ACT_JOIN.findAll(act.name).lastOrNull()
    if (!act.titleDerived || cut == null || description == null) return listOf(act)
    val tail = Regex.escape(act.name.substring(cut.range.last + 1).trim())
    val opener =
        Regex("""(?<![\p{L}\d])$tail(?=[^.]{0,$OPENER_REACH}\b(?:$SUPPORT_LABELS)\b)""", RegexOption.IGNORE_CASE)
            .find(description)
            ?.value ?: return listOf(act)
    return listOf(act.copy(name = act.name.substring(0, cut.range.first).trim()), ScrapedArtist(name = opener, role = ArtistRole.SUPPORT))
}

/** A space-padded `&`, `and` or `und` between a title's two names. */
private val TITLE_ACT_JOIN = Regex("""\s+(?:&|and|und)\s+""", RegexOption.IGNORE_CASE)

/** How far after the opener's name the description may write its support label: `als eigenständiger Opening Act`. */
private const val OPENER_REACH = 40

/**
 * The DJs of a party's `DJs:` paragraph, one per dashed line (event 12512): `DJs:<br>– Palme (Factory)<br>– Rebel L
 * (Resident-DJ)`. The bracket, a home club or a resident note, is not the name.
 */
private fun parseDjs(detail: Element?): List<ScrapedArtist> {
    val paragraph =
        detail?.select(".zeile.content p")?.firstOrNull {
            DJ_LABEL.matches(
                it
                    .wholeText()
                    .trim()
                    .lineSequence()
                    .first()
            )
        }
    return paragraph
        ?.wholeText()
        ?.lines()
        ?.drop(1)
        ?.mapNotNull { line ->
            DJ_LINE
                .find(line.trim())
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }?.map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
        .orEmpty()
}

/** The DJs a party's subtitle names, and the collective they come from (`mit DJ Spencer vom Karrera Klub`). */
private data class SubtitleDjs(
    val djs: List<ScrapedArtist>,
    val collective: String?
)

/**
 * The DJ a party's subtitle names: the whole subtitle as `DJ King Dynamite`, or the tail after its last `mit`, as in `die Indieparty mit eavo im
 * Privatclub` or `Die Indie-Frühparty am Sonntag mit DJ Spencer vom Karrera Klub!` (event 10927). A `vom` collective is the night's promoter.
 * `mit den DJs Christian & Spencer` gives each name its `DJ` (event 15303).
 * A part of more than [MAX_DJ_WORDS] words makes the tail a phrase (`mit den schönsten Hits der Achtziger`), and it bills nobody.
 */
private fun subtitleDjs(subtitle: String?): SubtitleDjs? {
    val text = subtitle?.trim()?.trimEnd('!', '.') ?: return null
    val tail = if (DJ_SUBTITLE.matches(text)) text else WITH_TAIL.find(text)?.groupValues?.get(1) ?: return null
    val collective =
        COLLECTIVE_TAIL
            .find(tail)
            ?.groupValues
            ?.get(1)
            ?.trim()
    val sharedLabel = SHARED_DJ_LABEL.find(tail)
    val names =
        tail
            .removePrefix(sharedLabel?.value.orEmpty())
            .replace(COLLECTIVE_TAIL, "")
            .replace(HOUSE_TAIL, "")
            .let(::splitDjList)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { if (sharedLabel == null) it else "DJ $it" }
    if (names.isEmpty() || names.any { it.split(' ').size > MAX_DJ_WORDS }) return null
    val djs = names.filterNot(::isNonArtistName).ifEmpty { return null }
    return SubtitleDjs(djs.map { ScrapedArtist(name = it, role = ArtistRole.DJ) }, collective?.takeIf { it.isNotEmpty() })
}

private const val MAX_DJ_WORDS = 3

/** A subtitle that is only a DJ's name: `DJ NADJ`, `DJ King Dynamite`. */
private val DJ_SUBTITLE = Regex("""DJ\s+\S+(?:\s+\S+){0,2}""")

/** The names after a subtitle's last `mit`, or after the English `w/`: `w/ Shankee Po & Lekka` (event 18817). */
private val WITH_TAIL = Regex("""(?:^|\s)(?:mit|w/)\s+((?:(?!\s(?:mit|w/)\s).)+)$""", RegexOption.IGNORE_CASE)

/** `den DJs`, one label for every name after it. */
private val SHARED_DJ_LABEL = Regex("""^(?:den\s+)?DJs\s+""", RegexOption.IGNORE_CASE)

/** The booking agencies that name a party after themselves, in lower case; the page credits them nowhere else. */
private val COLLECTIVE_NIGHTS = setOf("karrera klub")

private fun isCollectiveNight(
    title: String,
    eventType: String?
): Boolean = eventType == EventType.PARTY.name && title.lowercase() in COLLECTIVE_NIGHTS

/** `vom Karrera Klub`: the collective the DJ comes from. */
private val COLLECTIVE_TAIL = Regex("""\s+vom\s+(.+)$""", RegexOption.IGNORE_CASE)

/** `im Privatclub`: the house itself, not a name. */
private val HOUSE_TAIL = Regex("""\s+im\s+Privatclub$""", RegexOption.IGNORE_CASE)

/** The label line of a party's DJ paragraph. */
private val DJ_LABEL = Regex("""djs?\s*:""", RegexOption.IGNORE_CASE)

/** One dashed DJ line; the name stops before a bracket. */
private val DJ_LINE = Regex("""^[-–—]\s*([^(]+)""")
