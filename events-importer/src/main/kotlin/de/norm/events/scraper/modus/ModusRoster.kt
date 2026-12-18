package de.norm.events.scraper.modus

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stripLineupBracket
import de.norm.events.scraper.textLines
import org.jsoup.nodes.Element

/**
 * The acts of a role-labelled roster, one label to a line: `Host: Julian Heun`, `Residents: Wolf Hogekamp, Ken Yamamoto`,
 * `Gäste: Robert Alan, TBA`, `DJ: Ernesto Linares (Calima)`. The `Spree vom Weizen` slam bills its readers so (events 19941 to
 * 19943). The host heads the bill, as on a `Modus Comedy` page, and a DJ's crew in brackets is no act.
 */
internal fun rosterLineup(description: Element?): List<ScrapedArtist> =
    description
        ?.select("p")
        .orEmpty()
        .flatMap { it.textLines() }
        .mapNotNull { ROSTER_LINE.matchEntire(it.trim()) }
        .flatMap { match ->
            val role = rosterRole(match.groupValues[1])
            splitSupportActs(match.groupValues[2])
                .map(::stripLineupBracket)
                .filterNot { it.isBlank() || isNonArtistName(it) }
                .map { ScrapedArtist(name = it, role = role) }
        }.distinctBy { it.name.lowercase() }

private fun rosterRole(label: String): ArtistRole =
    when (label.lowercase()) {
        "host", "moderation" -> ArtistRole.HEADLINER
        "dj", "djs" -> ArtistRole.DJ
        else -> ArtistRole.SUPPORT
    }

/** The types whose title names the night, not an act, so a roster in the description is the bill. */
internal val ROSTER_TYPES = setOf(EventType.COMEDY.name, EventType.READING.name)

private val ROSTER_LINE = Regex("""(host|moderation|residents?|gäste|guests?|djs?)\s*:\s*(\S.*)""", RegexOption.IGNORE_CASE)
