package de.norm.events.scraper.donau115

import de.norm.events.common.BERLIN
import de.norm.events.common.DescriptionMarkup
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.SCRAPER_JSON
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dropPastEvents
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.stringOrNull
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for Donau115's Firebase `events.json`: an object of entries keyed by push id, one entry per act, with
 * `bandName`, an ISO `date`, a `description` and an `images` list. Entries that share a date are one night's bill, as
 * the site shows them, so they become one event keyed by the date, the acts in key order. An entry whose `live` is not
 * `true` is unpublished. A time appears only in the prose or in a title's parenthesis; the night otherwise takes the
 * header's opening time. `contactEmail` is the booker's address, never shown on the site, and is not read.
 */
class Donau115ApiScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        json: String,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val root = SCRAPER_JSON.readTree(json)
        if (!root.isObject) {
            logger.warn { "Donau115 events payload is not an object" }
            return emptyList()
        }
        val acts = root.properties().map { it.value }.filter { it.path("live").asBoolean(false) }
        logger.info { "Found ${acts.size} published Donau115 act(s)" }
        val (dated, undated) = acts.map { it.stringOrNull("date")?.let(::parseIsoDate) to it }.partition { it.first != null }
        if (undated.isNotEmpty()) logger.warn { "Skipping ${undated.size} Donau115 act(s) without a readable date" }
        val nights = dated.groupBy({ checkNotNull(it.first) }, { it.second })
        val events = nights.entries.mapSkippingFailures(logger, { "Donau115 night ${it.key}" }) { (date, bill) -> night(date, bill, sourceUrl) }
        return events.dropPastEvents(clock) { dropped -> logger.info { "Dropped $dropped past Donau115 night(s)" } }
    }

    private fun night(
        date: LocalDate,
        bill: List<JsonNode>,
        sourceUrl: String
    ): ScrapedEvent? {
        val acts = bill.mapNotNull { act -> act.stringOrNull("bandName")?.let { Act(it, act.stringOrNull("description"), act) } }
        if (acts.isEmpty()) {
            logger.warn { "Donau115 night $date names no act, skipping" }
            return null
        }
        val texts = acts.flatMap { listOfNotNull(it.rawName, it.description) }
        val description =
            if (acts.size == 1) {
                acts.single().description
            } else {
                // Each act's name heads its text in bold, as the site sets it apart (event 11670).
                acts.joinToString("\n\n") { listOfNotNull(boldName(it.name), it.description).joinToString("\n") }
            }
        return ScrapedEvent(
            title = acts.joinToString(" + ") { it.name },
            description = description,
            // An open stage is a concert with no act (EVENT_SCOPE.md §2).
            eventType = EventType.CONCERT.name,
            eventDate = date,
            doorsTime = texts.firstNotNullOfOrNull { labelledClock(it, DOORS_LABELS) } ?: HOUSE_OPENING,
            startTime = texts.firstNotNullOfOrNull { labelledClock(it, DONAU_START_LABELS) },
            imageUrl =
                acts.firstNotNullOfOrNull {
                    it.node
                        .path("images")
                        .firstOrNull()
                        ?.asString("")
                        .blankToNull()
                },
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.DONAU115.sourceIdPrefix}$date",
            free = acts.any { hasFreeEntryPhrase(it.description) },
            soldOut = acts.any { it.soldOut },
            artists = acts.filterNot { SERIES.containsMatchIn(it.name) }.flatMap { artistsOf(it.name) }
        )
    }

    /**
     * `A | B | C` and `A/ B/ C` bill a group by its members, and a quoted work, `#11` or `SOLO` is not part of an act's name.
     * The house's own variety series bills only the guests after its edition (event 12516).
     * Three or more bare surnames split by `/` or ` | ` (`Jermyn / Duboule / Pierre / Traxel`, `Yamani | Spallati | Alunni`) bill
     * nobody: a surname alone is not an act's name (event 16275, #5830, #5866).
     */
    private fun artistsOf(name: String): List<ScrapedArtist> {
        val billed = name.replace(HOUSE_SERIES_EDITION, "").blankToNull() ?: return emptyList()
        if (SURNAMES_ONLY.matches(billed)) return emptyList()
        return headlinersFromTitle(billed.replace(MEMBER_SEPARATOR, " + ").replace(SERIES_NUMBER, "")).mapNotNull { artist ->
            artist.name
                .replace(QUOTED_WORK, "")
                .replace(SOLO_TAIL, "")
                .blankToNull()
                ?.let { artist.copy(name = it) }
        }
    }

    /** [name] as a bold line, unless a marker at its edge would keep the span from closing. */
    private fun boldName(name: String): String =
        if (name.first().isMarkupEdge() || name.last().isMarkupEdge()) name else "${DescriptionMarkup.BOLD}$name${DescriptionMarkup.BOLD}"

    private fun Char.isMarkupEdge(): Boolean = isWhitespace() || this == '*' || this == '_'

    private class Act(
        val rawName: String,
        val description: String?,
        val node: JsonNode
    ) {
        private val cleanedName = cleanEventTitle(rawName.replace(TIMED_PARENTHESIS, ""))
        val name: String = cleanedName.text
        val soldOut: Boolean = cleanedName.soldOut
    }

    private companion object {
        /** The header prints `19:30–??:??` above every night. */
        val HOUSE_OPENING: LocalTime = LocalTime.of(19, 30)

        /** `MUSIC STARTS 20:00`, `opening set: 21:00`, `set 1 21:30`, beside the shared start words. */
        const val DONAU_START_LABELS = """$START_LABELS|opening set|set 1"""

        /** `Two-Song Tuesday (MUSIC STARTS 20:00)`: the time is read, then cut from the title. */
        val TIMED_PARENTHESIS = Regex("""\s*\([^)]*\d{1,2}[:.]\d{2}[^)]*\)""")

        /** `Domingo Fantástico #7`, `Domingo Fantástico X with Antajayú and Isa Otoya`: the series, its edition and the `with`. */
        val HOUSE_SERIES_EDITION = Regex("""^Domingo Fantástico\b(?:\s+(?:#\d+|[IVXLC]+\b))?(?:\s+with\b)?\s*""", RegexOption.IGNORE_CASE)

        val SERIES = Regex("""\b(?:two-song tuesday|open stage|open mic|jam)\b""", RegexOption.IGNORE_CASE)

        /** Three or more single capitalised words split by `/`, with or without spaces, or by a spaced `|`. */
        val SURNAMES_ONLY = Regex("""\p{Lu}[\p{L}'’-]*(?:(?:\s*/\s*|\s+\|\s+)\p{Lu}[\p{L}'’-]*){2,}""")

        val MEMBER_SEPARATOR = Regex("""\s+\|\s+|\s*/\s+|\s+/\s*""")
        val SERIES_NUMBER = Regex("""\s+#\d+\b""")
        val QUOTED_WORK = Regex("""\s*[“"„][^“”"„]+[”"“]""")
        val SOLO_TAIL = Regex("""\s+solo$""", RegexOption.IGNORE_CASE)
    }
}
