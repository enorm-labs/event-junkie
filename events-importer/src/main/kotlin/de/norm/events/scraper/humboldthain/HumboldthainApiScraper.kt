package de.norm.events.scraper.humboldthain

import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.elfsight.ElfsightAction
import de.norm.events.scraper.elfsight.ElfsightEventNode
import de.norm.events.scraper.elfsight.OCCURRENCE_HORIZON_WEEKS
import de.norm.events.scraper.elfsight.elfsightActionUrl
import de.norm.events.scraper.elfsight.elfsightOccurrenceDates
import de.norm.events.scraper.elfsight.parseElfsightDate
import de.norm.events.scraper.elfsight.parseElfsightEventNodes
import de.norm.events.scraper.endOn
import de.norm.events.scraper.flatMapSkippingFailures
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.humboldthain.HumboldthainApiScraper.Companion.TICKET_URL_PATTERN
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isOnlyLiveMark
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.text.Normalizer
import java.time.Clock
import java.time.LocalDate

/** Public landing page every event links back to — the widget exposes no per-event URLs. */
private const val HUMBOLDTHAIN_URL = "https://www.humbikult.com/"

/**
 * Pure parser for Humboldthain Club's programme, from the JSON boot response of the Elfsight
 * "Event Calendar" widget embedded on its WordPress landing page.
 *
 * The page carries no events; the boot API returns the calendar as JSON. The payload shape and readers are
 * shared with the other Elfsight venue — see [de.norm.events.scraper.elfsight.ElfsightEventNode].
 *
 * **Recurrences are expanded.** The resident night is a *single* entry with a weekly repeat
 * rule the widget expands in the browser, so reading only `start.date` would import it once at
 * the series' long-past opening date and lose every upcoming occurrence. Weekly rules become one
 * event per occurrence over a rolling [OCCURRENCE_HORIZON_WEEKS] horizon, bounded further by the
 * rule's own end date or count ([elfsightOccurrenceDates]), which is why `sourceId` combines the
 * widget id with the occurrence date.
 *
 * **Artists come from the description's links, not its prose.** The roster is `ra.co/dj/<slug>`
 * anchors whose text is the DJ's name; the prose around them varies ("Lineup/Musik", "Line-up
 * Live:") and its other lines are door policy and awareness notes. One shape of prose is read beside them: a block headed
 * `LIVE ACTS` or `DJS` alone, in plain or mathematical letters, with one name per line ([listedActs], event 15415).
 *
 * **The genre and the end come from the text** ([humboldthainGenre], [humboldthainEnd]). The widget's own `end` is unreliable.
 *
 * **Every night is a party** unless the title opens with the one category marker, `KONZERT:` or
 * `CONCERT:`, which is stripped and makes the remainder the headliner, or the prose calls the night
 * a `Gameshow`, which is a quiz (EVENT_SCOPE.md §2, event 14744), or its title names a `Workshop`, which an open-decks night follows
 * (EVENT_SCOPE.md §3.2, event 15414) and which is typed other. The widget's `eventType` vocabulary
 * is ignored: the venue filled it with weekday labels ("Samstag, 14:00") that contradict
 * `start.time`.
 *
 * @see HUMBOLDTHAIN_LIMITATIONS for what the source does not publish.
 * @see HumboldthainWebsiteImporter for the HTTP fetch orchestrator.
 */
class HumboldthainApiScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every event from the Elfsight widget boot response [json], expanding weekly
     * recurrences into one event per occurrence.
     *
     * @param json the raw JSON body of the `p/boot/?w=<widgetId>` response.
     * @return the [ScrapedEvent]s; empty if absent, unparseable or without events.
     */
    fun scrape(json: String): List<ScrapedEvent> {
        val eventNodes = parseElfsightEventNodes(json, VENUE_NAME) ?: return emptyList()
        logger.info { "Found ${eventNodes.size} calendar entry/entries in Humboldthain widget response" }

        val parsed =
            eventNodes.flatMapSkippingFailures(logger, "Humboldthain event") { node ->
                parseEvent(SCRAPER_JSON.treeToValue(node, ElfsightEventNode::class.java))
            }

        // A series whose horizon overlaps a one-off entry of the same id would collide on sourceId.
        return parsed.distinctBy { it.sourceId }
    }

    /** Validates one calendar entry and expands it into one [ScrapedEvent] per occurrence date. */
    private fun parseEvent(node: ElfsightEventNode): List<ScrapedEvent> {
        val id = node.id.blankToNull()
        if (id == null) {
            logger.warn { "Humboldthain event has no id, skipping" }
            return emptyList()
        }

        val rawTitle = node.name.blankToNull()
        if (rawTitle == null) {
            logger.warn { "Humboldthain event '$id' has no name, skipping" }
            return emptyList()
        }

        val seriesStart = parseElfsightDate(node.start?.date)
        if (seriesStart == null) {
            logger.warn { "Humboldthain event '$id' has no parseable date, skipping" }
            return emptyList()
        }

        val concert = CONCERT_TITLE_PREFIX.containsMatchIn(rawTitle)
        val title = if (concert) rawTitle.replaceFirst(CONCERT_TITLE_PREFIX, "").trim().ifBlank { rawTitle } else rawTitle
        val descriptionHtml = node.description.blankToNull()
        val description = descriptionHtml?.let { Jsoup.parse(it) }

        // A "KONZERT:" or "CONCERT:" night bills its act in the title; every other night is a DJ party whose
        // roster, if announced, is the description's Resident Advisor artist links.
        val artists = (if (concert) headlinersFromTitle(title) else emptyList()) + djArtists(description).ifEmpty { listedActs(description) }
        val descriptionText = htmlParagraphText(descriptionHtml)
        // All-day entries carry a placeholder time; only a real clock value becomes a start time.
        val startTime = if (node.isAllDay) null else parseTime(node.start?.time.blankToNull())
        // `Einlass: Ab 20 Uhr` is the doors when it is before the calendar's time, which stays the start (event 15415).
        val endTime = humboldthainEnd(descriptionText, startTime)
        val type = eventType(title, concert, descriptionText)
        val genre = if (type == EventType.PARTY) humboldthainGenre(descriptionText) else null
        val doorsTime = labelledClock(descriptionText, DOORS_LABELS)?.takeIf { doors -> startTime?.let { doors < it } == true }

        return elfsightOccurrenceDates(node, seriesStart, LocalDate.now(clock), VENUE_NAME, id).map { date ->
            ScrapedEvent(
                title = title,
                description = descriptionText,
                eventType = type.name,
                genre = genre,
                eventDate = date,
                doorsTime = doorsTime,
                startTime = startTime,
                endDate = endTime?.let { endOn(date, startTime, it) },
                endTime = endTime,
                imageUrl =
                    node.coverImage
                        ?.url
                        .blankToNull()
                        ?.takeIf { it.startsWith("http") },
                sourceUrl = HUMBOLDTHAIN_URL,
                sourceId = "${EventSource.HUMBOLDTHAIN.sourceIdPrefix}$id-$date",
                ticketUrl = ticketUrl(node.actions, description),
                artists = artists
            )
        }
    }

    /** A concert by its title marker, a workshop by its title, a quiz when the prose calls it a game show, otherwise a party. */
    private fun eventType(
        title: String,
        concert: Boolean,
        descriptionText: String?
    ): EventType =
        when {
            concert -> EventType.CONCERT
            WORKSHOP.containsMatchIn(title) -> EventType.OTHER
            descriptionText != null && GAME_SHOW.containsMatchIn(descriptionText) -> EventType.QUIZ
            else -> EventType.PARTY
        }

    /**
     * The DJs billed on a night: the link text of every `ra.co/dj/<slug>` anchor in the
     * description, in document order, de-duplicated case-insensitively and filtered through the
     * shared [isNonArtistName]. A live mark alone behind the link makes the act LIVE. Resident Advisor *event* links in the same prose are ticket shops,
     * not performers, matched by [ticketUrl] instead.
     */
    private fun djArtists(description: Document?): List<ScrapedArtist> =
        description
            ?.select(RA_ARTIST_LINK_SELECTOR)
            ?.map { ScrapedArtist(name = it.text().trim(), role = if (isOnlyLiveMark(noteBehind(it))) ArtistRole.LIVE else ArtistRole.DJ) }
            ?.filter { it.name.isNotBlank() && !isNonArtistName(it.name) }
            ?.distinctBy { it.name.lowercase() }
            .orEmpty()

    /** The text between [link] and the next line break or link, such as `(live)` or the `live` of an `em`. */
    private fun noteBehind(link: Element): String =
        generateSequence(link.nextSibling()) { it.nextSibling() }
            .takeWhile { it !is Element || it.normalName() !in NOTE_ENDS }
            .joinToString("") { if (it is TextNode) it.text() else (it as? Element)?.text().orEmpty() }
            .replace('\u00A0', ' ')

    /** The acts of each block headed `LIVE ACTS` or `DJS`, one per line, an emoji after a name dropped. */
    private fun listedActs(description: Document?): List<ScrapedArtist> =
        description
            ?.select("div, p")
            ?.flatMap { block ->
                val lines = block.textLines()
                val role = lines.firstOrNull()?.let(::roleOfHeading)
                if (role == null) emptyList() else lines.drop(1).map { ScrapedArtist(name = it.replace(EMOJI, "").trim(), role = role) }
            }?.filter { it.name.isNotBlank() && !isNonArtistName(it.name) }
            ?.distinctBy { it.name.lowercase() }
            .orEmpty()

    /** The role a line gives the names below it when it is only a heading; NFKC folds `𝓓𝓙𝓢` to `DJS`. */
    private fun roleOfHeading(line: String): ArtistRole? {
        val heading = Normalizer.normalize(line, Normalizer.Form.NFKC).trim()
        return when {
            LIVE_HEADING.matches(heading) -> ArtistRole.LIVE
            DJ_HEADING.matches(heading) -> ArtistRole.DJ
            else -> null
        }
    }

    /**
     * The night's ticket-shop link: the widget's own "Presale Tickets" action when present,
     * otherwise a shop link written into the prose (a Resident Advisor event page or an Eventim
     * listing). A `ra.co/dj/` link is an artist profile, excluded by requiring [TICKET_URL_PATTERN].
     */
    private fun ticketUrl(
        actions: List<ElfsightAction>,
        description: Document?
    ): String? =
        elfsightActionUrl(actions)
            ?: description
                ?.select("a[href]")
                ?.map { it.attr("href").trim() }
                ?.firstOrNull { it.startsWith("http") && TICKET_URL_PATTERN.containsMatchIn(it) }

    companion object {
        /** Names the venue in the shared payload reader's warnings. */
        private const val VENUE_NAME = "Humboldthain"

        /** The venue's one category marker, opening a title it wants read as a concert rather than a party. */
        private val CONCERT_TITLE_PREFIX = Regex("""^(?:konzert|concert)\s*[:\-–—]\s*""", RegexOption.IGNORE_CASE)

        /** `Gameshow`, `Game-Show`, `Game Show`: the venue's word for a game night with prizes. */
        private val GAME_SHOW = Regex("""\bgame[\s-]?show""", RegexOption.IGNORE_CASE)

        private val WORKSHOP = Regex("""\bworkshop\b""", RegexOption.IGNORE_CASE)

        private val LIVE_HEADING = Regex("""live\s+acts?\s*:?""", RegexOption.IGNORE_CASE)
        private val DJ_HEADING = Regex("""djs\s*:?""", RegexOption.IGNORE_CASE)
        private val EMOJI = Regex("""[\p{IsExtended_Pictographic}&&[^\p{ASCII}]]+""")

        /** Resident Advisor **artist** profiles — the venue's machine-readable lineup markup. */
        private const val RA_ARTIST_LINK_SELECTOR = "a[href*=ra.co/dj/]"

        private val NOTE_ENDS = setOf("br", "a", "div", "p")

        /** Ticket shops the venue links from its prose: a Resident Advisor event page, Eventim, or any "ticket" URL. */
        private val TICKET_URL_PATTERN = Regex("""ra\.co/events/|eventim|dice\.fm|ticket""", RegexOption.IGNORE_CASE)
    }
}
