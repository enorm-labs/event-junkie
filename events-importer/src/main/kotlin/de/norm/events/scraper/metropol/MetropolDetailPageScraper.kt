package de.norm.events.scraper.metropol

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ISO_DATE_LENGTH
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.germanDecimals
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.promoterFromCredit
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.splitPromoterCredit
import de.norm.events.scraper.stripRelocationPrefix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import java.math.BigDecimal

/**
 * Pure HTML parser for Metropol Berlin event detail pages (`/event/<iso-date-slug>/`).
 *
 * One `header.ehero`: a `.ehero__promoter` credit (`Trinity Music <span>presents</span>`), the
 * `h1.ehero__title` headliner, an optional `.ehero__tour` subtitle and `.ehero__support` line, a
 * `time.ehero__date[datetime]`, a `dl.ehero__times` of `Einlass` / `Beginn` pairs, an optional
 * `.ev__badge` (`Verlegt`, `Verschoben`) and a `.ehero__media img` poster. Below it, an optional
 * `.notice` that explains the badge, an `.einfo__actions a.btn` ticket link and the `.ebody__text`
 * description. A night with a fixed price adds a `dl.einfo__grid` with `Vorverkauf` / `18€`; a price in
 * the description stays prose. The page's `Demnächst` list repeats overview rows, so every selector is scoped.
 *
 * The description keeps its bold and italic (#5983): the venue sets album titles and quotes in italic, and act
 * names in bold. The type and DJ rules read the plain copy, [stripMarkupOrNull] of it, so no marker reaches a name.
 *
 * The page carries no category, so its type is a party only when the text says so (#3415, event
 * 14867); otherwise the overview's category fills the gap.
 *
 * The notice is the status note: `vom Columbia Theater ins Metropol verlegt` and `vom 02.10.26 auf
 * den 10.09.27 verschoben` sit on the row the show moved to, and `resolveRelocation` and
 * `resolvePostponement` decide which end this row is (#1551, #2206).
 *
 * Primary for everything except the category and the support acts, which the importer takes from
 * the overview (see [MetropolWebsiteImporter.fillGapsFromOverview]).
 *
 * @see MetropolOverviewPageScraper for the listing parser (discovery, category, support acts, fallback).
 * @see MetropolWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://metropol-berlin.de/event/2027-02-05-spite-emmure/">Example detail page</a>
 */
class MetropolDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without an `h1` title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val rawTitle = document.textAt("h1.ehero__title") ?: document.textAt("h1")
        if (rawTitle == null) {
            logger.warn { "Metropol detail page has no title, skipping" }
            return null
        }
        val slug = extractEventSlug(sourceUrl, "/event/")
        val times = parseFacts(document, "dl.ehero__times")
        val description = document.selectFirst(".ebody__text")?.descriptionText(keepMarkup = true)
        val plainDescription = stripMarkupOrNull(description)
        val title = cleanEventTitle(stripRelocationPrefix(rawTitle)).text
        val eventType = metropolDetailEventType(plainDescription)

        return ScrapedEvent(
            title = title,
            subtitle = document.textAt(".ehero__tour"),
            description = description,
            eventType = eventType,
            eventDate =
                parseIsoDate(slug.take(ISO_DATE_LENGTH))
                    ?: document.attrAt("time.ehero__date[datetime]", "datetime")?.take(ISO_DATE_LENGTH)?.let(::parseIsoDate)
                    ?: UNRESOLVED_EVENT_DATE,
            doorsTime = parseMetropolTime(times[DOORS_LABEL]),
            startTime = parseMetropolTime(times[START_LABEL]),
            imageUrl = document.attrAt(".ehero__media img[src]", "src")?.takeIf { it.startsWith("http") },
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.METROPOL.sourceIdPrefix}$slug",
            ticketUrl = document.hrefAt(".einfo__actions a.btn"),
            pricePresale = parseMetropolPrice(parseFacts(document, "dl.einfo__grid")[PRESALE_LABEL], sourceUrl),
            soldOut = cleanEventTitle(rawTitle).soldOut,
            status = parseEventStatus("${document.textAt(".ehero .ev__badge").orEmpty()} $rawTitle"),
            statusNote = document.textAt(".notice p") ?: rawTitle,
            promoters = promoterFromCredit(document.textAt(".ehero__promoter"))?.let(::splitPromoterCredit).orEmpty().filterNot(HOUSE_CREDIT::matches),
            artists = if (eventType == EventType.PARTY.name) metropolDjs(plainDescription) else emptyList()
        )
    }

    /** The pairs of the [list], keyed by the lower-cased `dt` label: `einlass` → `17:00`. */
    private fun parseFacts(
        document: Document,
        list: String
    ): Map<String, String> =
        document.select("$list dt").associate { dt ->
            dt.text().trim().lowercase() to dt.nextElementSibling()?.text().orEmpty()
        }

    /** The price of a [fact] with one figure, `18€`. In `18-25€` only the `25` carries a sign, so a fact with more figures is refused. */
    private fun parseMetropolPrice(
        fact: String?,
        sourceUrl: String
    ): BigDecimal? {
        if (fact.isNullOrBlank()) return null
        val price = parsePriceValue(fact).takeIf { germanDecimals(fact).size == 1 }
        if (price == null) logger.warn { "Metropol price '$fact' is not a single amount, skipping it: $sourceUrl" }
        return price
    }
}

/**
 * The type the detail text alone gives: a party when the blurb calls the night a party format, as
 * PARTY101's `Throwback-Party` under `Konzert` (#3415), or bills DJs (event 14867); otherwise `null`.
 */
private fun metropolDetailEventType(description: String?): String? =
    when {
        description != null && PARTY_FORMAT.containsMatchIn(description) -> EventType.PARTY.name
        metropolDjs(description).isNotEmpty() -> EventType.PARTY.name
        else -> null
    }

/**
 * The overview's type from its [category]. An empty category is the title's cue or a concert, the
 * house being a concert hall: `Fest` is a festival (event 14868). The detail page's
 * [metropolDetailEventType] overrides it.
 */
internal fun metropolEventType(
    category: String?,
    title: String,
    subtitle: String?
): String? = if (!category.isNullOrBlank()) mapEventType(category) else inferConcertVenueType(title, subtitle, FESTIVAL_KEYWORDS)

/**
 * The DJs a text line `Mit den DJs Stern von Avalon und ITZY` bills, in order. A line that runs on into prose,
 * `Mit DJ PHELLIX und DJ SIAAH erwartet euch eine Nacht …`, bills only the names before it (#6678).
 */
private fun metropolDjs(description: String?): List<ScrapedArtist> =
    DJ_LINE
        .find(description.orEmpty())
        ?.groupValues
        ?.get(1)
        ?.let(::beforeProse)
        ?.let(::splitDjList)
        .orEmpty()
        .map { it.replace(DJ_PREFIX, "").trim() }
        .filter { it.isNotEmpty() && !isNonArtistName(it) }
        .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }

/**
 * The name list up to the first two lowercase words in a row that are no joiner: `erwartet euch`. One lowercase word
 * between capitals is part of a name, `Stern von Avalon`.
 */
private fun beforeProse(list: String): String {
    val words = list.split(WHITESPACE)
    val proseStart = words.indices.firstOrNull { i -> i + 1 < words.size && isProseWord(words[i]) && isProseWord(words[i + 1]) }
    return if (proseStart == null) list else words.take(proseStart).joinToString(" ")
}

private fun isProseWord(word: String): Boolean = word.firstOrNull()?.isLowerCase() == true && word.lowercase() !in DJ_JOINERS

private val DJ_JOINERS = setOf("und", "and", "&", "b2b", "x")

/** A `DJ ` before one name of the list, `Mit DJ PHELLIX und DJ SIAAH`. */
private val DJ_PREFIX = Regex("""^\s*DJ\s+""", RegexOption.IGNORE_CASE)

/** The words a blurb uses for a party night billed under another category. */
private val PARTY_FORMAT = Regex("""(?<!\p{L})(?:partyformat|throwback-party)""", RegexOption.IGNORE_CASE)

/** `Berlin Bowie Fest 2027`: a festival. `Festival` is a shared cue already. */
private val FESTIVAL_KEYWORDS = mapOf("fest" to EventType.FESTIVAL.name)

/** A line `Mit den DJs <names>` or `Mit DJ <name>`. */
private val DJ_LINE = Regex("""(?im)^\s*mit\s+(?:den\s+)?DJs?\s+(.+?)\s*$""")

/**
 * The house crediting its own night, `Metropol Berlin <span>presents</span>` (ABOMINATION), or one half of a
 * co-credit, `Metropol Berlin & Pyramid Party` (#5847). The shared venue-as-promoter filter compares slugs,
 * and `metropol-berlin` is not the venue's `metropol`.
 */
private val HOUSE_CREDIT = Regex("""metropol(?:\s+berlin)?""", RegexOption.IGNORE_CASE)

/** The `dt` labels of `dl.ehero__times`. */
private const val DOORS_LABEL = "einlass"
private const val START_LABEL = "beginn"

/** The `dt` label of `dl.einfo__grid`. */
private const val PRESALE_LABEL = "vorverkauf"
