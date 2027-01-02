package de.norm.events.scraper

import de.norm.events.event.ArtistRole

/** Two or three capitalised words, shouted ones included: `Jonas Imam`, `ALFONSO RITUERTO`. */
private const val TROUPE_NAME = """\p{Lu}[\p{L}'’-]*(?:\s\p{Lu}[\p{L}'’-]*){1,2}"""

/** Three names or more, as prose lists them: `A, B und C`. */
private const val TROUPE_LIST = """($TROUPE_NAME(?:,\s$TROUPE_NAME)+\s(?:und|&)\s$TROUPE_NAME)"""

private val TROUPE =
    listOf(
        Regex("""\b(?:Comedians|Magier|Zauberer|Kabarettisten)\s\(?$TROUPE_LIST"""),
        Regex("""$TROUPE_LIST\ssind\sdas\sKernteam\b""")
    )

private val TROUPE_SEPARATOR = Regex(""",\s|\s(?:und|&)\s""")

/**
 * The cast of a show whose title names nobody, where the text lists three performers or more beside what they are:
 * `die Comedians Jonas Imam, Falk Pyrczek und Ivan Thieme` (event 22815), `Die VIER Magier (MORITZ MUELLER, …` (event 22822),
 * `Lennart Hamann, … und Hinnerk Köhn sind das Kernteam` (event 22814). A list without such a word bills nobody, because
 * prose lists former casts and role models too.
 */
fun troupeNamedIn(description: String?): List<ScrapedArtist> =
    description
        ?.let { text -> TROUPE.firstNotNullOfOrNull { it.find(text) } }
        ?.groupValues
        ?.get(1)
        ?.split(TROUPE_SEPARATOR)
        .orEmpty()
        .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
