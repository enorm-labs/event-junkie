package de.norm.events.scraper.binuu

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode

/**
 * Pure parser for Bi Nuu detail pages (`/de/events/<id>`), the primary data source: the
 * embedded `data.item` payload ([BinuuSvelteKitPayload]) is a superset of the overview entry,
 * adding doors time, description (`text`), ticket URL, promoters and the `performers` roster.
 * Roles come from the structured data: every performer is kept, tagged `SUPPORT` when it appears
 * in the `subtitle_2` support/guest line, else `HEADLINER`; if every performer is support, the
 * first is promoted. A party that lists its own name as its performer ("Cheers!", event 12478) bills nobody: the name is
 * the night's, not a DJ's. One performer `X & Y` is two acts when the blurb calls them a pair ("Die beiden …", #5086);
 * any other `&` is part of one act's name.
 *
 * Promoters come from `promoters[]`; a page without one may credit its organiser in a paragraph of the blurb,
 * `Veranstalter: Fandom Night` (event 17273), read by [binuuOrganisers].
 *
 * The blurb keeps its bold and italic (#6023): the venue bolds each act's name where the blurb introduces it. The
 * pair rule reads the plain copy, [stripMarkupOrNull] of the blurb.
 *
 * @see BinuuOverviewPageScraper for overview parsing (discovery, fallback).
 * @see BinuuWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://binuu.de/de/events/inzpqdgvi1eab2q">Example detail page</a>
 */
class BinuuDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without a parseable `item` payload or
     * the required id/title.
     *
     * @param sourceUrl the event's URL, [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId]
     * confirmation.
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val item = BinuuSvelteKitPayload.dataNode(document, "item", '{')
        if (item == null || !item.isObject) {
            logger.warn { "Detail page has no Bi Nuu item payload, skipping" }
            return null
        }
        val id = item.stringOrNull("id") ?: item.stringOrNull("dbId")
        if (id == null) {
            logger.warn { "Detail page has no event id, skipping" }
            return null
        }
        val title = item.stringOrNull("title")
        if (title == null) {
            logger.warn { "Detail page has no event title, skipping" }
            return null
        }

        val start = item.stringOrNull("start")
        val subtitle = item.stringOrNull("subtitle")
        val description = binuuDescription(item.stringOrNull("text"))
        val plainDescription = stripMarkupOrNull(description)
        val eventType = inferBinuuEventType(title, subtitle)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            // No category field, so the type is inferred from title/subtitle (inferBinuuEventType).
            eventType = eventType,
            // Detail pages carry the real date; the sentinel only if absent, then fillGapsFromOverview.
            eventDate = parseBinuuDate(start) ?: UNRESOLVED_EVENT_DATE,
            doorsTime = parseBinuuTime(item.stringOrNull("doors")),
            startTime = parseBinuuTime(start),
            imageUrl = item.binuuImageUrl(),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.BINUU.sourceIdPrefix}$id",
            ticketUrl = parseTicketUrl(item),
            soldOut = item.path("soldout").asBoolean(),
            status = mapBinuuStatus(item.stringOrNull("eventStatus"), item.stringOrNull("startOld")),
            statusNote = binuuRelocationNote(item.stringOrNull("eventStatus"), item.stringOrNull("locationNew"), item.stringOrNull("locationArticle")),
            artists = parseArtists(item, title, eventType, plainDescription),
            promoters = parsePromoters(item).ifEmpty { binuuOrganisers(plainDescription) },
            promoterWebsites = parsePromoterWebsites(item)
        )
    }

    /**
     * The first ticket URL from `tickets[]`, stray whitespace stripped (a rogue space after `?`).
     * `null` without an absolute URL; some events sell only via a link in the description.
     */
    private fun parseTicketUrl(item: JsonNode): String? =
        item.path("tickets").firstNotNullOfOrNull { ticket ->
            ticket.stringOrNull("url")?.filterNot(Char::isWhitespace)?.takeIf { it.startsWith("http") }
        }

    /** Extracts promoter names from the `promoters[]` array, deduplicated in order. */
    private fun parsePromoters(item: JsonNode): List<String> =
        item
            .path("promoters")
            .mapNotNull { it.stringOrNull("title") }
            .distinct()

    /** The `url` beside each promoter's `title`, where the venue links one (#1319). */
    private fun parsePromoterWebsites(item: JsonNode): Map<String, String> =
        item
            .path("promoters")
            .mapNotNull { promoter ->
                val title = promoter.stringOrNull("title") ?: return@mapNotNull null
                val url = promoter.stringOrNull("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                title to url
            }.toMap()

    /**
     * The roster from `performers`, `SUPPORT` when the name appears in `subtitle_2`, else
     * `HEADLINER`; non-artist names dropped; the first promoted if every one was support. At a party, a performer named
     * as the title is the party's name. A pair billed as one performer splits ([pairActs]).
     */
    private fun parseArtists(
        item: JsonNode,
        title: String,
        eventType: String,
        description: String?
    ): List<ScrapedArtist> {
        val partyName = if (eventType == EventType.PARTY.name) folded(title) else null
        val performers =
            item
                .stringList("performers")
                .filterNot { isNonArtistName(it) || folded(it) == partyName }
                .flatMap { pairActs(it, description) }
                .distinct()
        if (performers.isEmpty()) return emptyList()

        val supportLine = item.stringOrNull("subtitle_2")?.lowercase().orEmpty()
        val supportFlags = performers.map { supportLine.isNotBlank() && supportLine.contains(it.lowercase()) }
        val hasHeadliner = supportFlags.any { !it }

        return performers.mapIndexed { index, name ->
            val role =
                when {
                    // Guarantee a headliner: promote the first act when subtitle_2 marked them all as support.
                    !hasHeadliner && index == 0 -> ArtistRole.HEADLINER

                    supportFlags[index] -> ArtistRole.SUPPORT

                    else -> ArtistRole.HEADLINER
                }
            ScrapedArtist(name = name, role = role)
        }
    }

    /**
     * [performer] as its two acts when it joins two names with ` & ` and [description] calls them a pair, else whole.
     * The split honours [splitSegmentOnConjunctions]'s guards, so `Simon & Garfunkel` and `X & Friends` stay whole.
     */
    private fun pairActs(
        performer: String,
        description: String?
    ): List<String> {
        if (!performer.contains(" & ") || description == null || !PAIR_WORDING.containsMatchIn(description)) return listOf(performer)
        val acts = splitSegmentOnConjunctions(performer)
        return if (acts.size == 2) acts else listOf(performer)
    }

    /** Case, spacing and punctuation folded away, so `Cheers!` matches `cheers`. */
    private fun folded(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

    private companion object {
        /**
         * Blurb wording that names two people as a pair. The venue's text can glue a word to the next
         * (`Die beidenerfolgreichen`), so `die beiden` and `the duo of` need no boundary after them.
         */
        val PAIR_WORDING =
            Regex("""(?<!\p{L})(?:die beiden|the duo of)|(?<!\p{L})(?:beide|the two)(?!\p{L})""", RegexOption.IGNORE_CASE)
    }
}

/**
 * The HTML `text` blurb with its bold and italic, a blank line between paragraphs, falling back to the whole
 * fragment without `<p>`. `null` when empty.
 */
internal fun binuuDescription(html: String?): String? {
    if (html.isNullOrBlank()) return null
    val fragment = Jsoup.parseBodyFragment(html)
    val paragraphs = fragment.select("p").mapNotNull { it.descriptionText(keepMarkup = true) }
    val text = if (paragraphs.isNotEmpty()) paragraphs.joinToString("\n\n") else fragment.body().descriptionText(keepMarkup = true)
    return text?.takeIf { it.isNotBlank() }
}

/**
 * The organisers a plain [description] credits at the end of a line, `Veranstalter: Fandom Night` or, in the English half,
 * `Organizer: Fandom Night`, once each. The label needs its colon and the credit ends the line, so prose that names a
 * `Party Arty-Veranstalter` names nobody. The venue can run the credit on from other fields,
 * `… Konzertbeginn: 20:00 Uhr Veranstalter: NIPPONGAKU`.
 */
internal fun binuuOrganisers(description: String?): List<String> =
    description
        ?.lines()
        .orEmpty()
        .mapNotNull {
            ORGANISER_CREDIT
                .find(it)
                ?.groupValues
                ?.get(1)
                ?.trimEnd('.')
        }.distinct()

private val ORGANISER_CREDIT = Regex("""(?:^|\s)(?:Veranstalter(?:\*in)?|Organi[sz]er)\s*:\s*([^:]{1,60}?)\s*$""", RegexOption.IGNORE_CASE)
