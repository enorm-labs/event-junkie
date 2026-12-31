package de.norm.events.scraper.neuezukunft

import de.norm.events.common.BERLIN
import de.norm.events.common.stripMarkup
import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.PRESENTED_BY_WORDS
import de.norm.events.scraper.PRESENTS_VERBS
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.elfsight.ElfsightEventNode
import de.norm.events.scraper.elfsight.OCCURRENCE_HORIZON_WEEKS
import de.norm.events.scraper.elfsight.elfsightActionUrl
import de.norm.events.scraper.elfsight.elfsightOccurrenceDates
import de.norm.events.scraper.elfsight.parseElfsightDate
import de.norm.events.scraper.elfsight.parseElfsightEventNodes
import de.norm.events.scraper.elfsight.repeats
import de.norm.events.scraper.flatMapSkippingFailures
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.mathAlphanumericsAsMarkup
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.promoterFromCredit
import de.norm.events.scraper.splitPromoterCredit
import io.github.oshai.kotlinlogging.KotlinLogging
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * The programme page every event links back to, where the calendar widget renders: the widget exposes
 * no per-event URLs. The site's root is a splash page with only a link to it.
 */
private const val NEUE_ZUKUNFT_URL = "https://neue-zukunft.org/konzerte.html"

/**
 * Pure parser for Neue Zukunft's concert programme, from the JSON boot response of the
 * Elfsight "Event Calendar" widget on its landing page
 * (`core.service.elfsight.com/p/boot/?w=<widgetId>`).
 *
 * The site is a static landing page, and the programme is otherwise only a monthly PDF poster. The widget renders
 * client-side, so the boot API's JSON is the source (ADR-007). [NeueZukunftWebsiteImporter] fetches the body.
 *
 * The payload shape and readers are shared with the other Elfsight venue — see
 * [de.norm.events.scraper.elfsight.ElfsightEventNode]. Each event carries an `id`, `name`, a
 * `start.{date,time}`, an HTML `description`, a `coverImage.url`, and `actions[]` (a "Get
 * Tickets" link, or a "Sold Out!" marker with an empty link). A live-music venue with no
 * category field, so the type defaults to `CONCERT`, flipping to `FESTIVAL` only for an
 * unambiguous festival title ([isFestivalTitle]) and to `PARTY` for the house's own seasonal
 * fest ([HOUSE_PARTY_TITLE]).
 *
 * The widget returns the **whole calendar**, past shows included; `EventUpsertService` drops those, so every entry is returned.
 *
 * **Recurring nights are expanded.** Jazz After Dark and Future Bash Reloaded are each two
 * entries with a monthly nth-Wednesday rule and a long-past start date. Each becomes one event per
 * occurrence over the rolling [OCCURRENCE_HORIZON_WEEKS] ([elfsightOccurrenceDates]), and only
 * those carry the date in their `sourceId`; a one-off entry keeps the plain widget id (#333).
 *
 * The description keeps its bold and italic (#6023): the venue stresses acts, dates and prices (`**Kino Motel _Symbolism_**`).
 * A ticket table the venue pastes from a ticket shop is dropped ([withoutTicketShopPaste]).
 *
 * **Promoters come from a credit line in the description** ([neueZukunftPromoters]): a line of its own that opens
 * `Presented by …` or ends `… presents:`. A night without one names no promoter. The line stays in the description.
 *
 * @see NeueZukunftWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://neue-zukunft.org/">Neue Zukunft</a>
 */
class NeueZukunftApiScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every event from the Elfsight widget boot response [json].
     *
     * @param json the raw JSON body of the `p/boot/?w=<widgetId>` response.
     * @return one [ScrapedEvent] per calendar entry, or per occurrence of a recurring one; empty if
     *   absent, unparseable or without events.
     */
    fun scrape(json: String): List<ScrapedEvent> {
        val eventNodes = parseElfsightEventNodes(json, VENUE_NAME) ?: return emptyList()
        logger.info { "Found ${eventNodes.size} event(s) in Neue Zukunft widget response" }

        val parsed =
            eventNodes.flatMapSkippingFailures(logger, "Neue Zukunft event") { node ->
                parseEvent(SCRAPER_JSON.treeToValue(node, ElfsightEventNode::class.java))
            }

        return parsed
    }

    private fun parseEvent(node: ElfsightEventNode): List<ScrapedEvent> {
        val id = node.id.blankToNull()
        if (id == null) {
            logger.warn { "Neue Zukunft event has no id, skipping" }
            return emptyList()
        }

        val title = node.name.blankToNull()
        if (title == null) {
            logger.warn { "Neue Zukunft event '$id' has no name, skipping" }
            return emptyList()
        }

        val seriesStart = parseElfsightDate(node.start?.date)
        if (seriesStart == null) {
            logger.warn { "Neue Zukunft event '$id' has no parseable date, skipping" }
            return emptyList()
        }

        // All-day entries carry a placeholder time; only a real clock value becomes a start time.
        val startTime = if (node.isAllDay) null else parseTime(node.start?.time.blankToNull())

        val festival = isFestivalTitle(title)
        val houseParty = HOUSE_PARTY_TITLE.containsMatchIn(title)
        val eventType =
            when {
                festival -> EventType.FESTIVAL.name
                houseParty -> EventType.PARTY.name
                else -> EventType.CONCERT.name
            }

        val description = withoutTicketShopPaste(neueZukunftDescription(node.description))
        val promoters = neueZukunftPromoters(description)
        val recurring = node.repeats()
        return elfsightOccurrenceDates(node, seriesStart, LocalDate.now(clock), VENUE_NAME, id).map { eventDate ->
            ScrapedEvent(
                title = title,
                description = description,
                eventType = eventType,
                eventDate = eventDate,
                startTime = startTime,
                // The cover is unset on almost every show; a gallery image is the fallback (Herbstfest 2026).
                imageUrl =
                    (listOfNotNull(node.coverImage) + node.images)
                        .firstNotNullOfOrNull { image -> image.url.blankToNull()?.takeIf { it.startsWith("http") && !isExpiredMetaLink(it, clock.instant()) } },
                sourceUrl = NEUE_ZUKUNFT_URL,
                sourceId = "${EventSource.NEUE_ZUKUNFT.sourceIdPrefix}$id" + if (recurring) "-$eventDate" else "",
                ticketUrl = elfsightActionUrl(node.actions),
                // A button that names the entry instead of a shop ("Eintritt frei!") is the price note.
                priceNote = node.actions.firstNotNullOfOrNull { action -> action.text.blankToNull()?.takeIf { ENTRY_NOTE.containsMatchIn(it) } },
                soldOut = node.actions.any { it.text.blankToNull()?.contains("sold out", ignoreCase = true) == true },
                // A festival or house-party title names an event, not a performer; only concerts mint headliners from the title.
                artists = if (festival || houseParty) emptyList() else headlinersFromTitle(title),
                promoters = promoters
            )
        }
    }

    private companion object {
        /** Names the venue in the shared payload reader's warnings. */
        const val VENUE_NAME = "Neue Zukunft"

        /** An action button about entry, not a shop: "Eintritt frei!", "Free entry". */
        val ENTRY_NOTE = Regex("""\b(?:eintritt|entry|admission)\b""", RegexOption.IGNORE_CASE)
    }
}

/**
 * The house's own party, named for a season or the house: `Herbstfest!`, `Hoffest`, `Sommerfest`
 * (#2271). A closed list, because a bare `…fest` ending is also a band name (`Manifest`).
 */
private val HOUSE_PARTY_TITLE =
    Regex("""\b(?:herbst|sommer|winter|frühlings|fruehlings|haus|hof|kiez|jubiläums|jubilaeums)fest\b""", RegexOption.IGNORE_CASE)

/**
 * The widget's HTML description with its bold and italic. A `</div><br><div>` ends a paragraph, and a description without
 * tags keeps its blank lines as paragraphs. The fake bold and italic letters the venue pastes become markup too (event 5123).
 */
internal fun neueZukunftDescription(html: String?): String? = htmlParagraphText(html, keepMarkup = true)?.let(::mathAlphanumericsAsMarkup)

/**
 * The promoters a [description]'s credit lines name: `Presented by ByteFM, Bedroomdisco & Picky Magazine` (event 17296),
 * `Unlimited Sonic Use presents:`. Only a whole line counts, so prose that presents an album names nobody. A bare
 * `Presented by` takes the next line. The house itself (`New Future`) is no promoter.
 */
internal fun neueZukunftPromoters(description: String?): List<String> {
    val lines = stripMarkupOrNull(description)?.lines()?.map { it.trim() }.orEmpty()
    return lines
        .mapIndexedNotNull { index, line ->
            when {
                BARE_PRESENTED_BY.matches(line) -> lines.getOrNull(index + 1)
                PRESENTED_BY_LINE.matches(line) || PRESENTS_LINE.matches(line) -> promoterFromCredit(line.trimEnd('.', '!'))
                else -> null
            }
        }.flatMap(::splitPromoterCredit)
        .filterNot { HOUSE_NAME.matches(it) }
        .distinct()
}

private val PRESENTED_BY_LINE = Regex("""(?:$PRESENTED_BY_WORDS)\s*:?\s+\S.*""", RegexOption.IGNORE_CASE)

private val BARE_PRESENTED_BY = Regex("""(?:$PRESENTED_BY_WORDS)\s*:?""", RegexOption.IGNORE_CASE)

/** `<X> presents:`, and the plural `present:` of two co-promoters; the colon is what marks a credit. */
private val PRESENTS_LINE = Regex(""".+\s(?:$PRESENTS_VERBS|present)\s*:""", RegexOption.IGNORE_CASE)

private val HOUSE_NAME = Regex("""neue\s+zukunft|new\s+future""", RegexOption.IGNORE_CASE)

/**
 * [description] without the ticket table the venue pasted from a ticket shop (event 17304): the `Tickets – <act>` heading,
 * the row that runs `PreiskategoriePreisAnzahl Stehplatz22,40 €12345678910` together, and the `Informationen` heading after it.
 */
internal fun withoutTicketShopPaste(description: String?): String? {
    val paragraphs = description?.split("\n\n") ?: return null
    val table = paragraphs.indexOfFirst { TICKET_TABLE.containsMatchIn(stripMarkup(it)) }
    if (table < 0) return description
    val dropped =
        setOfNotNull(
            table,
            (table - 1).takeIf { TICKET_HEADING.matches(stripMarkup(paragraphs.getOrNull(it).orEmpty())) },
            (table + 1).takeIf { INFO_HEADING.matches(stripMarkup(paragraphs.getOrNull(it).orEmpty())) }
        )
    return paragraphs.filterIndexed { index, _ -> index !in dropped }.joinToString("\n\n").blankToNull()
}

private val TICKET_TABLE = Regex("""^\s*Preiskategorie\s*Preis\s*Anzahl""", RegexOption.IGNORE_CASE)

private val TICKET_HEADING = Regex("""\s*Tickets\s+[–-]\s+.+""", RegexOption.IGNORE_CASE)

private val INFO_HEADING = Regex("""\s*Informationen\s*:?\s*""", RegexOption.IGNORE_CASE)

/** A Facebook or Instagram CDN link. */
private val META_CDN_LINK = Regex("""^https?://[^/]+\.(?:fbcdn\.net|cdninstagram\.com)/""", RegexOption.IGNORE_CASE)

/** The expiry of a signed Meta link, as a hexadecimal Unix time. */
private val META_LINK_EXPIRY = Regex("""[?&]oe=([0-9A-Fa-f]+)""")

/**
 * Whether [url] is a signed Meta CDN link whose `oe` time is before [now]. The venue pastes such links as covers, and
 * Jazz After Dark's ended in June 2026 (#7839). A link without a readable expiry counts as live.
 */
internal fun isExpiredMetaLink(
    url: String,
    now: Instant
): Boolean {
    if (!META_CDN_LINK.containsMatchIn(url)) return false
    val expiry =
        META_LINK_EXPIRY
            .find(url)
            ?.groupValues
            ?.get(1)
            ?.toLongOrNull(radix = 16) ?: return false
    return expiry < now.epochSecond
}
