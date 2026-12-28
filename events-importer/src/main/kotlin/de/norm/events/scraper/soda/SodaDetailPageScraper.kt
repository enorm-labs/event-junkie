package de.norm.events.scraper.soda

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HH_MM_LENGTH
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaImageUrl
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.schemaOffers
import de.norm.events.scraper.schemaSoldOut
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.splitCrossBilled
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLinesAt
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/**
 * Pure HTML parser for Soda Club Berlin event detail pages (`/de/events/<slug>`).
 *
 * Each page carries a `<script type="application/ld+json">` schema.org `MusicEvent` block —
 * the most stable source (ADR-007 §"Selector Strategy" priority 1) — with start date and time,
 * flyer, canonical URL, status and the online ticket offer. The markup adds what JSON-LD omits
 * or truncates: the clean `h1` title (the JSON-LD `name` appends date and venue), the full
 * blurb (`p.event-details`), and the labelled info boxes.
 *
 * Three quirks:
 * - the `Einlass` box is an **age limit** ("Ab 18"), not a doors time — the venue publishes
 * none, so [ScrapedEvent.doorsTime] is always null;
 * - the `Eintritt` box is the admission price, a box-office price only when the page also
 * shows the "Abendkasse verfügbar" badge; the JSON-LD offer is the shop's fee-inclusive figure
 * and never a price column (see [parsePrices]);
 * - the JSON-LD `performer` is always `"Unbekannt"` and the `organizer` the venue itself, so
 * neither is read. The blurb bills the DJs under a `Booking` or `Line Up:` line ([bookedDjs]), and a
 * live show on the line above `LIVE` ([liveActs]), which makes the night a concert.
 *
 * @see SodaOverviewPageScraper for overview parsing (discovery, year-less date fallback).
 * @see SodaWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.soda-berlin.de/de/events/famous-friday-31-07-2026">Example detail page</a>
 */
class SodaDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * True when a blurb line places the night in another house of the Kulturbrauerei: `LIVE IM KESSELHAUS AM 28. DEZEMBER`
     * (13051), case ignored. That house's importer owns the night. A bare room heading such as Silvester's `KESSELHAUS` is no
     * cue, and neither is the house named in prose.
     */
    fun isOutOfScope(document: Document): Boolean {
        val house =
            document
                .body()
                .textLinesAt("p.event-details")
                .firstNotNullOfOrNull { OTHER_HOUSE_LINE.find(it) }
                ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] }.uppercase() }
                ?: return false
        logger.at(Level.INFO) {
            message = "Skipping Soda event: it plays in the $house"
            payload = mapOf(LogFields.EVENT_SOURCE_ID to "${EventSource.SODA.sourceIdPrefix}${sodaEventSlug(document.location())}")
        }
        return true
    }

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without an event title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val content = document.body()
        val jsonLd = document.jsonLdEvents().firstOrNull()

        val title = content.textAt("h1.title") ?: jsonLd?.schemaName()?.let(::stripNameSuffix)
        if (title == null) {
            logger.warn { "Detail page has no event title, skipping" }
            return null
        }

        val offers = jsonLd?.schemaOffers().orEmpty()
        val prices = parsePrices(content, offers)
        val acts = liveActs(content, title)

        return ScrapedEvent(
            title = title,
            description = parseDescription(content) ?: jsonLd?.stringOrNull("description"),
            eventType = if (acts.isEmpty()) EventType.PARTY.name else EventType.CONCERT.name,
            artists = acts.ifEmpty { bookedDjs(content) },
            eventDate = jsonLd?.schemaDate("startDate") ?: UNRESOLVED_EVENT_DATE,
            // No doors time — the "Einlass" box states an age limit.
            startTime = jsonLd?.schemaTime("startDate") ?: parseTime(infoBoxValue(content, "Beginn")?.take(HH_MM_LENGTH)),
            imageUrl = jsonLd?.schemaImageUrl() ?: content.imgSrcAt("img.event-preview-image"),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.SODA.sourceIdPrefix}${sodaEventSlug(sourceUrl)}",
            ticketUrl = content.attrAt("a.ticket-btn", "href")?.let { resolveUrl(sourceUrl, it) },
            pricePresale = prices.presale,
            priceBoxOffice = prices.boxOffice,
            priceNote = prices.note,
            soldOut = jsonLd?.schemaSoldOut() == true,
            // A €0 admission is the free-entry marker; keep it explicit even when the price is not
            // stored as a box-office price.
            free = prices.admission?.signum() == 0,
            status = jsonLd?.schemaStatus() ?: EventStatus.SCHEDULED.name
        )
    }

    /**
     * The acts of a live show, which the blurb bills on the line above a capitalised `LIVE`: `Loki X Dr. H`, then `LIVE im
     * KESSELHAUS` (event 13051). Without a line above, the title names them. Empty for a club night.
     */
    private fun liveActs(
        content: Element,
        title: String
    ): List<ScrapedArtist> {
        val lines = content.textLinesAt("p.event-details")
        val live = lines.indexOfFirst { LIVE_LINE.containsMatchIn(it) }
        if (live < 0) return emptyList()
        val names = lines.getOrNull(live - 1)?.let(::splitCrossBilled) ?: headlinersFromTitle(title).map { it.name }
        return names.filterNot(::isNonArtistName).map { ScrapedArtist(name = it) }
    }

    /**
     * The DJs the blurb books, one floor a line, up to the next `***` rule (13524, 13525):
     *
     * ```text
     * Booking
     * Urban Dance: Kai Breest & DJ R'n'P
     * Kizomba / Urban Kiz: DJ Tarrixa
     * ```
     *
     * A blurb with no rule ends the list at its first info line, such as `Beginn: 22 Uhr` (15534, 15535). The label before the colon
     * names the floor, without a leading list dash. Silvester heads each room in capitals (`KESSELHAUS`), and the room is
     * the stage then. A `Party-Liveband „JCB“` is the band, billed as the headliner.
     */
    private fun bookedDjs(content: Element): List<ScrapedArtist> {
        val lines = content.textLinesAt("p.event-details")
        val start = lines.indexOfFirst { BOOKING_HEADING.matches(it.trim()) }
        if (start < 0) return emptyList()
        var room: String? = null
        return lines
            .drop(start + 1)
            .map { it.trim().removePrefix("-").trim() }
            .takeWhile { !it.startsWith(RULE) && !isInfoLine(it) }
            .flatMap { line ->
                val label = line.substringBefore(':', "").trim()
                if (label.isEmpty()) {
                    if (line.isNotBlank() && line.none { it.isLowerCase() }) room = line.trim()
                    return@flatMap emptyList()
                }
                line
                    .substringAfter(':')
                    .split(',')
                    .flatMap { splitSegmentOnConjunctions(it.trim()) }
                    .map { name -> bookedAct(name.trim(), stage = room ?: label) }
            }.filterNot { it.name.isBlank() || isNonArtistName(it.name) }
            .distinctBy { it.name.lowercase() }
    }

    private fun isInfoLine(line: String): Boolean =
        CLOCK_TIME.containsMatchIn(line) || EURO_AMOUNT.containsMatchIn(line) || line.endsWith('.') || line.endsWith('!')

    private fun bookedAct(
        name: String,
        stage: String
    ): ScrapedArtist {
        val band = LIVE_BAND.matchEntire(name)?.groupValues?.get(1)
        return if (band != null) {
            ScrapedArtist(name = band, role = ArtistRole.HEADLINER, stage = stage)
        } else {
            ScrapedArtist(name = name, role = ArtistRole.DJ, stage = stage)
        }
    }

    /**
     * Splits the page's pricing into presale, box office, a note, and the raw admission.
     *
     * The `Eintritt` box is the **admission** price, the only price the venue names, so it fills
     * both columns. The "Abendkasse verfügbar" badge says whether the door takes it: admission is
     * the box-office price only with that badge — an online-only open air would otherwise get a
     * door price it does not offer. It is the presale price when the page sells online, or when
     * it names no other price.
     *
     * The JSON-LD offer is the shop's price with booking fee, above the admission by a margin the
     * shop sets (15,43 € vs. "15 €", 27,17 € vs. "25 €"). Stored as presale it told a visitor that
     * buying ahead costs more than the door (#1583), so it stays out of the price columns and goes
     * in the note, where the detail page shows it under the two prices.
     *
     * The raw admission is returned too so the caller can read a €0 admission as the free-entry
     * marker, independently of which slot it landed in.
     */
    private fun parsePrices(
        content: Element,
        offers: List<JsonNode>
    ): Prices {
        val admission = parsePriceValue(infoBoxValue(content, "Eintritt"))
        val offerPrice = offers.firstNotNullOfOrNull { it.stringOrNull("price") }?.let { runCatching { BigDecimal(it) }.getOrNull() }
        val boxOfficeAvailable =
            content.select(".rn-office-badge").any { it.text().contains("abendkasse", ignoreCase = true) }
        val soldOnline = offerPrice != null

        return Prices(
            // The shop's figure fills the presale slot only when the page names no admission at all.
            presale = admission?.takeIf { soldOnline || !boxOfficeAvailable } ?: offerPrice,
            boxOffice = admission.takeIf { boxOfficeAvailable },
            note = offerPrice?.takeIf { admission != null && it > admission }?.let { "online ${formatEuro(it)} inkl. Gebühren" },
            admission = admission
        )
    }

    /** The page's prices, split by where each belongs on the stored row. */
    private data class Prices(
        val presale: BigDecimal?,
        val boxOffice: BigDecimal?,
        val note: String?,
        val admission: BigDecimal?
    )

    /**
     * The value of the info box carrying [label] (`"Beginn"` → `"22:00 Uhr"`, `"Eintritt"` →
     * `"15 €"`), or `null`. Each box pairs a `.title` value with a `p.description` label. The value
     * is selected by class, not tag: the site renders it as `h4.title` or `span.title` (#2902).
     */
    private fun infoBoxValue(
        content: Element,
        label: String
    ): String? =
        content
            .select(".service .content")
            .firstOrNull { it.textAt("p.description").equals(label, ignoreCase = true) }
            ?.textAt(".title")

    /**
     * The blurb from `p.event-details`, keeping its `<br>` lines and, where two `<br>` meet, its paragraphs. `null` without
     * a blurb, so the caller falls back to the truncated JSON-LD description.
     */
    private fun parseDescription(content: Element): String? = content.selectFirst("p.event-details")?.descriptionText()

    private companion object {
        /** A blurb line that opens with the capitalised word; a club night's `Live DJs` or `live` in prose does not count. */
        val LIVE_LINE = Regex("""^LIVE\b""")

        /** `live im KESSELHAUS` or `im KESSELHAUS am 28.`: the night plays in another house of the Kulturbrauerei. */
        val OTHER_HOUSE_LINE =
            Regex(
                """\blive\s+im\s+($OTHER_HOUSES)\b|\bim\s+($OTHER_HOUSES)\s+am\s+\d{1,2}\.""",
                RegexOption.IGNORE_CASE
            )

        /** The line that opens the DJ list: `Booking` on a club night, `Line Up:` on a Social Club night. */
        val BOOKING_HEADING = Regex("""booking|$LINE_UP_WORD:?""", RegexOption.IGNORE_CASE)

        /** The rule of asterisks that closes the DJ list. */
        const val RULE = "***"

        /** `22 Uhr`, `22:00 Uhr`: an info line's clock time, which no DJ line carries. */
        val CLOCK_TIME = Regex("""\b\d{1,2}([:.]\d{2})?\s*Uhr\b""")

        /** `15 €`, `10,50 €`: an info line's price. */
        val EURO_AMOUNT = Regex("""\d+([.,]\d{2})?\s*€""")

        /** `Party-Liveband „JCB“`: the band's name is the quoted part. */
        val LIVE_BAND = Regex("""(?:Party-)?Live-?band\s+["„“]([^"„“”]+)["“”]""", RegexOption.IGNORE_CASE)

        /** Renders `15.43` as the German `15,43 €` the venue's pages print. */
        private fun formatEuro(amount: BigDecimal): String = "${amount.setScale(2).toPlainString().replace('.', ',')} €"
    }
}

/**
 * Strips the `" - <D. Month YYYY> - <venue>"` tail the JSON-LD `name` appends ("Halloween in
 * der Kulturbrauerei - Samstag - 31. Oktober 2026 - Soda Club Berlin" → "Halloween in der
 * Kulturbrauerei - Samstag"). Anchored on the German date, so a title containing " - " keeps
 * it. Fallback when the page has no `h1`; unchanged when the tail is absent or stripping
 * would leave nothing.
 */
private fun stripNameSuffix(name: String): String {
    val stripped = name.replace(NAME_DATE_SUFFIX, "").trim()
    return stripped.ifBlank { name.trim() }
}

/** The Kulturbrauerei's other houses, whose own importers own the nights there. */
private const val OTHER_HOUSES = "KESSELHAUS|MASCHINENHAUS"

/** The `" - 31. Oktober 2026 - Soda Club Berlin"` tail appended to the JSON-LD `name`. */
private val NAME_DATE_SUFFIX = Regex("""\s+-\s+\d{1,2}\.\s+\p{L}+\s+\d{4}\s+-\s+.*$""")
