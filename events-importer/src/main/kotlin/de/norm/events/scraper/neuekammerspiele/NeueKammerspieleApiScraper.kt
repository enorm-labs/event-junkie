package de.norm.events.scraper.neuekammerspiele

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.inferVenueFormatType
import de.norm.events.scraper.parseTecPage
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.tecDateTime
import de.norm.events.scraper.tecDescription
import de.norm.events.scraper.tecImageUrl
import de.norm.events.scraper.tecSourceId
import de.norm.events.scraper.tecTermNames
import de.norm.events.scraper.tecText
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode

/**
 * Pure JSON parser for the Neue Kammerspiele's **The Events Calendar** REST API; the page shape and the field readers are [parseTecPage]'s.
 *
 * - **Most rows are films**, filed only under film genres (`Drama`, `Dokumentarfilm`, `Animation` …). [programmeType] keeps a
 * row with a stage category, or a foyer night with only its admission tags and a format its title names. Anything else is
 * dropped, so a new film genre needs no list here (EVENT_SCOPE.md §3.2).
 * - **The open card and board game evening is dropped**: the guests play, nobody performs. Karaoke and the jam session stay
 * (EVENT_SCOPE.md §5, recurring nights).
 * - **A Berliner Philharmoniker night is a live broadcast** of a classical concert, filed `Konzert`: dropped (§3.4).
 * - **A concert film is filed `Konzert` too**: `GEORGE MICHAEL – THE FAITH TOUR (OmU)` (events 18631–18633). Its title carries the cinema's
 * language mark (`OmU`, `OV`), which no stage night does, so [isFilm] drops it with the other films.
 * - **A ticketed date's slug ends in its kinoheld show id** (`die-lieben-eltern-3714637992`), which is the ticket link.
 * - **The monthly `Foyerkonzert` placeholder stays up after the venue posts the night with its act** (`Foyerkonzert – JUNIA`).
 * [dropAnnouncedPlaceholders] drops the placeholder then; alone on its night it stays, because the concert takes place.
 */
class NeueKammerspieleApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrapePage(json: String): TecPage = parseTecPage(json, EventSource.NEUE_KAMMERSPIELE, ::toScrapedEvent)

    /** [events] without a bare `Foyerkonzert` whose date and start time a named foyer concert shares, read across every page. */
    fun dropAnnouncedPlaceholders(events: List<ScrapedEvent>): List<ScrapedEvent> {
        val announced = events.filter { FOYER_CONCERT.matches(it.title) }.mapTo(HashSet()) { it.eventDate to it.startTime }
        val (placeholders, kept) =
            events.partition { it.title.equals(FOYER_CONCERT_SERIES, ignoreCase = true) && (it.eventDate to it.startTime) in announced }
        placeholders.forEach { logger.debug { "Skipping Neue Kammerspiele placeholder '${it.sourceId}': the night's act is posted" } }
        return kept
    }

    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val url = event.stringOrNull("url") ?: return null
        val slug = event.stringOrNull("slug") ?: return null
        val start = event.tecDateTime("start_date") ?: return null
        val cleanedTitle = event.tecText("title")?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Neue Kammerspiele event '$url' has no title, skipping" }
            return null
        }
        val categories = event.tecTermNames("categories")
        val description = event.tecDescription()
        val type = programmeType(title, categories)
        if (type == null || isClassicalBroadcast(title) || isFilm(title)) {
            logger.debug { "Skipping Neue Kammerspiele event '$title' $categories: not the stage programme" }
            return null
        }
        val end = event.tecDateTime("end_date")?.takeIf { it.isAfter(start) }

        return ScrapedEvent(
            title = title,
            description = description,
            eventType = type,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            imageUrl = event.tecImageUrl(),
            sourceUrl = url,
            sourceId = event.tecSourceId(EventSource.NEUE_KAMMERSPIELE, slug),
            ticketUrl = KINOHELD_SHOW_ID.find(slug)?.let { "$KINOHELD_SHOW_URL${it.groupValues[1]}" },
            free = categories.any { it.startsWith(FREE_ENTRY) },
            soldOut = cleanedTitle.soldOut,
            artists = artistsOf(title, type, description)
        ).forChildrenIf(childrensShowPhrase(title, null))
    }

    private companion object {
        /** The house's stage categories and the type each files. `Premiere` and `Event` sit beside one of them. */
        val STAGE_CATEGORIES =
            mapOf(
                "Theater" to EventType.SHOW.name,
                "Konzert" to EventType.CONCERT.name,
                "Comedy" to EventType.COMEDY.name,
                "Lesung" to EventType.READING.name,
                "Vortrag" to EventType.READING.name
            )

        /** The tags a foyer night carries in place of a category: its admission, and a table to book. */
        val ADMISSION_TAGS = setOf("Eintritt frei", "Eintritt frei - Spenden erwünscht", "Bitte reservieren")

        const val FREE_ENTRY = "Eintritt frei"

        /** The foyer's own formats. A karaoke night is a party by the shared title cues. */
        val FOYER_FORMATS = linkedMapOf("konzert" to EventType.CONCERT.name, "jam session" to EventType.CONCERT.name)

        val GAME_NIGHT = Regex("""spieleabend""", RegexOption.IGNORE_CASE)

        /** The bare title of a foyer concert whose act is not posted yet. */
        const val FOYER_CONCERT_SERIES = "Foyerkonzert"

        /** The foyer concert series, whose title names the act after a dash: `Foyerkonzert – JUNIA`. */
        val FOYER_CONCERT = Regex("""^Foyerkonzert\s*[–-]\s*(.+)$""", RegexOption.IGNORE_CASE)

        val CLASSICAL_BROADCAST = Regex("""philharmoniker""", RegexOption.IGNORE_CASE)

        /** A cinema's language mark in brackets: `(OmU)`, `(OmeU)`, `(OmdU)`, `(OV)`, `(OF)`. Case-sensitive, as cinemas write it. */
        val FILM_LANGUAGE_MARK = Regex("""\((?:Om(?:e|en|engl|d|dt)?U|OV|OF)\)""")

        val KINOHELD_SHOW_ID = Regex("""-(\d{10})$""")

        const val KINOHELD_SHOW_URL = "https://www.kinoheld.de/kino/kleinmachnow/neue-kammerspiele-kleinmachnow/vorstellung/"

        /**
         * The type a row of the stage programme files, or null for a film or a participation night. A stage category decides
         * the type. A row with only [ADMISSION_TAGS] is a foyer night, kept when its title names a format.
         */
        fun programmeType(
            title: String,
            categories: List<String>
        ): String? {
            categories.firstNotNullOfOrNull { STAGE_CATEGORIES[it] }?.let { return it }
            if (!categories.all { it in ADMISSION_TAGS } || GAME_NIGHT.containsMatchIn(title)) return null
            return inferVenueFormatType(title, null, FOYER_FORMATS).takeUnless { it == EventType.OTHER.name }
        }

        fun isClassicalBroadcast(title: String): Boolean = CLASSICAL_BROADCAST.containsMatchIn(title)

        fun isFilm(title: String): Boolean = FILM_LANGUAGE_MARK.containsMatchIn(title)

        /** A foyer concert bills the act its title names; a jam session and a karaoke night bill nobody. */
        fun artistsOf(
            title: String,
            type: String,
            description: String?
        ): List<ScrapedArtist> {
            FOYER_CONCERT.find(title)?.let { return headlinersFromTitle(it.groupValues[1]) }
            val unbilled = title.startsWith(FOYER_CONCERT_SERIES, ignoreCase = true) || "jam session" in title.lowercase()
            return if (unbilled) emptyList() else buildArtistsForEventType(title, null, type, description)
        }
    }
}
