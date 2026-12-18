package de.norm.events.scraper.silentgreen

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.isNonArtistName

/**
 * The acts on a festival night's sub-line, each a headliner: `Mariana Carrilho »Flor Do Ibo«` over `Hanne Lippard & Renato Grieco
 * »Today’s Special«`. A work title in `»…«` is never an act. Each line splits on `, `, ` & ` and ` with `, and the partner after
 * ` with ` stays whole: `Rian Treanor with Rotherham Sight & Sound` is two acts, not three. A line with a German ` mit ` describes a
 * programme and bills nobody: `Spatial Audio Experimentation Lab Finale mit Sound Practice Research & Lab Fellows`.
 */
internal fun festivalNightActs(lines: List<String>): List<ScrapedArtist> =
    lines
        .filterNot { PROGRAMME_WITH.containsMatchIn(it) }
        .map { it.replace(WORK_TITLE, " ").replace(SPACE_RUN, " ").trim() }
        .flatMap { it.split(LIST_COMMA) }
        .flatMap { segment ->
            val parts = segment.split(WITH_PARTNER, limit = 2)
            parts.first().split(AMPERSAND) + parts.drop(1)
        }.map { it.trim() }
        .filterNot { it.isBlank() || isNonArtistName(it) }
        .distinctBy { it.lowercase() }
        .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }

/** Whether [title] bills a festival's night: the festival and its year, a colon, then the night's own name (`CTM 2027: Methoding`). */
internal fun isFestivalYearNight(title: String): Boolean = FESTIVAL_YEAR_NIGHT.containsMatchIn(title.trim())

private val FESTIVAL_YEAR_NIGHT = Regex("""^[^:|]{2,60}\s(?:19|20)\d{2}\s*:\s*\S""")

/** A work's title in guillemets: `»After Pneuma«`. */
private val WORK_TITLE = Regex("""»[^«]*«""")

private val SPACE_RUN = Regex("""\s+""")

private val LIST_COMMA = Regex(""",\s+""")

private val AMPERSAND = Regex("""\s+&\s+""")

private val WITH_PARTNER = Regex("""\s+with\s+""", RegexOption.IGNORE_CASE)

private val PROGRAMME_WITH = Regex("""\smit\s""")
