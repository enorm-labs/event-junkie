package de.norm.events.scraper.tresor

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.CleanedTitle
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.RunningOrderClock
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.ogImageUrl
import de.norm.events.scraper.parseBasicIsoDatePrefix
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for a Tresor event page (`/event/YYYYMMDD-<slug>/`).
 *
 * Repeats the listing's floor-grouped lineup and adds what the listing lacks: a **set time per
 * artist** and a blurb. Each `a.lineup-item` pairs a `.lineup-time` with a `.lineup-name`; the time
 * is written `23:00-02:00`, `04:30 – 07:30` or `07:30-END`, and an unannounced slot still holds its
 * place as `???`. The slot of the floor that opens first is also the event's start time: the venue
 * publishes no doors or start time.
 *
 * Only a page whose `<body>` is `single-event` is an event. Tresor has answered every event URL
 * with a redirect to its home page (#2000), and parsing the home page as the event would lose the
 * listing's data without a trace.
 *
 * The blurb is followed by an underscore rule and then several screens of guest and ticket
 * policy repeated verbatim on every night ("Garderobe at Tresor is now self-service lockers…"),
 * so only the part above that rule is kept.
 *
 * @see TresorOverviewPageScraper for the listing (discovery, date, floors, fallback).
 * @see TresorWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://tresorberlin.com/event/20260801-tresor-klubnacht/">Example event page</a>
 */
class TresorDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses an event page into a [ScrapedEvent], or `null` without a title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl], its date and [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        if (document.selectFirst(EVENT_PAGE) == null) {
            val landedOn = document.selectFirst("link[rel=canonical]")?.attr("href")
            logger.warn { "Not an event page (landed on $landedOn), keeping the listing's data" }
            return null
        }
        val slug = extractEventSlug(sourceUrl, EVENT_PATH_PREFIX)
        val cleanedTitle = parseTitle(document)
        if (cleanedTitle == null) {
            logger.warn { "Event page has no title, skipping" }
            return null
        }
        val title = cleanedTitle.text

        // Every event page repeats the whole programme in its footer as `article.event-item` blocks —
        // the listing's markup — so parsing must stay inside this event's own section.
        val content = document.selectFirst(MAIN_CONTENT) ?: document
        val eventDate = parseBasicIsoDatePrefix(slug)

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            description = parseDescription(content),
            eventType = EventType.PARTY.name,
            eventDate = eventDate ?: UNRESOLVED_EVENT_DATE,
            startTime = parseStartTime(content),
            imageUrl = parsePoster(document),
            ticketUrl = parseTicketUrl(content),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.TRESOR.sourceIdPrefix}$slug",
            artists = parseRunningOrder(content, eventDate)
        )
    }

    /**
     * The opening set of the floor that opens first, which need not be the first on the page: Globus
     * opened New Year's Eve 2026 at `21:00`, below a Tresor floor from `22:00`. A floor that opens
     * before noon opens the morning after. `null` when the first floor's opening is unannounced,
     * because another floor's could be later than it.
     */
    private fun parseStartTime(content: Element): LocalTime? {
        val openings = content.select(".floor").map { floor -> H_MM_CLOCK.find(floor.textAt(".lineup-time").orEmpty())?.let { parseTime(it.value) } }
        return openings.firstOrNull()?.let { openings.filterNotNull().minWith(compareBy({ time -> time < NOON }, { time -> time })) }
    }

    /**
     * The lineup per floor, each act with its slot's start and end (#2002). A floor's first slot
     * before noon is already the next day, as the Globus floor opening at `00:00` is; each later
     * slot starting earlier than the one before has crossed midnight. `END` and a missing time
     * leave the end unknown, and without the night's date no slot gets a time at all. An act is
     * [ArtistRole.LIVE] when its `.lineup-subtitle` reads `LIVE` or `LIVE Hybrid`, or its name ends
     * in a live format; a subtitle such as `Live Visuals` leaves it [ArtistRole.DJ] (#5400).
     */
    private fun parseRunningOrder(
        content: Element,
        eventDate: LocalDate?
    ): List<ScrapedArtist> =
        content
            .select(".floor")
            .flatMap { floor ->
                val stage = floor.textAt(".floor-name")?.let(::normalizeFloor)
                val sets = floorSetTimes(floor.select(".lineup-item").map { it.textAt(".lineup-time").orEmpty() }, eventDate)
                floor.select(".lineup-item").zip(sets).flatMap { (item, set) ->
                    val name = item.textAt(".lineup-name").orEmpty()
                    val markedLive = LIVE_SUBTITLE.matches(item.textAt(".lineup-subtitle").orEmpty())
                    actsOf(name, stage).map {
                        it.copy(role = if (markedLive) ArtistRole.LIVE else it.role, setStart = set.first, setEnd = set.second)
                    }
                }
            }.distinctBy { it.name.lowercase() }

    /** Each slot's start and end on one floor, in slot order; see [parseRunningOrder] for the day rules. */
    private fun floorSetTimes(
        slots: List<String>,
        eventDate: LocalDate?
    ): List<Pair<Instant?, Instant?>> {
        val clock = RunningOrderClock(eventDate ?: return slots.map { null to null }, dayBreak = NOON)
        return slots.map { slot ->
            val match = SLOT_TIME.find(slot)
            match?.let { parseTime(it.groupValues[1]) }?.let { clock.slot(it, parseTime(match.groupValues[2])) } ?: (null to null)
        }
    }

    /**
     * The night's poster. `og:image` names it at 1536 px, well under the image cap, where the page's
     * own `<img>` in the `aside.hero-outer` above the main content serves the 2880 px original. The
     * `<img>` is the fallback, its lazy `data-src` before a `src` that can be a placeholder.
     */
    private fun parsePoster(document: Document): String? {
        val hero = document.selectFirst(HERO)
        return listOfNotNull(
            document.ogImageUrl(),
            hero?.selectFirst("img[data-src]")?.attr("data-src"),
            hero?.selectFirst("img[src]")?.attr("src")
        ).map { it.trim() }.firstOrNull { it.startsWith("http") }
    }

    /**
     * The event's name from the document title with the site suffix stripped — the page renders no
     * heading. Only when this page stands alone; a successful merge keeps the listing's `.event-title`.
     */
    private fun parseTitle(document: Document): CleanedTitle? =
        (document.selectFirst("meta[property=og:title]")?.attr("content") ?: document.title())
            .substringBefore(SITE_TITLE_SEPARATOR)
            .blankToNull()
            ?.let(::cleanEventTitle)

    /**
     * The event's own blurb: the `.main-text` lines above the standing guest and ticket policy,
     * which is identical on every night — storing it would put the same several screens of prose
     * on all 30 events. The policy starts at an underscore rule or, on pages without one, at its
     * own `Ticket Policy` or `Guest Information` heading. A page with only the policy has no blurb
     * (#5972).
     */
    private fun parseDescription(content: Element): String? =
        content
            .selectFirst(".main-text")
            ?.clone()
            ?.apply { withoutPolicySections() }
            ?.wholeText()
            ?.split(POLICY_RULE)
            ?.firstOrNull()
            ?.lines()
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.joinToString("\n")
            ?.takeIf { it.isNotBlank() }

    /** Removes the first policy heading and everything after it, at the level of [this] element's children. */
    private fun Element.withoutPolicySections() {
        val heading = select(":scope :is(h2, h3)").firstOrNull { POLICY_HEADING.matches(it.text().trim()) } ?: return
        val top: Node = generateSequence(heading) { it.parent() }.first { it.parent() == this }
        generateSequence(top) { it.nextSibling() }.toList().forEach { it.remove() }
    }

    /**
     * The night's Resident Advisor event, linked as "Tickets via RA" in the policy text below the
     * blurb (#5106). Every page also links the club's generic RA page, and one page links the
     * placeholder `ra.co/events/XXXXX`; only a numbered event counts.
     */
    private fun parseTicketUrl(content: Element): String? =
        content
            .select(".main-text a[href]")
            .map { it.attr("href").trim() }
            .firstOrNull { RA_EVENT_URL.matches(it) }

    private companion object {
        /** The event's own section; the page's footer repeats the whole programme below it. */
        const val MAIN_CONTENT = "main.main-content"

        /** The block above the main content that shows the night's poster. */
        const val HERO = "aside.hero-outer"

        /** The separator WordPress puts between the event name and the site name. */
        const val SITE_TITLE_SEPARATOR = " | "

        /** A slot's start and, unless it runs to `END`, its end: `23:00-02:00`, `04:30 – 07:30`. */
        val SLOT_TIME = Regex("""(\d{1,2}:\d{2})\s*[-–]\s*(\d{1,2}:\d{2})?""")

        /** Only a `<body>` of this class is an event page; the home page carries `home`. */
        const val EVENT_PAGE = "body.single-event"

        /** A floor's first slot before this is past midnight already. */
        val NOON: LocalTime = LocalTime.NOON

        /** The underscore rule separating the event's blurb from the standing policy text. */
        val POLICY_RULE = Regex("""_{5,}""")

        /** The headings the standing policy text opens with, where a page has no [POLICY_RULE]. */
        val POLICY_HEADING = Regex("""(?:Ticket Policy|Guest Information):?""", RegexOption.IGNORE_CASE)

        /** A `.lineup-subtitle` that bills a live set: `LIVE`, `LIVE Hybrid`. */
        val LIVE_SUBTITLE = Regex("""live(?:\s+(?:set|hybrid))?""", RegexOption.IGNORE_CASE)

        /** A numbered Resident Advisor event page. */
        val RA_EVENT_URL = Regex("""^https://(www\.)?ra\.co/events/\d+/?$""")
    }
}
