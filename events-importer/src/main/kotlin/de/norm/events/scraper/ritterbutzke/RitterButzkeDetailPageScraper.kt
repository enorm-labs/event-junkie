package de.norm.events.scraper.ritterbutzke

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotJoins
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hasLiveMark
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isOnlyLiveMark
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parseActSlot
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Pure HTML parser for Ritter Butzke event detail pages (`/event/DDMMYY-<Name>`). KREUZWERK's
 * pages are the same template, so [eventSource] names the venue. With [readsDescription] every
 * `div.mt-3` below the lineup is a text block: a night blurb, then one bio per act. Ritter Butzke ends
 * the first block with house text, and [parseDescription] cuts it.
 * With [lineupFromJsonLd], on for both venues, the acts come from the JSON-LD `performer` list, which
 * drops the notes the rendered rows append (`131bpm LIVE DEBUT`, `NINSA hybrid live`). The row still
 * gives the role, because only it carries the live mark (#5498). A page whose
 * JSON-LD names no performer falls back to the rendered rows, as the pages captured before the
 * markup existed do.
 *
 * Each page restates the card's title and date — the date with a **four-digit year** — and
 * adds what the listing cannot carry: an `ab HH:mm` start time, the ticket shop, and a
 * `Line Up:` block naming the DJs one per row.
 *
 * The whole header block is **rendered twice**, once per Bootstrap breakpoint (`d-block
 * d-lg-none` / `d-none d-lg-block`), so every field is read with `selectFirst`, not collected.
 * The ticket link comes as a pretix widget whose `event` attribute holds the shop URL, or a
 * Resident Advisor button.
 *
 * @see RitterButzkeOverviewPageScraper for the listing parser (discovery, date, poster).
 * @see RitterButzkeWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://club.ritterbutzke.com/event/070826-Unisonw-ZappedRecords-NizarSarakbi-JosefinaTapia">Example detail page</a>
 */
class RitterButzkeDetailPageScraper(
    private val eventSource: EventSource = EventSource.RITTER_BUTZKE,
    private val readsDescription: Boolean = false,
    private val lineupFromJsonLd: Boolean = false
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without a title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val rawTitle = document.textAt("h1")
        if (rawTitle == null) {
            logger.warn { "$eventSource detail page has no title, skipping" }
            return null
        }
        val slug = extractEventSlug(sourceUrl, "/event/")
        val cleanedTitle = cleanEventTitle(rawTitle)

        return ScrapedEvent(
            title = cleanedTitle.text,
            eventType = EventType.PARTY.name,
            // The header renders the date with a four-digit year here, unlike the listing card.
            eventDate = parseGermanDate(document.textAt(DATE_SELECTOR)) ?: UNRESOLVED_EVENT_DATE,
            startTime = parseStartTime(document.textAt(TIME_SELECTOR)),
            imageUrl = document.imgSrcAt("img.img-fluid"),
            sourceUrl = sourceUrl,
            sourceId = "${eventSource.sourceIdPrefix}$slug",
            ticketUrl = parseTicketUrl(document),
            soldOut = cleanedTitle.soldOut,
            description = if (readsDescription) parseDescription(document) else null,
            artists = if (lineupFromJsonLd) parseJsonLdLineup(document).ifEmpty { parseLineup(document) } else parseLineup(document)
        )
    }

    /**
     * The blurb and the act bios, one paragraph run per text block. The first block ends with house text: the refund
     * terms with the ticket desk's address, or the doors-and-timetable note. The cut starts at its opening phrase,
     * because a night's blurb can come before it in the same block. A ticket on-sale note before it goes too.
     */
    private fun parseDescription(document: Document): String? =
        document
            .select(DESCRIPTION_SELECTOR)
            .mapNotNull { block -> htmlParagraphText(block.html().replace(INVISIBLE_CHARS, ""))?.let(::withoutHouseText) }
            .joinToString("\n\n")
            .ifBlank { null }

    private fun withoutHouseText(text: String): String? {
        val houseText = HOUSE_TEXT_START.find(text) ?: return text
        return text
            .substring(0, houseText.range.first)
            .lines()
            .filterNot { ON_SALE_NOTE.containsMatchIn(it) }
            .joinToString("\n")
            .trim()
            .ifEmpty { null }
    }

    /**
     * The ticket-shop URL. Most nights sell through a **pretix** widget whose `event` attribute
     * carries the shop URL (the widget renders client-side, so the attribute is the only
     * server-rendered copy); the rest link out to Resident Advisor from a plain button.
     */
    private fun parseTicketUrl(document: Document): String? =
        document.attrAt("div.pretix-widget-compat[event]", "event")?.takeIf { it.startsWith("http") }
            ?: document.hrefAt("a.btn-outline-primary")

    /**
     * The `"ab 22:00"` start line — an opening time ("from"), never a doors/start pair, so stored
     * as the start and `doorsTime` left empty.
     */
    private fun parseStartTime(text: String?): LocalTime? = parseTime(START_TIME_PATTERN.find(text.orEmpty())?.groupValues?.get(1))

    /**
     * The DJ roster from the `Line Up:` block — a `<p>` label followed by one indented `div` per
     * act, each wrapping the DJ's name in a link to their profile.
     *
     * The block has no class, so it is reached from the label and narrowed by the **indent style**
     * the template gives only these rows. A presentational selector ADR-007 would normally rule
     * out, but the sole marker separating a lineup row from the prose after it: the refund notice
     * and the YouTube embed are sibling `div`s too, wrongly collected by a label-only scope. Those
     * siblings all carry classes, so the style test is the discriminator.
     *
     * The *title* is a night/series name (`House of Rave w/ …`), never an act, so not minted; only
     * these rows are.
     */
    private fun parseLineup(document: Document): List<ScrapedArtist> =
        lineupRows(document)
            .distinct()
            .filterNot { FLOOR_CREDIT.containsMatchIn(it) }
            .flatMap { row -> parseActSlot(row, SlotJoins.NONE) { it } }

    private fun lineupRows(document: Document): List<String> {
        val label = document.select("p").firstOrNull { LINEUP_LABEL.containsMatchIn(it.text()) } ?: return emptyList()
        return label
            .parent()
            ?.select(LINEUP_ROW_SELECTOR)
            .orEmpty()
            .filter { isAfter(label, it) }
            .mapNotNull { it.text().trim().takeIf { name -> name.isNotBlank() } }
    }

    /** The acts in the page's schema.org `performer` list, live where the act's rendered row is its name and a live mark. */
    private fun parseJsonLdLineup(document: Document): List<ScrapedArtist> {
        val rows = lineupRows(document)
        return document
            .jsonLdEvents()
            .firstOrNull()
            ?.path("performer")
            ?.let { if (it.isArray) it.toList() else listOf(it) }
            .orEmpty()
            .mapNotNull { it.schemaName() }
            .distinct()
            .filterNot { isNonArtistName(it) || FLOOR_CREDIT.containsMatchIn(it) }
            .map { name -> ScrapedArtist(name = name, role = if (rows.any { isLiveRowOf(name, it) }) ArtistRole.LIVE else ArtistRole.DJ) }
    }

    /** Whether [row] is [name] with only a live mark behind it, which neither `Anna Berta live` nor `Annalive` is for `Anna`. */
    private fun isLiveRowOf(
        name: String,
        row: String
    ): Boolean = hasLiveMark(row) && row.startsWith(name, ignoreCase = true) && isOnlyLiveMark(row.drop(name.length))

    /** Whether [candidate] follows the `Line Up:` [label] in document order. */
    private fun isAfter(
        label: Element,
        candidate: Element
    ): Boolean = candidate.siblingIndex() > label.siblingIndex()
}

/** The detail header's date cell, rendered with a four-digit year. */
private const val DATE_SELECTOR = "h2.text-center.mb-0"

/**
 * A text block below the lineup, inside the grid row: the page container also carries `mt-3`. A video embed
 * carries it too, and holds only a cookie notice.
 */
private const val DESCRIPTION_SELECTOR = ".row div.mt-3:not(.youtube-embedding)"

/** The opening phrases of Ritter Butzke's house text: the refund terms, and the doors-and-timetable note. */
private val HOUSE_TEXT_START =
    Regex(
        """Bei Fragen schreibt bitte|Die Ritter Butzke Production GmbH akzeptier|Einlass ab \d{1,2}(?::\d{2})? Uhr\s*//|""" +
            """Grundsätzlich veröffentlichen wir den timetable""",
        RegexOption.IGNORE_CASE
    )

/** A presale line, stale once the sale opens: "Presale tickets on sale on 17th November", "VVK ab …". */
private val ON_SALE_NOTE = Regex("""\bon sale\b|^\s*(?:VVK|Vorverkauf)\b""", RegexOption.IGNORE_CASE)

/** Zero-width characters and the byte-order mark, which an editor leaves on otherwise empty lines. */
private val INVISIBLE_CHARS = Regex("""[\u200B-\u200D\uFEFF]""")

/** The detail header's opening-time line. */
private const val TIME_SELECTOR = "h5.text-center"

/** The venue's `"ab HH:mm"` opening-time spelling. */
private val START_TIME_PATTERN = Regex("""ab\s+(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)

/**
 * A lineup row: an indented, class-less `div`. Only these rows get the `padding-left` inline
 * style; the refund notice and video embed after them carry classes.
 */
private const val LINEUP_ROW_SELECTOR = "div[style*=padding-left]"

/**
 * A floor's credit, which heads the DJs it brings: `Huettenbar Takeover`, `SECOND FLOOR BY DISCOFORBREAKFAST` (event 17607),
 * or any heading that ends in a colon, `BZZBZZ TECHNO FLOOR:` (event 21797).
 */
private val FLOOR_CREDIT = Regex("""\stakeover$|^(?:\S+\s+)?floor\s+by\s|:\s*$""", RegexOption.IGNORE_CASE)

/** The label introducing the DJ roster. */
private val LINEUP_LABEL = Regex("""^\s*$LINE_UP_WORD\s*:""", RegexOption.IGNORE_CASE)
