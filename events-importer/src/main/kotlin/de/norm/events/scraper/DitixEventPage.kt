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
    /** The text before the page's first labelled block, without contact details. */
    val description: String?,
    /** The `ab` amount of the presale line under `EINTRITT` or `Einlass & Tickets`. */
    val pricePresale: BigDecimal?,
    /** The style lines under `MUSIK`, comma-separated, without the `by …` credit. */
    val genre: String?,
    /** The site under `WEBSEITE`, as an `https://` URL. */
    val website: String?
)

/**
 * The event of a ditix ticket shop's page (`<shop>.ditix.shop/event/<code>`). The page is server-rendered by
 * Next.js, and `__NEXT_DATA__` → `props.pageProps.event` holds the name, the start and end as epoch milliseconds,
 * and the description as HTML. The promoter writes the description: prose, then blocks that open with a label
 * line (`DATUM`, `MUSIK`, `EINTRITT`, `PARTYHOTLINE`, `WEBSEITE`, in capitals or as `Musik:`). The blocks are
 * read for the price, the styles and the website; the hotline, the table booking and the address are not event
 * text. Null when the page has no such payload. Only the event page is read, never the checkout.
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
    val firstLabelled = blocks.indexOfFirst { labelOf(it) != null }.takeIf { it >= 0 } ?: blocks.size
    val sections = sections(blocks.drop(firstLabelled))
    return DitixEventPage(
        name = event.stringOrNull("name"),
        start = event.berlinTime("timestampStart"),
        end = event.berlinTime("timestampEnd"),
        description =
            blocks
                .take(firstLabelled)
                .joinToString("\n\n")
                .blankToNull()
                ?.let(::stripContactDetails),
        pricePresale =
            (sections["EINTRITT"].orEmpty() + sections["EINLASS & TICKETS"].orEmpty())
                .firstOrNull(
                    PRESALE::containsMatchIn
                )?.let(::parsePriceValue),
        genre = sections["MUSIK"]?.let(::styles),
        website = sections["WEBSEITE"]?.firstNotNullOfOrNull { DOMAIN.find(it)?.value }?.let { "https://$it" }
    )
}

/** Whether [url] is a ditix shop's event page, `https://<shop>.ditix.shop/event/<code>`. */
fun isDitixEventPage(url: String): Boolean = DITIX_EVENT_PAGE.matches(url)

private fun JsonNode.berlinTime(field: String): ZonedDateTime? = path(field).takeIf { it.isNumber }?.let { Instant.ofEpochMilli(it.asLong()).atZone(BERLIN) }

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

private val PRESALE = Regex("""\b(?:VVK|Vorverkauf)\b""", RegexOption.IGNORE_CASE)

private val STYLE_SEPARATOR = Regex("""\s*[,·+]\s*""")

private val LEADING_SYMBOLS = Regex("""^[^\p{L}\p{N}]+""")

private val DOMAIN = Regex("""(?<=^|[\s/])(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,}(?=/|\s|$)""", RegexOption.IGNORE_CASE)
