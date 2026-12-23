package de.norm.events.scraper.berghain

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.dropPastEvents
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock

/**
 * Pure HTML parser for Berghain's server-rendered programme (overview) page.
 *
 * Both source pages share one template: the main `/de/program/` page (Berghain building
 * floors) and `/de/program/kantine-am-berghain/` (concert hall). Each night is a
 * self-contained `a[href^=/de/event/<id>/]` block, so events are discovered by that semantic
 * link selector rather than the per-page wrapper class (`upcoming-event` on the main page,
 * plain `block` on Kantine). Within a block:
 * - a leading `<p>` carries the weekday, a `span.font-bold` German `DD.MM.YYYY` date, and
 * inline `tür` (doors) / `beginn` (start) times;
 * - `<h2>` is the event title;
 * - one or more `<h3>` labels name the floor(s) (Berghain, Panorama Bar, Säule, Halle, or
 * Kantine am Berghain) — used to type the event and as the subtitle;
 * - one or more `<h4>` blocks hold the running-order lineup, each act in its own leaf `<span>`,
 * with `Live` / `b2b` format markers in `uppercase` spans — `Live` marks a live act,
 * `b2b` joins two DJ sets and leaves them DJs.
 *
 * The main programme also lists some Kantine nights. Each page keeps only the nights its source
 * owns by floor ([berghainSourceId]), so a night listed on both pages stays with one source.
 *
 * The listing carries only upcoming events, but recently-passed dates are dropped here
 * (mirroring the persistence cutoff) to avoid wasted detail-page fetches.
 *
 * @see BerghainDetailPageScraper for the per-event enrichment source (image, prices, ticket, description).
 */
class BerghainOverviewPageScraper(
    /** Clock for the past-event cutoff; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every event block on the overview page.
     *
     * @param sourceUrl the URL the document was fetched from, for resolving relative event links.
     * @return upcoming [ScrapedEvent]s (today onward); past-dated entries are dropped.
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val blocks = document.select(EVENT_LINK_SELECTOR)

        val parsed =
            blocks.parseListing(logger, "Berghain event block") { block ->
                parseBlock(block, sourceUrl)
            }
        val kantinePage = isKantinePage(sourceUrl)
        val (events, otherSource) = parsed.partition { it.sourceId.startsWith(KANTINE_SOURCE_ID_PREFIX) == kantinePage }
        if (otherSource.isNotEmpty()) {
            logger.info { "Left ${otherSource.size} event(s) on the Berghain listing to the other Berghain source, which owns their floor" }
        }

        return events.dropPastEvents(clock) { dropped ->
            logger.info { "Dropped $dropped past event(s) from Berghain listing" }
        }
    }

    private fun parseBlock(
        block: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val href = block.attr("href")
        val eventId = href.trim('/').substringAfterLast('/')
        if (eventId.isBlank()) return null

        val title =
            block.textAt("h2") ?: run {
                logger.warn { "Berghain event block $href has no title, skipping" }
                return null
            }

        val dateLine = block.selectFirst("p")
        val eventDate =
            parseGermanDate(dateLine?.selectFirst("span.font-bold")?.text()) ?: run {
                logger.warn { "Could not parse date for Berghain event '$title' ($href), skipping" }
                return null
            }

        val lineText = dateLine?.text().orEmpty()
        val floors = block.select("h3").mapNotNull { it.text().trim().takeIf(String::isNotBlank) }
        val floorType = floorsToEventType(floors)
        val lineup = parseLineup(block)
        val eventType = typeByLineup(floorType, lineup)
        val liveOnly = floorType == EventType.PARTY.name && eventType == EventType.CONCERT.name
        val artists =
            when {
                lineup.isEmpty() -> titleHeadliners(title, eventType, floors)
                eventType == EventType.CONCERT.name -> lineup.map { it.copy(role = ArtistRole.HEADLINER) }
                else -> lineup
            }

        return ScrapedEvent(
            title = title,
            eventType = eventType,
            eventDate = eventDate,
            doorsTime = labelledClock(lineText, DOORS_LABELS),
            startTime = labelledClock(lineText, START_LABELS),
            sourceUrl = resolveUrl(sourceUrl, href),
            sourceId = berghainSourceId(floors, eventId),
            // A concert typed by its acts takes no club floor's default genre (#3151).
            genre = if (liveOnly) null else floorsToGenre(floors),
            artists = artists
        )
    }

    /** The floor's type, unless the lineup's `Live` markers say otherwise; see [parseLineup]. */
    private fun typeByLineup(
        floorType: String?,
        lineup: List<ScrapedArtist>
    ): String? =
        when {
            lineup.isEmpty() -> floorType
            floorType == EventType.PARTY.name && lineup.all { it.role == ArtistRole.LIVE } -> EventType.CONCERT.name
            floorType == EventType.CONCERT.name && lineup.none { it.role == ArtistRole.LIVE } -> EventType.PARTY.name
            else -> floorType
        }

    /**
     * The running-order lineup, each act tagged with its floor. The block interleaves `<h3>` floor
     * headings with that floor's `<h4>` lineup, so a running scan pairs each act with the most
     * recent floor as its [stage][ScrapedArtist.stage]. An act is a DJ unless the venue bills it `Live`.
     *
     * **A club night whose every act is billed `Live` is a concert** (#3151), such as a band's
     * debut in the Berghain hall. Its acts become headliners, as on a Kantine night, and it takes no
     * floor genre. A night that mixes DJs and live acts stays a party.
     *
     * **A Kantine night that bills no act `Live` is a party**, its acts DJs: event 83200, a DJ party
     * among the hall's concerts. A Kantine night with one `Live` act stays a concert.
     */
    private fun parseLineup(block: Element): List<ScrapedArtist> {
        val lineup = mutableListOf<ScrapedArtist>()
        var currentStage: String? = null
        for (element in block.select("h3, h4")) {
            if (element.tagName() == "h3") {
                currentStage = element.text().blankToNull()
            } else {
                lineup += parseFloorLineup(element, currentStage)
            }
        }
        return lineup
    }

    /**
     * The act a concert's title names, when the venue lists no `<h4>` lineup for it: Kantine's `Ciarán
     * (Bearface)` (event 13777) bills Ciarán. A bracket after the name is a note on the act (a former
     * name, `Vinyl`), not part of it. A club night without a lineup bills nobody, because its title
     * names the night.
     */
    private fun titleHeadliners(
        title: String,
        eventType: String?,
        floors: List<String>
    ): List<ScrapedArtist> {
        if (eventType != EventType.CONCERT.name) return emptyList()
        return headlinersFromTitle(title.replace(TRAILING_BRACKET, "").trim())
            .map { it.copy(role = ArtistRole.HEADLINER, stage = floors.firstOrNull()) }
    }

    /**
     * One floor's `<h4>` into acts. Each act is a leaf `<span>`.
     *
     * **A `Live` marker is the venue saying the act performs** (#1787), so on a club night that act
     * is billed [LIVE][de.norm.events.event.ArtistRole.LIVE] rather than
     * [DJ][de.norm.events.event.ArtistRole.DJ], as Klunkerkranich, OHM and Club der Visionäre bill
     * theirs. The marker sits inside the act's wrapper span, after the name, so document order
     * is the pairing, and it marks every act the preceding name span produced:
     *
     * ```html
     * <span class="font-bold">
     *   <span class="xs:whitespace-no-wrap">Krallice</span>
     *   <span class="… uppercase">Live</span>,
     * </span>
     * ```
     *
     * **The venue writes a back-to-back slot two ways** (#1759). Sometimes the join is its own
     * `uppercase` span, which leaves a leaf span per DJ — and is why only `Live` promotes, a `b2b`
     * marker joining two DJ sets. Sometimes it is plain text inside one name span, `"Agata B2B Cunt
     * Remember"`, which [splitSlot] splits. Back-to-back is never one act, which is why that
     * split is safe where a conjunction would not be: `"Blasha & Allatt"` is a duo in the same shape.
     *
     * **A comma inside a name span is the same shape one separator further on** (#1789). The venue
     * wrote the five DJs of one wsnwg night into a single span, and the span was stored as one
     * artist. A comma is safe here where it is not in an event title: this span is a lineup slot,
     * so its content is a list of performers, and a band whose name carries a comma is billed in a
     * span of its own.
     */
    private fun parseFloorLineup(
        element: Element,
        stage: String?
    ): List<ScrapedArtist> {
        val acts = mutableListOf<ScrapedArtist>()
        // The acts the last name span produced, so a marker that follows can bill them live. An
        // empty range is a marker with no act before it, which marks nothing rather than failing.
        var marked = IntRange.EMPTY
        for (span in element.select("span").filter { it.children().isEmpty() }) {
            val text = span.text().trim()
            if (span.hasClass(MARKER_CLASS)) {
                if (text.equals(LIVE_MARKER, ignoreCase = true)) {
                    for (i in marked) acts[i] = acts[i].copy(role = ArtistRole.LIVE)
                }
                continue
            }
            val first = acts.size
            splitSlotParts(text).forEach { acts.add(ScrapedArtist(name = it.text, role = ArtistRole.DJ, stage = stage, b2bWithPrevious = it.b2bWithPrevious)) }
            marked = first until acts.size
        }
        return acts
    }

    companion object {
        /** Semantic selector for event blocks — a link to a `/de/event/<id>/` page, on either source page. */
        private const val EVENT_LINK_SELECTOR = "a[href^=/de/event/]"

        /** Tailwind utility class marking a `Live`/`b2b` format label span (not an artist name). */
        private const val MARKER_CLASS = "uppercase"

        /** A bracketed note that ends a title: `Ciarán (Bearface)`. */
        private val TRAILING_BRACKET = Regex("""\s*\([^()]*\)\s*$""")

        /** The one marker that changes a role: the venue's statement that the act plays live. */
        private const val LIVE_MARKER = "Live"
    }
}
