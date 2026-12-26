package de.norm.events.scraper.bkatheater

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.COMPACT_DATE
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FOUR_DIGIT_CLOCK
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.billsMarket
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.encodedUrl
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.queryParameter
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.schemaOfferPrices
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.net.URI
import java.net.URLDecoder
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for the BKA Theater Spielplan (`/spielplan/`), one server-rendered page that
 * runs about a year ahead. Each `div.bka-spielplan-row` is one performance:
 *
 * ```
 * <div class="… bka-spielplan-row event-wrapper" data-pid="462" data-tid="4218">
 *   <span class="event-date" data-eventdate="20261016">16.10.</span> <span class="event-time" data-eventtime="2000">
 *   <a class="event-title" href="/prg/462?tid=4218"><h2>Friedemann Weise:</h2><h3>Satire suchen ein Zuhause</h3></a>
 *   <span class="badge bka-badge" data-badge="Comedy">
 * ```
 *
 * The full date sits only in `data-eventdate`, as the row prints `16.10.`. `data-tid` is the
 * performance and keys it; `data-pid` is the production, whose page all its performances share. A
 * `bka-spielfrei` row marks a dark evening. The red status dot, `bka-color-rot`, is a sold-out night. A row whose
 * title or badge bills a market (`Weihnachtsmarkt`) is out of scope.
 *
 * The page's JSON-LD repeats the next 30 performances with the shop price, matched by date, clock and title. A Platypus
 * Theater performance links its own shop, whose link carries the single-ticket price as `price_single=10.00€`; it prices a
 * performance the JSON-LD leaves out (#5810). That link is stored percent-encoded, since the page prints it raw.
 */
class BkaTheaterSpielplanPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val rows = document.select("div.bka-spielplan-row.event-wrapper:not(.bka-spielfrei)")
        val prices = shopPrices(document)
        return rows.parseListing(logger, "BKA Theater performance", url = baseUrl) { row -> parseRow(row, prices) }
    }

    /** The words that bill a Kindertheater row, in its title, its badges or its note (EVENT_SCOPE.md §3.5). */
    private fun childrensPhrase(row: Element): String? =
        childrensShowPhrase(row.textAt("a.event-title").orEmpty(), (badgesOf(row) + listOfNotNull(row.textAt(".description"))).joinToString(" "))

    private fun badgesOf(row: Element): List<String> = row.select(".bka-badge[data-badge]").mapNotNull { it.attr("data-badge").blankToNull() }

    private fun parseRow(
        row: Element,
        prices: Map<String, BigDecimal>
    ): ScrapedEvent? {
        val tid = row.attr("data-tid").blankToNull() ?: return null
        val eventDate = row.selectFirst("[data-eventdate]")?.attr("data-eventdate")?.let(::parseCompactDate) ?: return null
        val heading = row.textAt("a.event-title h2") ?: return null
        val programme = row.textAt("a.event-title h3")
        val act = heading.removeSuffix(":").trim().takeIf { heading.endsWith(":") && programme != null }
        val title = if (act != null) "$act: $programme" else heading.removeSuffix(":").trim()
        val badges = badgesOf(row)
        // A market is out of scope (EVENT_SCOPE.md §3.2): the `Last minute Weihnachtsmarkt` voucher and merch sale (event 17084).
        if (billsMarket(title) || badges.any(::billsMarket)) {
            logger.info { "Skipping BKA Theater performance $tid '$title': a market, out of scope" }
            return null
        }
        val note = row.textAt(".description")?.takeUnless { PREMIERE_MARKER.matches(it) }
        val startTime = clockOf(row)
        val eventType = bkaEventType(badges)
        val ticketUrl = row.selectFirst("a.bka-spielplan-btn[title^=Tickets][href]")?.absUrl("href")?.encodedUrl()
        return ScrapedEvent(
            title = title,
            subtitle = note,
            eventType = eventType ?: EventType.SHOW.name,
            typeIsFallback = eventType == null,
            eventDate = eventDate,
            startTime = startTime,
            imageUrl = row.selectFirst("img.bka-spielplan-img[src]")?.absUrl("src")?.blankToNull(),
            sourceUrl = row.selectFirst("a.event-title[href]")?.absUrl("href")?.substringBefore('?') ?: return null,
            sourceId = "${EventSource.BKA_THEATER.sourceIdPrefix}$tid",
            ticketUrl = ticketUrl,
            genre =
                badges
                    .filterNot { NON_GENRE_BADGE.matches(it) }
                    .mapNotNull(::withoutMusik)
                    .joinToString(", ")
                    .ifEmpty { null },
            pricePresale = prices[priceKey(eventDate, startTime, title)] ?: ticketUrl?.let(::platypusPrice),
            soldOut = row.selectFirst(".bka-color-rot") != null,
            artists = bkaActs(act, programme, title, eventType)
        ).forChildrenIf(childrensPhrase(row))
    }

    /**
     * The performance's clock: `data-eventtime` inside the shop link, or the plain `17:30` a row prints
     * once the shop link has gone, as it does on the day presale closes (#6367).
     */
    private fun clockOf(row: Element): LocalTime? =
        row.selectFirst("[data-eventtime]")?.attr("data-eventtime")?.let { parseTime(it, FOUR_DIGIT_CLOCK) }
            ?: row.textAt(".bka-spielplan-zeit")?.let { H_MM_CLOCK.find(it)?.value }?.let(::parseClock)

    /** The JSON-LD offer price of each performance it lists, keyed like [priceKey]. */
    private fun shopPrices(document: Document): Map<String, BigDecimal> =
        document
            .jsonLdEvents()
            .mapNotNull { node ->
                val name = node.schemaName() ?: return@mapNotNull null
                val date = node.schemaDate("startDate") ?: return@mapNotNull null
                val price = node.schemaOfferPrices().firstOrNull()
                price?.let { priceKey(date, node.schemaTime("startDate"), name) to it }
            }.toMap()

    /** The `price_single` of a Platypus Theater shop link, or null for another shop or a missing or zero price. */
    private fun platypusPrice(ticketUrl: String): BigDecimal? {
        val host = runCatching { URI(ticketUrl).host }.getOrNull() ?: return null
        if (host != PLATYPUS_HOST && !host.endsWith(".$PLATYPUS_HOST")) return null
        val value = ticketUrl.queryParameter("price_single") ?: return null
        return parsePriceValue(URLDecoder.decode(value, Charsets.UTF_8))?.takeIf { it.signum() > 0 }
    }

    private fun priceKey(
        date: LocalDate,
        time: LocalTime?,
        title: String
    ): String = "$date $time ${title.collapseWhitespace().lowercase()}"

    private fun parseCompactDate(value: String): LocalDate? = dateOrNull { LocalDate.parse(value, COMPACT_DATE) }

    /**
     * The badge less a bare `Musik` part: `Kabarett & Musik` is a Kabarett night with songs, not a music genre (event 16692).
     * It stays here, not in the shared stop list, where a `musik` key would veto `Neue Musik` (V257).
     */
    private fun withoutMusik(badge: String): String? =
        badge
            .split(BADGE_PART)
            .filterNot { it.equals("Musik", ignoreCase = true) }
            .joinToString(" & ")
            .blankToNull()

    private companion object {
        const val PLATYPUS_HOST = "platypus-theater.de"

        /** A note that marks the performance, not the show: `Premiere`, `WELTPREMIERE`. */
        val PREMIERE_MARKER = Regex("""(?:welt|berlin)?premiere""", RegexOption.IGNORE_CASE)

        /** Badges that mark the performance or its broadcast, not the kind of show. */
        val NON_GENRE_BADGE = Regex("""(?:welt|berlin)?premiere|live & stream""", RegexOption.IGNORE_CASE)

        val BADGE_PART = Regex("""\s*&\s*""")
    }
}

/**
 * The type the badges name, or null when none does: a concert, then a party (`Silvesterparty`, #7404), then comedy and
 * Kabarett, then a reading or a talk, then a staged show. The badges are the house's own formats (`Neuköllnical`,
 * `Voll-Playback-Theater`), so they match by word stem.
 */
internal fun bkaEventType(badges: List<String>): String? {
    val text = badges.joinToString(" ").lowercase()
    return when {
        "konzert" in text -> EventType.CONCERT.name
        "party" in text -> EventType.PARTY.name
        COMEDY_STEMS.any { it in text } -> EventType.COMEDY.name
        READING_STEMS.any { it in text } -> EventType.READING.name
        SHOW_STEMS.any { it in text } -> EventType.SHOW.name
        else -> null
    }
}

/**
 * The acts a row bills. The heading names them before its colon (`Rachel Intervention & Yvonne
 * Nightstand:`), except for a house series, whose programme line names the act. A heading with no
 * colon names a production, and bills nobody unless the night is a concert. A `präsentiert` names
 * the presenting act, `& Friends` or `und Band` its unnamed company, and a `liebt …` tail the act's
 * series: `Schwester Cordula liebt Groschenromane` bills Schwester Cordula (event 17056). A party heading
 * (`Die Party geht weiter:`) names the night, and its programme line names the DJs as one act (#7377).
 */
internal fun bkaActs(
    act: String?,
    programme: String?,
    title: String,
    eventType: String?
): List<ScrapedArtist> {
    if (act != null && programme != null && PARTY_HEADING.containsMatchIn(act)) {
        return listOf(programme.replace(DJ_LABEL, "").trim())
            .filterNot { it.isBlank() || isNonArtistName(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.DJ, titleDerived = true) }
    }
    val names =
        when {
            act != null && act.lowercase() in HOUSE_SERIES -> programme
            act != null -> act
            eventType == EventType.CONCERT.name && title.lowercase() !in HOUSE_SERIES -> title
            else -> null
        } ?: return emptyList()
    return names
        .replace(PRESENTS, "")
        .replace(UNNAMED_COMPANY, "")
        .replace(SERIES_TAIL, "")
        .split(VERSUS)
        .flatMap(::splitSegmentOnConjunctions)
        .mapNotNull { it.blankToNull() }
        .filterNot(::isNonArtistName)
        .map { ScrapedArtist(name = it, titleDerived = true) }
}

/** Series the house runs under its own name: the act stands in the programme line. */
private val HOUSE_SERIES = setOf("unerhörte musik", "intervention berlin")

private val PRESENTS = Regex("""\s+präsentiert$""", RegexOption.IGNORE_CASE)
private val UNNAMED_COMPANY = Regex("""\s+(?:&|und)\s+(?:friends|band)$""", RegexOption.IGNORE_CASE)
private val SERIES_TAIL = Regex("""\s+liebt\s+\S.*$""", RegexOption.IGNORE_CASE)
private val PARTY_HEADING = Regex("""\bparty\b""", RegexOption.IGNORE_CASE)
private val DJ_LABEL = Regex("""^djs?(?:\s+team)?\s+""", RegexOption.IGNORE_CASE)
private val VERSUS = Regex("""\s+(?:versus|vs\.?)\s+""", RegexOption.IGNORE_CASE)

private val COMEDY_STEMS = listOf("comedy", "komedy", "kabarett", "kasperett", "impro", "stand-up", "satir")
private val READING_STEMS = listOf("lesung", "leseshow", "talk")
private val SHOW_STEMS = listOf("show", "revue", "theater", "drag", "musical", "neuköllnical", "puppen", "performance")
