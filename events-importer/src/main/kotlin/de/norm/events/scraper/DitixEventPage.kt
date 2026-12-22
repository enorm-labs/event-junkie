package de.norm.events.scraper

import de.norm.events.common.BERLIN
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Instant
import java.time.ZonedDateTime

private val logger = KotlinLogging.logger {}

/** What a ditix shop's event page says about one night, read by [readDitixEventPage]. */
data class DitixEventPage(
    val name: String?,
    val start: ZonedDateTime?,
    val end: ZonedDateTime?,
    /** The text before the page's practical part, without contact details. */
    val description: String?,
    /** The first amount on the practical part's `VVK` or `Vorverkauf` line: the lowest tier, `11` in `Vorverkauf: 11 I 14 €`. */
    val pricePresale: BigDecimal?,
    /** The first euro amount on the practical part's `Abendkasse` line. */
    val priceBoxOffice: BigDecimal?,
    /** The style lines under `MUSIK`, comma-separated, without the `by …` credit. */
    val genre: String?,
    /** The site under `WEBSEITE`, as an `https://` URL. */
    val website: String?
)

/**
 * The event of a ditix ticket shop's page (`<shop>.ditix.shop/event/<code>`). The page is server-rendered by
 * Next.js, and `__NEXT_DATA__` → `props.pageProps.event` holds the name, the start and end as epoch milliseconds,
 * and the description as HTML. The promoter writes the description: prose, then a practical part. That part opens
 * with a block whose first line is a label (`DATUM`, `MUSIK`, `EINTRITT`, `WEBSEITE`, in capitals or as `Musik:`)
 * or a bare date (`16.01.27`). It is read for the prices, the styles and the website; its hotline, table booking
 * and address are not event text. Null when the page has no such payload. Only the event page is read, never the checkout.
 */
fun readDitixEventPage(document: Document): DitixEventPage? {
    val event =
        document
            .selectFirst("script#__NEXT_DATA__")
            ?.data()
            ?.let { SCRAPER_JSON.readTreeOrNull(it, logger) { "ditix page data is not JSON, skipping the page" } }
            ?.path("props")
            ?.path("pageProps")
            ?.path("event")
            ?.takeIf { it.isObject }
            ?: return null
    val blocks =
        event
            .stringOrNull("description")
            ?.let(::descriptionTextOf)
            ?.split(PARAGRAPH)
            .orEmpty()
    val practical = blocks.indexOfFirst(::opensPracticalPart).takeIf { it >= 0 } ?: blocks.size
    val sections = sections(blocks.drop(practical))
    val priceLines = blocks.drop(practical).flatMap { it.lines() }.filter { EURO.containsMatchIn(it) }
    return DitixEventPage(
        name = event.stringOrNull("name"),
        start = event.berlinTime("timestampStart"),
        end = event.berlinTime("timestampEnd"),
        description =
            blocks
                .take(practical)
                .joinToString("\n\n")
                .blankToNull()
                ?.let(::stripContactDetails),
        pricePresale = priceLines.firstNotNullOfOrNull { line -> PRESALE.find(line)?.let { germanDecimals(line.substring(it.range.last + 1)).firstOrNull() } },
        priceBoxOffice = priceLines.firstOrNull(BOX_OFFICE::containsMatchIn)?.let(::parsePriceValue),
        genre = sections["MUSIK"]?.let(::styles),
        website = sections["WEBSEITE"]?.firstNotNullOfOrNull { DOMAIN.find(it)?.value }?.let { "https://$it" }
    )
}

/**
 * This listing row with what its ditix [page] adds: the text, the end, the prices and the styles, each only where
 * the page has one. The row's own title, date and start stay. The page's website credits the stored promoter
 * whose site has its host.
 */
fun ScrapedEvent.withDitixPage(page: DitixEventPage): ScrapedEvent {
    val end = page.end?.takeIf { it.toLocalDate() >= eventDate }
    return copy(
        description = page.description ?: description,
        endDate = end?.toLocalDate() ?: endDate,
        endTime = end?.toLocalTime() ?: endTime,
        pricePresale = page.pricePresale ?: pricePresale,
        priceBoxOffice = page.priceBoxOffice ?: priceBoxOffice,
        genre = page.genre ?: genre,
        promoterLinks = promoterLinks + listOfNotNull(page.website)
    )
}

/** Whether [url] is a ditix shop's event page, `https://<shop>.ditix.shop/event/<code>`. */
fun isDitixEventPage(url: String): Boolean = DITIX_EVENT_PAGE.matches(url)

private fun JsonNode.berlinTime(field: String): ZonedDateTime? = path(field).takeIf { it.isNumber }?.let { Instant.ofEpochMilli(it.asLong()).atZone(BERLIN) }

/** Whether [block] opens the practical part: with a label, or with a bare date such as `16.01.27`. */
private fun opensPracticalPart(block: String): Boolean = labelOf(block) != null || BARE_DATE.matches(block.lineSequence().first())

/** The label a block opens with, upper case, or null for a block of prose. */
private fun labelOf(block: String): String? =
    LABEL
        .matchEntire(block.lineSequence().first())
        ?.groupValues
        ?.get(1)
        ?.uppercase()
        ?.replace(WHITESPACE, " ")
        ?.takeIf { it in LABELS }

/** The lines under each label, up to the next label: a label alone in its block keeps the blocks after it. */
private fun sections(blocks: List<String>): Map<String, List<String>> {
    val sections = linkedMapOf<String, MutableList<String>>()
    var current: String? = null
    blocks.forEach { block ->
        val label = labelOf(block)
        if (label != null) current = label
        val lines = if (label != null) block.lines().drop(1) else block.lines()
        current?.let { sections.getOrPut(it) { mutableListOf() }.addAll(lines) }
    }
    return sections
}

/** The lines that list styles (`Pop · Dance · RnB`), not a sentence about them and not the `by` credit. */
private fun styles(lines: List<String>): String? =
    lines
        .filter { STYLE_SEPARATOR.containsMatchIn(it) && !it.trimStart().startsWith("by ", ignoreCase = true) }
        .flatMap { it.split(STYLE_SEPARATOR) }
        .map { it.replace(LEADING_SYMBOLS, "").trim() }
        .filter { it.isNotEmpty() }
        .joinToString(", ")
        .blankToNull()

private val DITIX_EVENT_PAGE = Regex("""https://[a-z0-9-]+\.ditix\.shop/event/[a-z0-9]+/?""", RegexOption.IGNORE_CASE)

private val PARAGRAPH = Regex("""\n{2,}""")

/** A label line: symbols, the label, an optional colon (`📅 Datum:`, `EINTRITT`). */
private val LABEL = Regex("""^[^\p{L}]*(\p{L}[\p{L} &]*?)\s*:?\s*$""")

private val LABELS =
    setOf(
        "DATUM",
        "MUSIK",
        "EINTRITT",
        "EINLASS & TICKETS",
        "TICKETS",
        "SPECIALS",
        "PARTYHOTLINE",
        "TISCH RESERVIERUNG",
        "TISCHRESERVIERUNG",
        "LOCATION",
        "WEBSEITE"
    )

private val BARE_DATE = Regex("""^[^\p{L}\p{N}]*\d{1,2}\.\d{1,2}\.(?:\d{2}|\d{4})?\s*$""")

private val EURO = Regex("""€|\bEUR\b""")

private val BOX_OFFICE = Regex("""\bAbendkasse\b""", RegexOption.IGNORE_CASE)

private val PRESALE = Regex("""\b(?:VVK|Vorverkauf)\b""", RegexOption.IGNORE_CASE)

private val STYLE_SEPARATOR = Regex("""\s*[,·+]\s*""")

private val LEADING_SYMBOLS = Regex("""^[^\p{L}\p{N}]+""")

private val DOMAIN = Regex("""(?<=^|[\s/])(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,}(?=/|\s|$)""", RegexOption.IGNORE_CASE)
