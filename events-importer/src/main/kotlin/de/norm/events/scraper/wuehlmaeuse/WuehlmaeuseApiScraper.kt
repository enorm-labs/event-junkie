package de.norm.events.scraper.wuehlmaeuse

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.FOUR_DIGIT_CLOCK
import de.norm.events.scraper.LINE_BREAK_TAG
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WpRestPage
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** One page of the Wühlmäuse ticket shop: its ticket products, and how many products the response held. */
data class WuehlmaeuseShopPage(
    val tickets: List<WuehlmaeuseTicket>,
    override val postCount: Int
) : WpRestPage<WuehlmaeuseTicket> {
    override val items: List<WuehlmaeuseTicket> get() = tickets

    /** Whether the page is full, so another may follow. */
    val full: Boolean get() = postCount >= WUEHLMAEUSE_PER_PAGE
}

/** The shop's page size, set in the importer's request. */
const val WUEHLMAEUSE_PER_PAGE = 100

/** One ticket product: a price category for one performance. */
data class WuehlmaeuseTicket(
    val act: String,
    val programme: String?,
    val date: LocalDate,
    val start: LocalTime,
    val doors: LocalTime?,
    val price: BigDecimal?,
    val eventUrl: String,
    val ticketUrl: String,
    val imageUrl: String?,
    val cancelled: Boolean
)

/**
 * Pure JSON parser for the WooCommerce Store API of Die Wühlmäuse (`/wp-json/wc/store/v1/products`).
 *
 * The theatre sells each performance as one product per price category, so a show is several
 * products. A product's `name` carries everything, as lines split by `<br />`:
 * `Florian Schroeder – Reihe 1-10`, `Endlich glücklich`, `Berlin Die Wühlmäuse`,
 * `Sonntag, 03.10.2027 um 20:00 Uhr`, `Einlass ab: 19:00 Uhr`. The act line ends in the price
 * category, cut at the last dash. [toEvents] folds the categories of one performance into one event.
 *
 * A cancelled show says so in the act or the programme line (`KANN LEIDER NICHT STATTFINDEN`,
 * `abgesagt`); the marker leaves the title and sets the status. A move note after the show's name
 * (`MÄNNER NERVEN STARK – VERLEGT auf 2027`) leaves the subtitle for the status note ([splitStatusNote]). A family show for small children
 * (`Familien-Zaubershow für Kinder ab 4 Jahre`) is a show, marked `for-children` (EVENT_SCOPE.md §3.5). An interview
 * night (`Ingmar Stadelmann trifft Roger G.`, a `LIVE-Talk`, event 18983) is a talk; every other performance is comedy.
 *
 * **The act line is the act**, because the shop files every show under its performer: `Alfons`,
 * `Tiere streicheln Menschen`, `Heißmann & Rassau`. The shared person-shaped rule reads a name of two
 * to four capitalised words first; [actLineBill] bills the rest. A production names no performer:
 * its title is on [PRODUCTION], or its programme line names a staging format ([STAGING_FORMAT],
 * `Ein interaktives Theaterstück für die ganze Familie`, #6208). A series names its host
 * (`Lach-Stoff: Tan Caglar & Gäste`), and an interview night both guests (`Ingmar Stadelmann trifft Ricarda Lang`).
 */
class WuehlmaeuseApiScraper {
    private val logger = KotlinLogging.logger {}

    /** Parses one page; a body that does not parse is an empty last page. */
    fun scrapePage(json: String): WuehlmaeuseShopPage {
        val root =
            try {
                SCRAPER_JSON.readTree(json)
            } catch (e: JacksonException) {
                logger.warn(e) { "Wühlmäuse shop page is not parseable JSON" }
                return WuehlmaeuseShopPage(emptyList(), postCount = 0)
            }
        val products = root.takeIf { it.isArray }?.toList().orEmpty()
        return WuehlmaeuseShopPage(products.mapNotNull(::toTicket), postCount = products.size)
    }

    /** One event per performance: the act, programme and time shared by its categories, the lowest price. */
    fun toEvents(tickets: List<WuehlmaeuseTicket>): List<ScrapedEvent> =
        tickets
            .groupBy { Triple(it.eventUrl, it.date, it.start) }
            .values
            .map { categories ->
                val cheapest = categories.minWithOrNull(compareBy(nullsLast()) { it.price }) ?: categories.first()
                val ticket = categories.first()
                val bill = listOfNotNull(ticket.act, ticket.programme).joinToString(" – ")
                val childrens = childrensShowPhrase(ticket.act, ticket.programme)
                val (show, note) = splitStatusNote(ticket.programme)
                ScrapedEvent(
                    title = ticket.act,
                    subtitle = show,
                    statusNote = note,
                    eventType =
                        when {
                            childrens != null -> EventType.SHOW.name
                            INTERVIEW.containsMatchIn(ticket.act) -> EventType.READING.name
                            else -> EventType.COMEDY.name
                        },
                    eventDate = ticket.date,
                    doorsTime = ticket.doors,
                    startTime = ticket.start,
                    imageUrl = categories.firstNotNullOfOrNull { it.imageUrl },
                    sourceUrl = ticket.eventUrl,
                    sourceId = sourceIdOf(ticket),
                    ticketUrl = cheapest.ticketUrl,
                    pricePresale = cheapest.price,
                    status = if (categories.any { it.cancelled }) EventStatus.CANCELLED.name else EventStatus.SCHEDULED.name,
                    artists =
                        if (isStaged(ticket)) {
                            emptyList()
                        } else {
                            buildArtistsForEventType(bill, null, EventType.COMEDY.name).ifEmpty { actLineBill(ticket.act) }
                        }
                ).forChildrenIf(childrens)
            }.sortedWith(compareBy({ it.eventDate }, { it.startTime }))

    /**
     * The show's name and the booking note of a programme line: `MÄNNER NERVEN STARK – Dezember 2026 – VERLEGT auf 2027`
     * is the name `MÄNNER NERVEN STARK` and the note `Dezember 2026 – VERLEGT auf 2027` (#7697). The note starts at the
     * first segment after the name with a move or cancel word, with the period segments in front of it. The status and a new date are
     * still read from it as a status note. A line with no such segment is all name.
     */
    private fun splitStatusNote(programme: String?): Pair<String?, String?> {
        if (programme == null) return null to null
        val breaks = SEGMENT_BREAK.findAll(programme).map { it.range }.toList()
        val starts = listOf(0) + breaks.map { it.last + 1 }
        val ends = breaks.map { it.first } + programme.length
        val segments = starts.indices.map { programme.substring(starts[it], ends[it]) }
        // The first segment is the name even when it holds the word: a show can be called `Fällt aus dem Rahmen`.
        val moved =
            segments
                .withIndex()
                .drop(1)
                .firstOrNull { MOVE_NOTE.containsMatchIn(it.value) }
                ?.index ?: return programme to null
        var first = moved
        while (first > 1 && PERIOD.matches(segments[first - 1].trim())) first--
        return programme.substring(0, ends[first - 1]).blankToNull() to programme.substring(starts[first]).trim()
    }

    private fun isStaged(ticket: WuehlmaeuseTicket): Boolean = ticket.programme?.let(STAGING_FORMAT::containsMatchIn) == true

    /**
     * The performers an act line names, when it is not a production. A presenter (`Marc Weide präsentiert: …`),
     * a character (`… als Erwin Pelzig`), a tagline (`LaLeLu – a cappella comedy`, `Rosemie…Clownin…`) and a
     * series frame are cut; a bracket lists the members (`Die Pubertätsdocs (Dr. Jan-Uwe Rogge & Matthias Jung)`).
     */
    private fun actLineBill(act: String): List<ScrapedArtist> {
        if (PRODUCTION.containsMatchIn(act)) return emptyList()
        val members =
            MEMBERS
                .find(act)
                ?.groupValues
                ?.get(1)
                ?.replace(DOCTOR, "")
        val name =
            members ?: act
                .replace(SERIES_HOST, "$1")
                .substringBefore(" präsentiert:")
                .substringBefore(" als ")
                .substringBefore(" – ")
                .substringBefore("…")
        return name
            .split(INTERVIEW)
            .flatMap(::splitSupportActs)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isNonArtistName(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }
    }

    /** The show's slug, date and clock: one show plays many nights, and one night can hold two shows. */
    private fun sourceIdOf(ticket: WuehlmaeuseTicket): String {
        val slug = lastPathSegment(ticket.eventUrl)
        return "${EventSource.WUEHLMAEUSE.sourceIdPrefix}$slug-${ticket.date}-${ticket.start.format(FOUR_DIGIT_CLOCK)}"
    }

    private fun toTicket(product: JsonNode): WuehlmaeuseTicket? {
        val lines = product.stringOrNull("name")?.split(LINE_BREAK_TAG)?.map { decodeHtmlEntities(it) } ?: return null
        val performance = lines.firstNotNullOfOrNull { PERFORMANCE.find(it) }
        val permalink = product.stringOrNull("permalink")
        if (lines.size < MIN_LINES || performance == null || permalink == null) {
            logger.warn { "Wühlmäuse product '${lines.firstOrNull()}' has no performance line, skipping" }
            return null
        }
        val date = parseGermanDate(performance.groupValues[1]) ?: return null
        val start = parseTime(performance.groupValues[2]) ?: return null
        val actLine = lines[0].substringBeforeLast(" – ").trim()
        val programme = lines[1].takeIf { it.isNotBlank() }
        val cancelled = CANCELLED.containsMatchIn(actLine) || (programme != null && CANCELLED.containsMatchIn(programme))
        val prices = product.path("prices")
        return WuehlmaeuseTicket(
            act = actLine.replace(CANCELLED_TAIL, "").trim(),
            programme = programme?.replace(CANCELLED_TAIL, "").blankToNull(),
            date = date,
            start = start,
            doors = lines.firstNotNullOfOrNull { DOORS.find(it) }?.let { parseTime(it.groupValues[1]) },
            price =
                prices
                    .stringOrNull("price")
                    ?.toBigDecimalOrNull()
                    ?.movePointLeft(prices.path("currency_minor_unit").asInt(2))
                    ?.takeIf { it.signum() > 0 },
            eventUrl = permalink.substringBefore("/ticket/"),
            ticketUrl = permalink,
            imageUrl = product.path("images").firstOrNull()?.stringOrNull("src"),
            cancelled = cancelled
        )
    }

    private companion object {
        const val MIN_LINES = 4
        val PERFORMANCE = Regex("""(\d{2}\.\d{2}\.\d{4}) um (\d{1,2}:\d{2})""")
        val DOORS = Regex("""Einlass ab:?\s*(\d{1,2}:\d{2})""")
        val CANCELLED = Regex("""kann leider nicht stattfinden|abgesagt""", RegexOption.IGNORE_CASE)

        /** Productions and formats that name no performer: plays, revues, series, singalongs, candlelight concerts. */
        val PRODUCTION =
            Regex(
                """^(?:caveman|cavewoman|nightwash|der blaue montag|schlachtplatte|alle kassen|rudelsingen|voices of cinema)\b|""" +
                    """candlelight|mad monkey room""",
                RegexOption.IGNORE_CASE
            )

        /** A programme line that names a staging format, as a whole word: a compound such as `Solo-Theater-Comedy` is a comedy tagline. */
        val STAGING_FORMAT = Regex("""(?<![\p{L}-])(?:theaterstück|theater|musical|märchen)(?![\p{L}-])""", RegexOption.IGNORE_CASE)
        val SERIES_HOST = Regex("""^Lach-Stoff:\s*(.+?)\s*&\s*Gäste$""", RegexOption.IGNORE_CASE)
        val INTERVIEW = Regex("""\s+trifft\s+""")
        val MEMBERS = Regex("""\(([^)]+)\)\s*$""")
        val DOCTOR = Regex("""\bDr\.\s*""")
        val SEGMENT_BREAK = Regex("""\s+[–-]\s+""")
        val MOVE_NOTE = Regex("""(?<!\p{L})(?:verlegt|verschoben|abgesagt|fällt(?!\p{L}).*(?<!\p{L})aus)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** A month and year or a bare year, which says which nights a note is about: `Dezember 2026`, `2027`. */
        val PERIOD =
            Regex(
                """(?:(?:januar|februar|märz|april|mai|juni|juli|august|september|oktober|november|dezember)\s+)?\d{4}""",
                RegexOption.IGNORE_CASE
            )
        val CANCELLED_TAIL = Regex("""\s*[-–]\s*(?:ersatzlos\s+)?(?:kann leider nicht stattfinden|abgesagt)\b[!.]*""", RegexOption.IGNORE_CASE)
    }
}
