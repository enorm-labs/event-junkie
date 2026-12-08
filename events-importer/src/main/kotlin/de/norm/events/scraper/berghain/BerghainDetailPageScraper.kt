package de.norm.events.scraper.berghain

import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isBoxOfficeLabel
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.splitPromoterCredit
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.net.URI
import java.time.Instant

/**
 * Pure HTML parser for Berghain `/de/event/<id>/` detail pages.
 *
 * The enrichment source: poster image, ticket-shop link, presale / box-office (`Abendkasse`)
 * prices with an `ausverkauft` marker, a prose description the listing lacks, and the running
 * order's set times. It re-parses the core fields (title, date, times, floor) from the same
 * markup so it is self-sufficient as the merge's primary event. Its artists carry only the set
 * times: the lineup itself — roles, `Live` markers, which acts are billed — is
 * [BerghainOverviewPageScraper]'s, and the merge attaches these times to it.
 *
 * All parsing is scoped to `<main>`, excluding header, navigation and footer.
 *
 * @see BerghainWebsiteImporter for the fetch orchestration and overview merge.
 */
class BerghainDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a single event detail page.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and its [ScrapedEvent.sourceId].
     * @return the parsed event, or `null` without `<main>`, a title, or a parseable date.
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val content =
            document.selectFirst("main") ?: run {
                logger.warn { "Berghain detail page has no <main> container, skipping" }
                return null
            }

        val title =
            content.textAt("h1") ?: run {
                logger.warn { "Berghain detail page has no title, skipping" }
                return null
            }

        val dateLine =
            content.select("p").firstOrNull { parseGermanDate(it.selectFirst("span.font-bold")?.text()) != null }
        val eventDate =
            parseGermanDate(dateLine?.selectFirst("span.font-bold")?.text()) ?: run {
                logger.warn { "Berghain detail page has no parseable date, skipping" }
                return null
            }

        val lineText = dateLine?.text().orEmpty()
        // A Kantine page names its one room in an `<h2>` above the title, not in a floor block.
        val floors =
            content
                .select("[data-set-floor] h2")
                .mapNotNull { it.text().trim().takeIf(String::isNotBlank) }
                .ifEmpty { listOfNotNull(titleRoom(content)) }
        val tickets = parseTickets(content)
        val description = parseDescription(content)

        return ScrapedEvent(
            title = title,
            description = description,
            eventType = if (isHalleExhibition(floors, description)) EventType.EXHIBITION.name else floorsToEventType(floors),
            eventDate = eventDate,
            doorsTime = labelledClock(lineText, DOORS_LABELS),
            startTime = labelledClock(lineText, START_LABELS),
            genre = floorsToGenre(floors),
            imageUrl = content.imgSrcAt("figure img"),
            sourceUrl = sourceUrl,
            sourceId = berghainSourceId(floors, extractEventId(sourceUrl)),
            ticketUrl = tickets.ticketUrl,
            pricePresale = tickets.presale,
            priceBoxOffice = tickets.boxOffice,
            soldOut = tickets.soldOut,
            artists = parseRunningOrder(content),
            nonActCredits = slotNames(content, credits = true).toSet(),
            promoters = parsePromoters(content, title)
        )
    }

    /**
     * The organiser line a hired night ends with, `Eine Veranstaltung von Dynamite Konzerte` (or the
     * English `An event by …`), split into co-promoters by [splitPromoterCredit]. The club's own
     * nights carry no such line. An act that books its own night credits itself (#4184): a name
     * equal to the title or to a billed act is the act, not a promoter.
     */
    private fun parsePromoters(
        content: Element,
        title: String
    ): List<String> {
        val credited =
            content
                .select("p")
                .firstNotNullOfOrNull { ORGANISER_LINE.matchEntire(it.text().trim())?.groupValues?.get(1) }
                ?.let(::splitPromoterCredit)
                .orEmpty()
        if (credited.isEmpty()) return credited
        val acts = (slotNames(content) + title).map(::comparable).toSet()
        val (dropped, kept) = credited.partition { comparable(it) in acts }
        if (dropped.isNotEmpty()) logger.debug { "Dropping organiser $dropped of '$title': a billed act or the title" }
        return kept
    }

    /**
     * The names of the running order's slots, with or without a published set time: its acts, or with
     * [credits] the names a slot credits for the visuals or the lights, not for a set (#5088). The page
     * prints that role in the slot's label span, where a club night prints the act's record label:
     * `4C & Stefano Canavese <span class="lowercase">visuals</span>`. The programme page prints no role,
     * so it bills these names, and [BerghainWebsiteImporter] drops them from its lineup. A slot labelled
     * `performance`, `hybrid set` or with a record label is an act.
     */
    private fun slotNames(
        content: Element,
        credits: Boolean = false
    ): List<String> =
        content
            .select("[data-set-floor] li[data-set-item]")
            .filter { isNonActSlot(it) == credits }
            .flatMap { splitSlot(it.selectFirst(SLOT_NAME_SELECTOR)?.ownText().orEmpty()) }

    private fun isNonActSlot(slot: Element): Boolean =
        slot
            .selectFirst(SLOT_LABEL_SELECTOR)
            ?.text()
            ?.collapseWhitespace()
            ?.lowercase() in NON_ACT_ROLES

    private fun comparable(name: String): String = name.collapseWhitespace().lowercase()

    /**
     * Every act of the running order with its set's start and end (#2002), or none before the venue
     * publishes it. Until then the page lists the same slots without `data-set-item-start`, which the
     * programme's lineup already covers. Each `[data-set-floor]` block is a floor named by its `<h2>`;
     * a slot's performers are the own text of its bold name span, whose nested `Live` marker and
     * label span are not part of the name. A slot whose label credits the visuals is no act ([slotNames]):
     *
     * ```html
     * <li data-set-item data-set-item-start="2026-09-27T04:30:00+02:00" data-set-item-end="2026-09-27T08:30:00+02:00">
     *   <div class="running-order-set__info"><span class="font-bold">Colin Benders
     *     <span data-set-item-live>Live</span><span class="lowercase">Hiss & Hertz</span></span></div>
     * </li>
     * ```
     */
    private fun parseRunningOrder(content: Element): List<ScrapedArtist> =
        content.select("[data-set-floor]").flatMap { floor ->
            val stage = floor.textAt("h2")
            floor.select("li[data-set-item-start]").filterNot(::isNonActSlot).flatMap { slot ->
                val start = parseInstant(slot.attr("data-set-item-start")) ?: return@flatMap emptyList()
                val end = parseInstant(slot.attr("data-set-item-end"))
                splitSlotParts(slot.selectFirst(SLOT_NAME_SELECTOR)?.ownText().orEmpty())
                    .map { ScrapedArtist(name = it.text, stage = stage, setStart = start, setEnd = end, b2bWithPrevious = it.b2bWithPrevious) }
            }
        }

    private fun titleRoom(content: Element): String? =
        content
            .selectFirst("h1")
            ?.previousElementSibling()
            ?.takeIf { it.tagName() == "h2" }
            ?.text()
            ?.trim()
            ?.takeIf(String::isNotBlank)

    private fun parseInstant(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()

    /** The numeric event id from the detail URL path (`/de/event/80835/` → `80835`). */
    private fun extractEventId(sourceUrl: String): String = URI(sourceUrl).path.trim('/').substringAfterLast('/')

    /**
     * The "Tickets" block: ticket-shop link, presale and box-office (`Abendkasse`) prices, sold-out
     * state. "Vorverkauf ausverkauft" yields a null presale price, but the event is sold out only
     * with no purchasable option left — no ticket link and neither price. The CMS prints
     * `0,00€ Abendkasse` for a door price nobody set, so a zero beside a paid presale is dropped
     * rather than stored as a free door (#1589); a zero with no paid presale is how a free night prints.
     */
    private fun parseTickets(content: Element): Tickets {
        val block =
            content.select("h2").firstOrNull { it.text().trim().equals(TICKETS_HEADING, ignoreCase = true) }?.parent()
                ?: return Tickets()

        var presale: BigDecimal? = null
        var boxOffice: BigDecimal? = null
        for (line in block.select("p")) {
            val text = line.text().trim()
            if (isBoxOfficeLabel(text)) {
                boxOffice = boxOffice ?: parsePriceValue(text)
            } else {
                presale = presale ?: parsePriceValue(text)
            }
        }

        val doorUnset = boxOffice?.signum() == 0 && (presale?.signum() ?: 0) > 0
        val ticketUrl = block.hrefAt("a[href]")
        val soldOut =
            block.text().contains(SOLD_OUT_MARKER, ignoreCase = true) &&
                presale == null && boxOffice == null && ticketUrl == null

        return Tickets(ticketUrl = ticketUrl, presale = presale, boxOffice = boxOffice.takeUnless { doorUnset }, soldOut = soldOut)
    }

    /** The `.rich-text` description blocks, each with its own lines and a blank line after it (event 17182), or `null`. */
    private fun parseDescription(content: Element): String? =
        content
            .select(".rich-text")
            .mapNotNull { it.descriptionText(keepMarkup = true) }
            .joinToString("\n\n")
            .ifEmpty { null }

    /** Parsed contents of the "Tickets" block. */
    private data class Tickets(
        val ticketUrl: String? = null,
        val presale: BigDecimal? = null,
        val boxOffice: BigDecimal? = null,
        val soldOut: Boolean = false
    )

    companion object {
        /** Heading text of the ticket/price block. */
        private const val TICKETS_HEADING = "Tickets"

        /** A running-order slot's name span; its own text is the performers. */
        private const val SLOT_NAME_SELECTOR = ".running-order-set__info span.font-bold"

        /** The label span inside a slot's name span: a record label, or the role of a slot that is no set. */
        private const val SLOT_LABEL_SELECTOR = "$SLOT_NAME_SELECTOR > span.lowercase"

        /** The labels that credit a slot for the visuals or the lights rather than a set (#5088). */
        private val NON_ACT_ROLES = setOf("visuals", "visual", "vj", "lights", "light", "lightshow")

        /** German sold-out marker used in the ticket block. */
        private const val SOLD_OUT_MARKER = "ausverkauft"
    }
}

/** The organiser line: `Eine Veranstaltung von Sumpfjungs`, `An event by …`. */
private val ORGANISER_LINE = Regex("""(?:eine\s+veranstaltung\s+von|an\s+event\s+by)\s+(.+?)\.?""", RegexOption.IGNORE_CASE)
