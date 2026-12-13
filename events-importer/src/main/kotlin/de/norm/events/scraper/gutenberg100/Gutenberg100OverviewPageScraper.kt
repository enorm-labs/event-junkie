package de.norm.events.scraper.gutenberg100

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.DateTimeException
import java.time.LocalDate

/**
 * Pure parser for the flyers on Gutenberg100's home page. Each night is one `div.imageSubtitle`, a flyer whose caption reads
 * `dd.mm.yyyy Title`; a caption without a date (`Events`, a photo of the bar) is no night.
 *
 * A `Livemusic` title bills its band as a concert. A karaoke night bills no act: the `mit Björn` after it is the host. Any
 * other night is a DJ night, with its DJs after `mit` or in a closing `DJ …`. A night the bar is shut (`geschlossen`) is dropped.
 */
class Gutenberg100OverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val flyers = document.select("div.imageSubtitle").filter { DATED_CAPTION.containsMatchIn(it.caption().orEmpty()) }
        return flyers.parseListing(logger, "a Gutenberg100 flyer", url = sourceUrl) { parseFlyer(it, sourceUrl) }
    }

    private fun parseFlyer(
        flyer: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val caption = flyer.caption().orEmpty()
        val match = DATED_CAPTION.find(caption) ?: return null
        val date = parseDate(match.groupValues[DAY], match.groupValues[MONTH], match.groupValues[YEAR])
        if (date == null) {
            logger.warn { "Gutenberg100 caption '$caption' has an impossible date, skipping" }
            return null
        }
        val printed = caption.substring(match.range.last + 1).trim().blankToNull()
        if (printed == null) {
            logger.warn { "Gutenberg100 flyer for $date has no name, skipping" }
            return null
        }
        if (CLOSED.containsMatchIn(printed)) {
            logger.info { "Gutenberg100 is shut on $date ('$printed'), skipping" }
            return null
        }
        val band = LIVE_MUSIC.find(printed)?.let { printed.substring(it.range.last + 1).trim().blankToNull() }
        return ScrapedEvent(
            title = band ?: printed,
            eventType = if (band != null) EventType.CONCERT.name else EventType.PARTY.name,
            eventDate = date,
            imageUrl = flyer.hrefAt("a.imagewrapper") ?: flyer.imgSrcAt("img"),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.GUTENBERG100.sourceIdPrefix}$date",
            artists =
                when {
                    band != null -> listOf(ScrapedArtist(name = band, role = ArtistRole.HEADLINER))
                    KARAOKE.containsMatchIn(printed) -> emptyList()
                    else -> djsIn(printed)
                }
        )
    }

    private fun parseDate(
        day: String,
        month: String,
        year: String
    ): LocalDate? =
        try {
            LocalDate.of(year.toInt(), month.toInt(), day.toInt())
        } catch (_: DateTimeException) {
            null
        }

    /** `Good-Vibes-only mit DJ Pisi`, `Ladies Night mit Laydee Jen`, `Volles House DJ VILLAS`; `Basement Bash JR serious` names no DJ word. */
    private fun djsIn(title: String): List<ScrapedArtist> {
        val tail = (MIT_TAIL.find(title) ?: DJ_ENDS_NAME.find(title))?.groupValues?.get(1) ?: return emptyList()
        return splitDjList(tail)
            .mapNotNull { it.trim().blankToNull() }
            .filterNot(::isNonArtistName)
            .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
    }

    private fun Element.caption(): String? = textAt("span.caption")?.replace(SPACES, " ")

    private companion object {
        val SPACES = Regex("""[\s ]+""")

        /** `17.12.2026 Donnerstag Karaokeparty`: the date opens the caption. */
        val DATED_CAPTION = Regex("""^(\d{1,2})\.(\d{1,2})\.(\d{4})(?!\d)""")
        const val DAY = 1
        const val MONTH = 2
        const val YEAR = 3

        /** `Neujahr leider geschlossen!`. */
        val CLOSED = Regex("""\bgeschlossen\b""", RegexOption.IGNORE_CASE)

        /** `Livemusic GehROCK`, `Live-Music: ZIG ZAG`. */
        val LIVE_MUSIC = Regex("""^Live[\s-]*musi[ck]\b\s*:?""", RegexOption.IGNORE_CASE)

        /** `Karaokeparty`, `Heiligabend-Karaokeparty`, `Karaoke am Samstag mit Björn`. */
        val KARAOKE = Regex("""karaoke""", RegexOption.IGNORE_CASE)

        val MIT_TAIL = Regex("""\bmit\s+(.+)$""", RegexOption.IGNORE_CASE)

        val DJ_ENDS_NAME = Regex("""(?:^|[\s:])(DJs?\s+\S.*)$""")
    }
}
