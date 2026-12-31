package de.norm.events.scraper.cosmiccomedy

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseTecPage
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.stripSoldOutMarker
import de.norm.events.scraper.tecDateTime
import de.norm.events.scraper.tecDescription
import de.norm.events.scraper.tecImageUrl
import de.norm.events.scraper.tecOrganizerNames
import de.norm.events.scraper.tecSourceId
import de.norm.events.scraper.tecTermNames
import de.norm.events.scraper.tecText
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.LocalTime

/**
 * Pure JSON parser for Cosmic Comedy Berlin's **The Events Calendar** REST API
 * (`/wp-json/tribe/events/v1/events`).
 *
 * The API rather than the listing's `Event` JSON-LD, which covers only the current view (22 events at capture, the
 * API 57) and omits the categories, organizers and full descriptions.
 *
 * - **Everything here is comedy**, so every event is a [EventType.SHOW]. The `categories` name
 * a format or a language (`Showcase`, `Open Mic`, `Comedy Special`, `English Language`), never
 * a musical genre, so nothing is stored as one.
 * - **The programme is mostly one recurring house night.** 57 events resolve to 11 distinct
 * titles; the `slug` identifies an event, with the date [tecSourceId] adds for a recurring one.
 * - **No prices anywhere.** `cost` and `cost_details` are empty on every event.
 * - **Sold out is only in the title** (`LATE SHOW (SOLD OUT!!!)`): the API has no stock field.
 * - **The description opens with an embedded Universe ticket widget**, whose target id is the
 * ticket link where the event sets no `website`. A visiting act's night can link its own shop in
 * the text instead (`Tickets for …`, `ENTRADAS`), and that link is the fallback after the widget.
 * - **A house night bills its comedians in the description**, one per line under a
 * `★★★★★ THE ACTS ★★★★★` heading, each with a country code: `Ayla Merino (MEX)`.
 * - **The API's `start_date` is the doors time** (#6685): a house night prints `Doors: 19:00 Pizza: 20:15 Show: 21:00`,
 * and [showTimes] reads the show as the start.
 * - **The description keeps its bold and italic** (#5983): the club bolds the neighbourhood, the format and the door
 * time in its prose. The act list and the ticket link are read from the raw HTML, so no reader sees the markers.
 *
 * @see CosmicComedyWebsiteImporter for the HTTP fetch orchestrator.
 * @see de.norm.events.scraper.parseTecPage for the page shape and the field readers.
 */
class CosmicComedyApiScraper {
    private val logger = KotlinLogging.logger {}

    /** Parses one page of the events endpoint; [parseTecPage] says how a malformed page or event degrades. */
    fun scrapePage(json: String): TecPage = parseTecPage(json, EventSource.COSMIC_COMEDY, ::toScrapedEvent)

    /** Maps one API event, or `null` when it lacks the slug or start date that identify it. */
    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val slug = event.stringOrNull("slug") ?: return null
        val start = event.tecDateTime("start_date") ?: return null
        val cleanedTitle = event.tecText("title")?.let { cleanEventTitle(it) }
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Cosmic Comedy event '$slug' has no title, skipping" }
            return null
        }
        val categories = event.tecTermNames("categories")
        val lines = descriptionLines(event)
        val (doors, show) = showTimes(lines, start.toLocalTime())

        return ScrapedEvent(
            title = title,
            description = event.tecDescription(keepMarkup = true),
            // The club programmes nothing but comedy.
            eventType = EventType.COMEDY.name,
            eventDate = start.toLocalDate(),
            startTime = show,
            doorsTime = doors,
            imageUrl = event.tecImageUrl(),
            sourceUrl = event.path("url").asString(""),
            sourceId = event.tecSourceId(EventSource.COSMIC_COMEDY, slug),
            ticketUrl = ticketUrl(event),
            soldOut = cleanedTitle.soldOut,
            artists = headlinerOf(title, categories).ifEmpty { billedActs(lines) },
            promoters = event.tecOrganizerNames()
        )
    }

    /**
     * The performer, for nights filed as a `Comedy Special` or `Solo Show` — the club's markers for a named act
     * rather than the house showcase. Those titles are all `"<Performer> – <Show>"`, so the part
     * before the dash is the act; a special without one yields no artist rather than a guess. The
     * recurring showcase and open-mic nights name no performer in the title; [billedActs] reads theirs.
     *
     * **A night filed as both a special and a [SHOWCASE_CATEGORY] is the house showcase**, whatever
     * the marker says, and it names no performer either. The club's own recurring night is titled
     * `"Comedy, Pizza and Shots – SHOWCASE FRIDAY"`, and one edition of it went out as `"Laughs,
     * Pizza & Shots – English Comedy Night in the Heart of Berlin!"` carrying both categories: the
     * part before the dash was stored as an act, so a night's name became an artist (#1789). Across
     * the live programme every other special names a real comedian and carries no showcase
     * category, so the pair is the signal and nothing about the string has to be guessed at.
     *
     * The title still carries a leading `SOLD OUT!`, which would become part of the name (#7814).
     */
    private fun headlinerOf(
        title: String,
        categories: List<String>
    ): List<ScrapedArtist> {
        val performer =
            stripSoldOutMarker(title)
                .takeIf { namesAPerformer(categories) }
                ?.split(TITLE_DASHES)
                ?.takeIf { it.size > 1 }
                ?.first()
                ?.blankToNull()
        return listOfNotNull(performer?.let { ScrapedArtist(name = it) })
    }

    /**
     * The description's text, one trimmed line per `<br>`, `<p>` or `<div>`: the act list and the timetable are
     * read line by line, and the heading's own element can carry the next heading.
     */
    private fun descriptionLines(event: JsonNode): List<String> {
        val html = event.stringOrNull("description") ?: return emptyList()
        return Jsoup
            .parseBodyFragment(html.replace(LINE_BREAKS, "\n"))
            .body()
            .wholeText()
            .lines()
            .map { it.trim() }
    }

    /**
     * (doors, start) from a house night's timetable (#6685): the `Show:` clock is the start, and the `Doors:` clock
     * the doors, else [apiStart]. One past night's `start_date` read 08:00 under a `Doors: 19:00` line, so the
     * printed line wins. Without a `Show:` line, (null, [apiStart]), as a visiting act's night prints none.
     */
    private fun showTimes(
        lines: List<String>,
        apiStart: LocalTime
    ): Pair<LocalTime?, LocalTime> {
        val show = lines.firstNotNullOfOrNull { clockAfter(SHOW_LINE, it) } ?: return null to apiStart
        val doors = lines.firstNotNullOfOrNull { clockAfter(DOORS_LINE, it) } ?: apiStart
        return doors to show
    }

    private fun clockAfter(
        label: Regex,
        line: String
    ): LocalTime? =
        label
            .find(line)
            ?.groupValues
            ?.get(1)
            ?.let { parseClock(it) }

    /**
     * The comedians a house night lists under its [ACTS_HEADING], up to the next `★` heading, each
     * without its country code. `To be announced` yields nothing. The host line above the heading
     * is not read: one MC hosts every night.
     */
    private fun billedActs(lines: List<String>): List<ScrapedArtist> {
        val heading = lines.indexOfFirst { ACTS_HEADING.containsMatchIn(it) }
        if (heading < 0) return emptyList()
        return lines
            .drop(heading + 1)
            .takeWhile { HEADING_STARS !in it }
            .map { it.replace(COUNTRY_CODE, "").trim() }
            .filter { it.isNotBlank() && !UNANNOUNCED.matches(it) && !isNonArtistName(it) }
            .distinctBy { it.lowercase() }
            .map { ScrapedArtist(name = it) }
    }

    /** Whether [categories] mark a named act: a [PERFORMER_CATEGORIES] entry that is not also a showcase. */
    private fun namesAPerformer(categories: List<String>): Boolean =
        categories.any { category -> PERFORMER_CATEGORIES.any { it.equals(category, ignoreCase = true) } } &&
            categories.none { it.equals(SHOWCASE_CATEGORY, ignoreCase = true) }

    /**
     * The ticket link: the event's own `website` where set, otherwise the Universe listing embedded
     * as a widget in the description. That widget is the club's season listing for its recurring
     * nights, so most events share one URL — still where their tickets are sold. A visiting act's
     * night has neither and links its shop in the text, so the last fallback is [descriptionTicketLink].
     * Events with none are stored without a link rather than pointing at the front page.
     */
    private fun ticketUrl(event: JsonNode): String? {
        val description = event.path("description").asString("")
        return event.path("website").asString("").takeIf { it.isNotBlank() }
            ?: UNIVERSE_WIDGET_PATTERN
                .find(description)
                ?.groupValues
                ?.get(1)
                ?.let { "$UNIVERSE_EVENT_BASE$it" }
            ?: descriptionTicketLink(description)
    }

    /**
     * The first link in [description] whose text names tickets (#5398): `Tickets for TEREZA HOSSA @ Cosmic Comedy` to
     * loveyourartist.com, `ENTRADAS` to enterticket.es. The text decides, because the same descriptions also link the
     * host's own site and a press review. A link back to the club's own site is not a shop.
     */
    private fun descriptionTicketLink(description: String): String? =
        description.takeIf { it.isNotBlank() }?.let { html ->
            Jsoup
                .parseBodyFragment(html)
                .select("a[href]")
                .firstOrNull { anchor -> TICKET_LINK_TEXT.containsMatchIn(anchor.text()) && isOffSiteHttpLink(anchor.attr("href")) }
                ?.attr("href")
                ?.trim()
        }

    private fun isOffSiteHttpLink(href: String): Boolean {
        val host = runCatching { URI(href.trim()) }.getOrNull()?.takeIf { it.scheme in HTTP_SCHEMES }?.host ?: return false
        return !host.equals(CLUB_HOST, ignoreCase = true) && !host.endsWith(".$CLUB_HOST", ignoreCase = true)
    }
}

/** The words a description's link to a ticket shop says: English, Spanish, German (#5398). */
private val TICKET_LINK_TEXT = Regex("""\b(?:tickets?|entradas|karten)\b""", RegexOption.IGNORE_CASE)

/** The club's own host, whose pages are never the ticket shop. */
private const val CLUB_HOST = "comedyclubberlin.com"

private val HTTP_SCHEMES = setOf("http", "https")

/** The categories the club puts on a night with a named act rather than its house showcase (#5123). */
private val PERFORMER_CATEGORIES = listOf("Comedy Special", "Solo Show")

/** The category of the club's recurring house night, which names a format and never an act. */
private const val SHOWCASE_CATEGORY = "Showcase"

/** The heading the house nights list their comedians under. */
private val ACTS_HEADING = Regex("""★\s*THE ACTS\s*★""", RegexOption.IGNORE_CASE)

/** The stars every description heading is framed with; the next one ends the act list. */
private const val HEADING_STARS = "★"

/** The tags that end a line of the description: a `<br>`, and an opening or closing `<p>` or `<div>`. */
private val LINE_BREAKS = Regex("""<br[^>]*>|</?(?:p|div)\b[^>]*>""", RegexOption.IGNORE_CASE)

/** The country code after a comedian's name, `(MEX)`, or `(???)` where the club does not know it. */
private val COUNTRY_CODE = Regex("""\s*\((?:[A-Z]{2,3}|\?+)\)\s*$""")

/** The timetable's show line, `Show: 21:00`, whose clock is the start. */
private val SHOW_LINE = Regex("""(?<!\p{L})Show:\s*(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)

/** The timetable's doors line, `Doors: 19:00`. */
private val DOORS_LINE = Regex("""(?<!\p{L})Doors:\s*(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)

/** The club's placeholder for a night whose acts are not yet booked. */
private val UNANNOUNCED = Regex("""to be announced\.?""", RegexOption.IGNORE_CASE)

/** The dashes the club separates a performer from their show title with. */
private val TITLE_DASHES = Regex("[–—]")

/** Captures the Universe listing id out of the ticket widget embedded in a description. */
private val UNIVERSE_WIDGET_PATTERN = Regex("""data-target-id="([^"]+)"""")

/** Universe's public listing URL, to which a widget's target id is appended. */
private const val UNIVERSE_EVENT_BASE = "https://www.universe.com/events/"
