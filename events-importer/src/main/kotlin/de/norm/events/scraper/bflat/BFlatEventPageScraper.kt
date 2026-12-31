package de.norm.events.scraper.bflat

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.germanDecimals
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.labelledClock
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Reads a B-Flat event page into its listing event. Its one text block holds, a paragraph each: the style
 * (`Afrojazz, Soul`), `Doors open: 20:00 – Concert: 21:00`, the line-up, the German blurb, the links, the English
 * blurb and the price (`30/25 €`, `Eintritt: 3 €`).
 *
 * - **The doors line in the text is the night's own.** The page's tag repeats the usual `20:00`, also on New Year's Eve.
 * - **The first price is the full one**, the second the reduced one, which has no field.
 * - **The line-up bills only a night whose title names no act**: `Name (instrument), …`. A jam session names its host in
 *   that place instead: `die legendäre Jam Session mit Robin Draganiç` (event 22475).
 *
 * A page without an `article.eventitem` yields null, so the run keeps what the page stored last time.
 */
class BFlatEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val article = document.selectFirst("article.eventitem") ?: return null
        val paragraphs = article.select(".sqs-html-content p").filter { it.text().isNotBlank() }
        val doorsAt = paragraphs.indexOfFirst { labelledClock(it.text(), DOORS_LABELS) != null }
        val head = if (doorsAt >= 0) paragraphs.take(doorsAt) else emptyList()
        val body = paragraphs.drop(doorsAt + 1)
        val doorsLine = paragraphs.getOrNull(doorsAt)?.text()
        val priceLine = body.firstOrNull { PRICE_LINE.matches(it.text().trim()) }?.text()
        val free = body.any { it.text().length <= SHORT_LINE && hasFreeEntryPhrase(it.text()) }
        val lineup =
            body
                .firstOrNull()
                ?.text()
                ?.let { line -> lineup(line).ifEmpty { jamHost(line) } }
                .orEmpty()
        val (original, alt) = blurbs(body.filterNot { it.text() == priceLine })
        return event.copy(
            genre =
                head
                    .singleOrNull()
                    ?.text()
                    ?.trim()
                    ?.takeIf { STYLE.matches(it) && !JAM_SESSION.containsMatchIn(it) }
                    ?.replace(ELLIPSIS, ", ")
                    ?.trimEnd(',', ' ') ?: event.genre,
            doorsTime = labelledClock(doorsLine, DOORS_LABELS) ?: event.doorsTime,
            startTime = labelledClock(doorsLine, "concert|$START_LABELS") ?: event.startTime,
            description = original,
            descriptionAlt = alt,
            priceBoxOffice = priceLine?.let { germanDecimals(it).firstOrNull() },
            free = free,
            artists = event.artists.ifEmpty { lineup }
        )
    }

    /** The blurbs on either side of the link paragraphs, the line-up line at the head of each. */
    private fun blurbs(body: List<Element>): Pair<String?, String?> {
        val lineupLine = body.firstOrNull()?.takeIf { lineup(it.text()).isNotEmpty() || LABELLED_LINEUP.containsMatchIn(it.text()) }
        val rest = if (lineupLine != null) body.drop(1) else body
        val groups =
            rest
                .fold(mutableListOf(mutableListOf<Element>())) { groups, paragraph ->
                    if (isLinkOnly(paragraph)) groups.add(mutableListOf()) else groups.last().add(paragraph)
                    groups
                }.filter { it.isNotEmpty() }

        fun text(group: List<Element>?): String? =
            group
                ?.let { listOfNotNull(lineupLine) + it }
                ?.mapNotNull { it.descriptionText(keepMarkup = true) }
                ?.joinToString("\n\n")
                ?.ifEmpty { null }
        return text(groups.firstOrNull().orEmpty()) to groups.getOrNull(1)?.let(::text)
    }

    private fun isLinkOnly(paragraph: Element): Boolean = paragraph.select("a").text().trim() == paragraph.text().trim()

    /** `Fuasi (ts), Geoffroy De Masure (tb), …`, or none when fewer than half the items read as a musician. */
    private fun lineup(line: String): List<ScrapedArtist> {
        val items = line.split(TOP_LEVEL_COMMA).map { it.trim() }.filter { it.isNotEmpty() }
        val names =
            items
                .mapNotNull {
                    MUSICIAN
                        .matchEntire(it)
                        ?.groupValues
                        ?.get(1)
                        ?.trim()
                }.filter { it.split(' ').size <= MAX_NAME_WORDS }
        if (names.isEmpty() || names.size * 2 < items.size) return emptyList()
        return names.distinct().map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
    }

    private fun jamHost(line: String): List<ScrapedArtist> =
        listOfNotNull(JAM_HOST.find(line)?.let { ScrapedArtist(name = it.groupValues[1], role = ArtistRole.HEADLINER) })

    private companion object {
        const val SHORT_LINE = 60
        const val MAX_NAME_WORDS = 4

        /** `Afrojazz, Soul`, `Soul Jazz…Groove Jazz`: a few words, no digits and no sentence. */
        val STYLE = Regex("""[\p{L} ,/&+.…-]{3,60}""")
        val ELLIPSIS = Regex("""\s*(?:…|\.{2,})\s*""")
        val JAM_SESSION = Regex("""jam\s*session""", RegexOption.IGNORE_CASE)

        /** The first and last name after `Jam Session mit`, two or three capitalised words. */
        val JAM_HOST = Regex("""(?i:jam\s*session\s+mit)\s+(\p{Lu}[\p{L}'’-]+(?:\s+\p{Lu}[\p{L}'’-]+){1,2})""")

        /** `30/25 €`, `Eintritt: 3 €`. */
        val PRICE_LINE = Regex("""(?i)(?:eintritt\s*:?\s*)?\d+(?:[.,]\d{1,2})?(?:\s*/\s*\d+(?:[.,]\d{1,2})?)*\s*(?:€|eur|euro)""")

        /** A comma outside brackets: `Christof Griese (ts, Saxello, fl), Franz Bauer (vib)`. */
        val TOP_LEVEL_COMMA = Regex(""",(?![^()]*\))""")

        /** `Tal Balshai (p)`, `Gur Liraz ()`, `Special Guest: Matt Shapiro (p, keys)`. */
        val MUSICIAN = Regex("""(?i)(?:special\s+guest:\s*)?([^():,]+?)\s*\([^()]*\)\.?""")

        /** A line-up set out by section: `Reeds: Otto Hirte, …, Trumpets: …`. */
        val LABELLED_LINEUP = Regex("""^\p{L}+:\s*\p{L}""")
    }
}
