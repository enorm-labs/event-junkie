package de.norm.events.scraper.abstand

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.radar.RadarGroupImporter.Lineup
import de.norm.events.scraper.splitSupportActs

/**
 * Abstand's bill, read from a radar description. Each band is a name with a bracket after it, in a list after
 * `mit`, one per `- ` line, alone on its line, or in a list that is the whole line: `Konzert mit Accion Mutante (Crust legends
 * Stuttgart), Necromorph (…) und Iron Kindl Pest (…)`, `Riot Chaos (Anarchopunk aus Tschechien)`, `The Erections (japan), Reality
 * Kills (bln)`. **The bracket is what makes a name a band**: prose of any other
 * shape bills no one. The bracket mixes genre and home town, so no genre is read. A `mit DJs A, B und C` list bills the DJs.
 */
internal fun parseAbstandBill(description: String?): Lineup {
    // radar's editor puts a non-breaking space after `mit`, which `\s` does not match.
    val text = description?.replace('\u00A0', ' ') ?: return Lineup()
    val bands =
        ACT_LIST
            .findAll(text)
            .flatMap { list -> BRACKETED_NAME.findAll(list.groupValues[1]).map { it.groupValues[1].replace(LIST_JOINER, "").trim() } }
            .plus(bandsAloneOnALine(text))
            .filterNot { it.isBlank() || isNonArtistName(it) }
            .distinctBy { it.lowercase() }
            .toList()
    val djs = DJ_LIST.findAll(text).flatMap { splitSupportActs(it.groupValues[1]) }.filterNot(::isNonArtistName)
    val artists =
        bands.mapIndexed { index, name -> ScrapedArtist(name = name, role = if (index == 0) ArtistRole.HEADLINER else ArtistRole.SUPPORT) } +
            djs.map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
    return Lineup(artists = artists.distinctBy { it.name.lowercase() })
}

private fun bandsAloneOnALine(text: String): Sequence<String> {
    val single = BAND_LINE.findAll(text).map { it.range.first to listOf(it.groupValues[1]) }
    val lists = BAND_LIST_LINE.findAll(text).map { line -> line.range.first to BRACKETED_NAME.findAll(line.value).map { it.groupValues[1] }.toList() }
    return (single + lists)
        .sortedBy { it.first }
        .map { (_, names) -> names.map { it.replace(LIST_JOINER, "").trim() } }
        // One name that reads as a sentence makes the whole line prose.
        .filter { names -> names.all { it.split(' ').size <= MAX_BAND_LINE_WORDS && !MIT.containsMatchIn(it) } }
        .flatten()
}

/** A run of `<name> (<bracket>)` items after `mit` or a `- ` line start, joined by `,`, `/` or `und`. */
private val ACT_LIST =
    Regex("""(?:\bmit|^\s*-)\s+((?:[^,()/\n]+?\s*\([^()\n]*\)\s*(?:,|/|\bund\b)?\s*)+)""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

/** One `<name> (<bracket>)` item of an [ACT_LIST]. */
private val BRACKETED_NAME = Regex("""([^,()/\n]+?)\s*\([^()\n]*\)""")

/**
 * A line that is one `<name> (<bracket>)`, as in event 15119. The bracket may hold one more bracket and lose its own
 * closing one: `Veto (Punkrock aus Werder (Havel)`.
 */
private val BAND_LINE =
    Regex("""^\s*([^()\n]+?)\s*\([^()\n]*(?:\([^()\n]*\)[^()\n]*)?\)?\s*$""", RegexOption.MULTILINE)

/** A line that is only a list of two or more [BRACKETED_NAME] items joined by `,`, `/` or `und`, as in event 17419. */
private val BAND_LIST_LINE =
    Regex(
        """^\s*[^,()/\n]+?\s*\([^()\n]*\)(?:\s*(?:,|/|\bund\b)\s*[^,()/\n]+?\s*\([^()\n]*\))+\s*$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
    )

/** A `mit` before the bracket makes the line an [ACT_LIST], which bills its bands already. */
private val MIT = Regex("""\bmit\b""", RegexOption.IGNORE_CASE)

/** More words than this before the bracket of a [BAND_LINE] are a sentence, not a band. */
private const val MAX_BAND_LINE_WORDS = 4

/** The `und` that joins the last item of a list, or the dash of a `- ` line, left in front of a name. */
private val LIST_JOINER = Regex("""^\s*(?:und\s+|-\s*)""", RegexOption.IGNORE_CASE)

/** `mit DJs A, B und C`, up to the end of the sentence. */
private val DJ_LIST = Regex("""\bmit\s+DJs?\s+([^.!?\n]+)""", RegexOption.IGNORE_CASE)
