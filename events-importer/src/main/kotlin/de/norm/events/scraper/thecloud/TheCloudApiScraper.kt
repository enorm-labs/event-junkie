package de.norm.events.scraper.thecloud

import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseTecPage
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.tecDateTime
import de.norm.events.scraper.tecDescription
import de.norm.events.scraper.tecImageUrl
import de.norm.events.scraper.tecOrganizerNames
import de.norm.events.scraper.tecSourceId
import de.norm.events.scraper.tecText
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode

/**
 * Pure JSON parser for The Cloud's **The Events Calendar** REST API; the page shape and the field readers are [parseTecPage]'s.
 *
 * - **Every event is filed under `Night Club`**, so a night is a party unless its title bills a live show
 *   (`LIVE ON STAGE: …`, `… LIVE IN BERLIN`, `… Live`), which is a concert of the act it names.
 *   A title `<act> – <tagline>` is a concert of `<act>` too when the tagline says `live @` (`RONIS GOLIATH – THE GAME TOUR live @ THE CLOUD`)
 *   or the prose says `<act> live` (`Erlebt SENIDAH live in Berlin`, event 14858).
 * - **The API time can be the doors**: when the prose prints `Einlass` at that time, the start is the `Start` or `Event` clock.
 * - **`website` is the promoter's ticket link**, copied from social media with `fbclid` and `utm_*` attached; those go.
 * - **The description stays plain text on purpose** (#5983). Its bold marks the label of each fact line
 *   (`📅 Wann 📅:`, `DATUM:`, `LOCATION:`, `Age:`), the date and place the event page already shows.
 */
class TheCloudApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrapePage(json: String): TecPage = parseTecPage(json, EventSource.THE_CLOUD, ::toScrapedEvent)

    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val slug = event.stringOrNull("slug") ?: return null
        val start = event.tecDateTime("start_date") ?: return null
        val cleanedTitle = event.tecText("title")?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "The Cloud event '$slug' has no title, skipping" }
            return null
        }
        val description = event.tecDescription()
        // The flat text, as before the stored description kept its lines (#4778).
        val flat = description?.replace('\n', ' ')
        val doors = labelledClock(flat, DOORS_LABELS)?.takeIf { it == start.toLocalTime() }
        val end = event.tecDateTime("end_date")?.takeIf { it.isAfter(start) }
        val liveAct = if (LIVE_SHOW.containsMatchIn(title)) liveAct(title) else headlinedLiveAct(title, flat)

        return ScrapedEvent(
            title = title,
            soldOut = cleanedTitle.soldOut,
            description = description,
            eventType = if (liveAct != null) EventType.CONCERT.name else partyUnlessTitled(title),
            eventDate = start.toLocalDate(),
            doorsTime = doors,
            startTime = if (doors != null) labelledClock(flat, EVENT_START_LABELS) else start.toLocalTime(),
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            imageUrl = event.tecImageUrl(),
            sourceUrl = event.stringOrNull("url") ?: return null,
            sourceId = event.tecSourceId(EventSource.THE_CLOUD, slug),
            ticketUrl = event.tecText("website")?.let(::withoutTracking),
            artists = listOfNotNull(liveAct?.let { ScrapedArtist(name = it) }),
            promoters = event.tecOrganizerNames()
        )
    }

    /** The type a title cue names, or a party: every event is filed as a club night. */
    private fun partyUnlessTitled(title: String): String = inferUnmarkedTitleType(title).takeUnless { it == EventType.OTHER.name } ?: EventType.PARTY.name

    /** The act a live-show title bills, or null when the title names none. */
    private fun liveAct(title: String): String? =
        LIVE_ACT_PATTERNS
            .firstNotNullOfOrNull {
                it
                    .find(title)
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
            }?.takeIf { it.isNotEmpty() }

    /** The `<act>` of a title `<act> – <tagline>` whose tagline is `live @ …`, or whose act the prose calls `<act> live`. */
    private fun headlinedLiveAct(
        title: String,
        flat: String?
    ): String? {
        val head =
            HEADED_TITLE
                .find(title)
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.takeIf { it.isNotEmpty() } ?: return null
        val tagline = title.substring(head.length)
        val inProse = flat != null && Regex("""${Regex.escape(head)}\s+live\b(?!-)""", RegexOption.IGNORE_CASE).containsMatchIn(flat)
        return head.takeIf { LIVE_AT.containsMatchIn(tagline) || inProse }
    }

    /** [url] without its social-media tracking parameters. */
    private fun withoutTracking(url: String): String {
        val stripped = url.replace(TRACKING_PARAMETER, "")
        return if ('?' in stripped) stripped else stripped.replaceFirst('&', '?')
    }

    private companion object {
        /** `LIVE` needs `ON STAGE` or `IN BERLIN` after it unless it ends the title, because `Live Music Night` bills no act. */
        const val LIVE_CUE = """LIVE(?:\s+(?:ON\s+STAGE|IN\s+BERLIN)\b|\s*$)"""

        val LIVE_SHOW = Regex("""\b$LIVE_CUE""", RegexOption.IGNORE_CASE)

        /** `LIVE ON STAGE: ВУИНДЛИЯ`, `NAIROBI NIGHTS PRÄSENTIERT RAYVANNY — LIVE IN BERLIN`, `ENCA LIVE ON STAGE ★ CLUB …`, `QUEST PISTOLS Live`. */
        val LIVE_ACT_PATTERNS =
            listOf(
                Regex("""^LIVE\s+ON\s+STAGE\s*:\s*(.+)$""", RegexOption.IGNORE_CASE),
                Regex("""^(?:.+?\bPRÄSENTIERT\s+)?(.+?)\s*[—–-]?\s+$LIVE_CUE""", RegexOption.IGNORE_CASE)
            )

        /** The head of a title before its first spaced dash: `SENIDAH – ZUM ERSTEN MAL IN BERLIN!`. */
        val HEADED_TITLE = Regex("""^(.+?)\s+[—–-]\s+\S""")

        /** `live @ THE CLOUD`, `live at The Cloud`: a show at this room, not a `Live Music Night`. */
        val LIVE_AT = Regex("""\blive\s+(?:@|at\s)""", RegexOption.IGNORE_CASE)

        /** The words before the show's own clock when the API time is the doors: `START: 23:00`, `Event: 19:00–22:00`. */
        const val EVENT_START_LABELS = "$START_LABELS|event"

        val TRACKING_PARAMETER = Regex("""[?&](?:fbclid|utm_[a-z]+)=[^&#]*""")
    }
}
