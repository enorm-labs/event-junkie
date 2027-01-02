package de.norm.events.scraper.voidclub

import de.norm.events.common.BERLIN
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotJoins
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.crewPairFromTitle
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.endOn
import de.norm.events.scraper.hostingCrewsFromTitle
import de.norm.events.scraper.inferYearForWeekday
import de.norm.events.scraper.parseActSlot
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.stripLineupBracket
import de.norm.events.scraper.textAt
import de.norm.events.scraper.withTitleCrews
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale

/**
 * Pure HTML parser for VOID Club's homepage programme.
 *
 * Every night is an `article.void-event-card`: a `.void-event-date` calendar block, the room(s)
 * in use (`.void-event-venue`), one or more `.void-event-genre` tags, a `.void-event-title`, a
 * `.void-event-lineup` paragraph per note and per DJ billing, class-less paragraphs with the hours
 * and prices ([readCardFacts]), and a Resident Advisor `a.void-event-button`. No descriptions or
 * per-event page, so an event's identity is its date plus slugified title. A night announced early
 * can print neither hours nor prices yet, and then stores a bare date.
 *
 * 1. **The rendered date carries no year** and the programme runs across the turn of the year, so the
 * year comes from the stated weekday ([inferYearForWeekday]). The date is stated twice — an
 * `aria-label` on the calendar block, with or without a year, and the rendered day/number/month
 * spans — and the spans win when both parse. ADR-007 ranks ARIA above class names, but the venue copies a card with its
 * label and corrects only the spans the visitor reads (see #2898). The label is the fallback.
 * 2. **`.void-event-lineup` is used for two things**: the DJ billing, introduced by a `WITH` /
 * `LINEUP` / `LINE-UP` label, and a standalone note naming what the night is part of ("RAVE
 * THE PLANET AFTER PARTY"). Only the labelled billing is read as acts; the note is the subtitle.
 * A paragraph with any other label *and* text after it is a notice ("NEWCOMER APPLICATIONS Send
 * your application set to …", #5867), not part of the night's name, and is dropped.
 * 3. **A night may carry two buttons**: the ticket link and the guestlist raffle
 * (`/guestlistNN.html`). Only the former is a ticket URL. Its label marks a free night — "Free
 * Tickets & Info" instead of "Tickets & Info" — and so does a `Free entry` beside the hours. The house
 * rule "Presale and free tickets do not guarantee entry." stands on paid nights and is no signal.
 *
 * @see VoidClubWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.void-club.de/">VOID Club Berlin</a>
 */
class VoidClubOverviewPageScraper(
    /** Clock for the year inference, in the venue's time zone; override in tests. */
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all event cards from the homepage, in listing order.
     *
     * @param baseUrl the URL the document was fetched from, stored as each event's
     * [ScrapedEvent.sourceUrl] — no per-event page.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val cards = document.select("article.void-event-card")
        val teasers = teaserImages(document, baseUrl)

        return cards.parseListing(logger, "VOID Club event card") { card ->
            parseCard(card, baseUrl, teasers)
        }
    }

    /** Parses one card into a [ScrapedEvent], or `null` without a title or usable date. */
    private fun parseCard(
        card: Element,
        baseUrl: String,
        teasers: Map<String, String>
    ): ScrapedEvent? {
        val cleanedTitle = card.textAt(".void-event-title")?.let(::cleanEventTitle) ?: return null
        val title = cleanedTitle.text
        val eventDate = parseCardDate(card, title)
        if (eventDate == null) {
            logger.warn { "No parseable date for VOID Club event '$title', skipping" }
            return null
        }

        val ticketLink = card.selectFirst(TICKET_LINK)
        val ticketUrl = ticketLink?.attr("href")?.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) }
        val (billings, notes) = card.select(".void-event-lineup").partition(::isBilling)
        val (notices, subtitles) = notes.partition(::isNotice)
        notices.forEach { logger.debug { "Dropping VOID Club notice on '$title': ${it.textAt(".void-event-label")}" } }

        val facts = readCardFacts(card)

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            subtitle =
                subtitles
                    .firstOrNull()
                    ?.text()
                    ?.blankToNull(),
            // A techno club stating no category; `.void-event-genre` names the music, `.void-event-venue`
            // the room(s) — neither a kind of event.
            eventType = EventType.PARTY.name,
            eventDate = eventDate,
            startTime = facts.start,
            endDate = facts.end?.let { endOn(eventDate, facts.start, it) },
            endTime = facts.end,
            imageUrl = ticketUrl?.let(teasers::get),
            // No per-event page, so every night points at the programme and takes its identity from date
            // plus slugified title.
            sourceUrl = baseUrl,
            sourceId = EventSource.VOID_CLUB.dateTitleId(eventDate, title),
            ticketUrl = ticketUrl,
            genre =
                card
                    .select(".void-event-genre")
                    .eachText()
                    .filter { it.isNotBlank() }
                    .joinToString(", ")
                    .ifBlank { null },
            pricePresale = facts.presale,
            priceBoxOffice = facts.boxOffice,
            priceNote = facts.priceNote,
            free = facts.freeEntry || ticketLink?.text()?.startsWith("Free", ignoreCase = true) == true,
            room = roomOf(card),
            artists = parseLineup(billings.firstOrNull())
        ).withTitleCrews(VOID_CLUB_NAMES, hostingCrewsFromTitle(title, VOID_CLUB_NAMES).ifEmpty { crewPairFromTitle(title, VOID_CLUB_NAMES) })
    }

    /** Whether a `.void-event-lineup` paragraph opens with a billing label rather than being a note. */
    private fun isBilling(paragraph: Element): Boolean = BILLING_LABEL.matches(paragraph.textAt(".void-event-label").orEmpty())

    /**
     * The card's date from the rendered `FRI` / `07` / `AUG` spans, or from the calendar block's
     * `aria-label` ([parseLabelDate]) when the spans do not parse. A label that disagrees with the
     * spans is a stale copy of another card, so it is logged and ignored.
     */
    private fun parseCardDate(
        card: Element,
        title: String
    ): LocalDate? {
        val rendered = parseWeekdayDate(renderedDate(card), RENDERED_DATE_FORMATTER)
        val labelled = parseLabelDate(card.attrAt(".void-event-date", "aria-label"))
        if (rendered != null && labelled != null && rendered != labelled) {
            logger.warn { "VOID Club event '$title' shows $rendered but its aria-label says $labelled, taking $rendered" }
        }
        return rendered ?: labelled
    }

    /** The label's date: as printed in "Friday, January 8, 2027", year from the weekday in "Friday, August 7". */
    private fun parseLabelDate(label: String?): LocalDate? =
        label?.let { runCatching { LocalDate.parse(it.trim(), LABEL_DATE_WITH_YEAR_FORMATTER) }.getOrNull() }
            ?: parseWeekdayDate(label, LABEL_DATE_FORMATTER)

    /** Parses a year-less weekday + month + day rendering, year from the weekday. */
    private fun parseWeekdayDate(
        text: String?,
        formatter: DateTimeFormatter
    ): LocalDate? {
        if (text.isNullOrBlank()) return null
        val parsed = runCatching { formatter.parse(text.trim()) }.getOrNull() ?: return null
        return runCatching {
            val monthDay = MonthDay.of(parsed.get(ChronoField.MONTH_OF_YEAR), parsed.get(ChronoField.DAY_OF_MONTH))
            inferYearForWeekday(monthDay, DayOfWeek.of(parsed.get(ChronoField.DAY_OF_WEEK)), clock)
        }.getOrNull()
    }

    /**
     * The night's DJs from its labelled `.void-event-lineup` paragraph.
     *
     * Acts are comma-separated, so a comma is the only boundary honoured — a `&` inside one
     * segment belongs to the act's name ("Skulder & Mully", billed alone elsewhere in the same
     * programme), which is why this does not split on conjunctions the way Kater's and Renate's
     * per-floor lines do. A `b2b` or ` x ` *within* a segment does open a second slot, unless the segment
     * is parenthesised — the brackets hold a duo's members, Kater's guard.
     *
     * A night on several floors bills them in blocks, each opened by a `<strong>` heading
     * (`Hall of Souls · from 00:00`), then a line that names the floor's music, then the acts (#7543).
     * The heading before `·` is each act's stage. Its `from HH:MM` is the floor's opening time, not a
     * set time, so it is dropped.
     *
     * An act billed twice would produce two `event_artist` rows for one (event, artist) pair and
     * hit the unique constraint, failing the whole import, so the first billing wins.
     */
    private fun parseLineup(paragraph: Element?): List<ScrapedArtist> {
        if (paragraph == null) return emptyList()
        val floors = if (paragraph.selectFirst("strong") == null) listOf(Floor(null, listOf(bodyText(paragraph)))) else floorsOf(paragraph)
        return floors
            .flatMap { floor -> floor.actLines.flatMap { it.split(',') }.flatMap { actsOf(it, floor.stage) } }
            .distinctBy { it.name.lowercase() }
    }

    /**
     * The `<br>`-separated lines of a billing with floor headings, grouped under each `<strong>`. A
     * block with two or more lines opens with its music line, which names no act.
     */
    private fun floorsOf(paragraph: Element): List<Floor> {
        val blocks = mutableListOf<Pair<String?, MutableList<String>>>(null to mutableListOf())
        val line = StringBuilder()

        fun endLine() {
            line
                .toString()
                .collapseWhitespace()
                .takeIf { it.isNotEmpty() }
                ?.let { blocks.last().second += it }
            line.clear()
        }
        val nodes = paragraph.childNodes().filterNot { it is Element && it.hasClass("void-event-label") }
        for (node in nodes) {
            when {
                node is TextNode -> {
                    line.append(node.text())
                }

                node !is Element -> {}

                node.normalName() == "br" -> {
                    endLine()
                }

                node.normalName() == "strong" -> {
                    endLine()
                    blocks += node
                        .text()
                        .substringBefore('·')
                        .trim()
                        .ifEmpty { null } to mutableListOf()
                }

                else -> {
                    line.append(node.text())
                }
            }
        }
        endLine()
        return blocks.map { (stage, lines) -> Floor(stage, if (stage != null && lines.size > 1) lines.drop(1) else lines) }
    }

    /** One floor of a billing: its name, `null` for the acts above the first heading, and the lines that bill its acts. */
    private data class Floor(
        val stage: String?,
        val actLines: List<String>
    )

    /**
     * The room the whole night is in: `.void-event-venue` names `VOID CLUB`, `VOID HALL` or `VOID
     * CLUB & HALL`, stored as `Club`, `Hall` or `Club & Hall` because the venue's name already says
     * VOID. An act carries a stage only when the billing names its floor ([parseLineup]).
     */
    private fun roomOf(card: Element): String? =
        card
            .textAt(".void-event-venue")
            ?.replace(VENUE_PREFIX, "")
            ?.split(' ')
            ?.joinToString(" ") { word -> word.lowercase().replaceFirstChar(Char::uppercase) }
            ?.takeIf { it.isNotBlank() }

    /**
     * Splits one comma segment into its acts, dropping placeholders. An unfinished billing closes
     * with a continuation phrase ("… Lepido and more", "… DaSoMaZo — more to be announced"), and a
     * whole unannounced lineup is "TBA" or "To be announced" — [UNANNOUNCED_TAIL] cuts all of those
     * off, leaving nothing when the segment was only the placeholder. Each act then goes through
     * [stripArtistSuffix] for the spellings the shared rule knows and this one does not: the live
     * page closed a billing with `Seimen Dexter — more TBA` and the placeholder rode along (#1564).
     *
     * A face2face pair `Upzet x Soniq` is two DJs, like a `b2b` pair. A segment that is only an origin tag,
     * `Erotic Cafe’, (ITA)`, is the previous act's tag cut off by a stray comma. Members billed under a
     * duo name, `Alex Pastore & Krushak as Intervention`, are the act `Intervention`. A bracket after the act is its crew
     * or its members, so `Primal Rhapsody (DAHRAXT)` bills `Primal Rhapsody`.
     */
    private fun actsOf(
        segment: String,
        stage: String? = null
    ): List<ScrapedArtist> {
        val act = segment.replace(UNANNOUNCED_TAIL, "").trim()
        if (STRAY_ORIGIN_TAG.matches(act)) return emptyList()
        val alias = MEMBERS_AS_ALIAS.matchEntire(act)?.groupValues?.get(1)
        val isAlias = alias != null && '(' !in act
        return parseActSlot(if (isAlias) alias else act, if (isAlias) SlotJoins.NONE else SlotJoins.B2B_AND_CROSS, stage) {
            stripLineupBracket(stripArtistSuffix(it))
        }
    }

    /**
     * Per-event teaser images from the hero slider, keyed by the Resident Advisor URL each slide
     * links to. The cards carry no image; the slider re-links the soonest few events by ticket
     * URL, which matches a slide's `img` back to its card.
     */
    private fun teaserImages(
        document: Document,
        baseUrl: String
    ): Map<String, String> =
        document
            .select("a.void-top-event-slide[href]")
            .mapNotNull { slide ->
                val image = slide.attrAt("img", "src") ?: return@mapNotNull null
                resolveUrl(baseUrl, slide.attr("href")) to resolveUrl(baseUrl, image)
            }.toMap()

    private companion object {
        /** The house name in front of each room on `.void-event-venue`. */
        val VENUE_PREFIX = Regex("""^\s*VOID\s+""", RegexOption.IGNORE_CASE)

        /**
         * The calendar block's accessible label with its year, e.g. `Friday, January 8, 2027`. The weekday is
         * not resolved, so a label whose weekday contradicts its date still gives the printed date.
         */
        val LABEL_DATE_WITH_YEAR_FORMATTER: DateTimeFormatter =
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("EEEE, MMMM d, uuuu")
                .toFormatter(Locale.ENGLISH)
                .withResolverFields(ChronoField.YEAR, ChronoField.MONTH_OF_YEAR, ChronoField.DAY_OF_MONTH)

        /** The same label without a year, e.g. `Friday, August 7`. */
        val LABEL_DATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("EEEE, MMMM d")
                .toFormatter(Locale.ENGLISH)

        /** The rendered calendar spans re-joined, e.g. `FRI 07 AUG` — shouted, hence case-insensitive. */
        val RENDERED_DATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern("EEE d MMM")
                .toFormatter(Locale.ENGLISH)

        /** The ticket button — the venue's own guestlist raffle uses the same class and is not one. */
        const val TICKET_LINK = "a.void-event-button:not([href*=guestlist])"

        /**
         * The label opening the DJ billing, in each spelling (`WITH`, `LINEUP`, `LINE-UP`). Any other
         * label — `RAVE THE PLANET AFTER PARTY` — makes the paragraph a note.
         */
        val BILLING_LABEL = Regex("""with|$LINE_UP_WORD""", RegexOption.IGNORE_CASE)

        /** The venue's "the rest of the lineup isn't fixed yet" phrasings, with any dash lead-in. */
        val UNANNOUNCED_TAIL =
            Regex(
                """\s*[—–-]*\s*\b(?:and\s+more|more\s+to\s+be\s+announced|to\s+be\s+announced)\b.*$""",
                RegexOption.IGNORE_CASE
            )

        /** A comma segment that is only a country code in brackets: `(ITA)`, `(UK/DE)`. */
        val STRAY_ORIGIN_TAG = Regex("""\(\s*[A-Z]{2,3}(?:\s*[/,+&-]\s*[A-Z]{2,3})*\s*\)""")

        /** Two or more members joined by `&`, `and`, `b2b` or ` x `, then `as` and the name they play under. */
        val MEMBERS_AS_ALIAS = Regex("""\S.*?\s(?:&|and|und|b2b|x)\s.*?\S\s+as\s+(\S.*)""", RegexOption.IGNORE_CASE)
    }
}

/** Every night here is billed by its crews, so a bare `INFECTED x TORQUE` names two of them (#5080). */
private val VOID_CLUB_NAMES = setOf("VOID", "VOID Club")

/** The rendered calendar block re-joined into one `FRI 07 AUG` string, or `null` if a part is missing. */
private fun renderedDate(card: Element): String? {
    val weekday = card.textAt(".void-event-day") ?: return null
    val day = card.textAt(".void-event-number") ?: return null
    val month = card.textAt(".void-event-month") ?: return null
    return "$weekday $day $month"
}

/** Whether a non-billing paragraph carries a label and text after it: a notice, not the night's subtitle. */
private fun isNotice(paragraph: Element): Boolean = paragraph.textAt(".void-event-label") != null && bodyText(paragraph).isNotBlank()

/** A `.void-event-lineup` paragraph's text without its `.void-event-label`. */
private fun bodyText(paragraph: Element): String = paragraph.clone().also { it.select(".void-event-label").remove() }.text()
