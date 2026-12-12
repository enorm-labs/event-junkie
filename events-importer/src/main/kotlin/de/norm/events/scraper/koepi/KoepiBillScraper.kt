package de.norm.events.scraper.koepi

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.radar.RadarGroupImporter.Lineup
import de.norm.events.scraper.splitSegmentOnConjunctions

/**
 * KØPI's bill, read from a radar description. The titles are generic ("Konzert im K (F)"), and the
 * description names the acts in one of two shapes.
 *
 * **Quoted acts**, the usual shape: each act is a quoted name followed by its genre and home in brackets,
 * `"HOSTIUM" (Trash Punk / HC, Bogotá, Colombia) - "FUNERAL DAMAGE" (Crust, Berlin)`. The bracket is what
 * makes a quote an act. A quoted line without one is the night's name or a slogan (`"B-day Bash - …"`,
 * `"OUR ROOTS ARE STRONGER …"`). The first part of the bracket is the genre, and the rest, where present,
 * the act's home town. A DJ slot names its act in the bracket: `"PUNK DJs" (BALADA GANGSTER)` bills
 * Balada Gangster as a DJ, with no genre.
 *
 * **Labelled lists**, read only when the quoted shape bills no act (#6418):
 * `Live music: The Gutter, Gio - Djs: Lithium, Dj Diosa - Performers: Noélie`. See [labelledBill].
 */
internal fun parseKoepiBill(description: String?): Lineup {
    if (description == null) return Lineup()
    return quotedBill(description).takeIf { it.artists.isNotEmpty() } ?: labelledBill(description)
}

/** The quoted shape of [parseKoepiBill]: each [BILLED_ACT], with the genre from its bracket. */
private fun quotedBill(description: String): Lineup {
    val billed = BILLED_ACT.findAll(description).map { it.groupValues[1].trim() to it.groupValues[2].trim() }.toList()
    val artists = mutableListOf<ScrapedArtist>()
    val genres = mutableListOf<String>()
    billed.forEach { (quoted, bracket) ->
        if (DJ_SLOT.matches(quoted)) {
            bracket.takeIf { it.isNotBlank() && !isNonArtistName(it) }?.let { artists += ScrapedArtist(name = it, role = ArtistRole.DJ) }
        } else if (!isNonArtistName(quoted)) {
            artists += ScrapedArtist(name = quoted, role = if (artists.none { it.role == ArtistRole.HEADLINER }) ArtistRole.HEADLINER else ArtistRole.SUPPORT)
            bracket
                .substringBefore(',')
                .blankToNull()
                ?.let { genres += it }
        }
    }
    return Lineup(
        artists = artists.distinctBy { it.name.lowercase() },
        genre = genres.distinct().joinToString(", ").takeIf { it.isNotBlank() }
    )
}

/** A quoted name, then its bracket, with at most whitespace between: `"Languid" (Raw Hardcore Punk, Canada)`. */
private val BILLED_ACT = Regex(""""([^"\n]{1,80})"\s*\(([^()\n]{1,120})\)""")

/** A quoted DJ slot rather than an act: `PUNK DJs`, `DJs`, `DJ`. */
private val DJ_SLOT = Regex("""(?i)(?:[\p{L} ]+\s)?djs?""")

/**
 * The labelled shape of [parseKoepiBill]. A [BILL_LABEL] opens a list, which ends at the next label, a line end or a
 * [sentence end][LIST_SENTENCE_END]. Commas part the names, and each part is cut at its conjunctions by
 * [splitSegmentOnConjunctions], so `Gio & Vaz` is two acts and `X & The Ys` stays one. A name is kept as printed,
 * `Dj Diosa` included. A live list bills its first act headliner and the rest support, as the quoted shape does, a DJ
 * list bills DJs, and a performer list support acts. The lists carry no genre.
 */
private fun labelledBill(description: String): Lineup {
    val labels = BILL_LABEL.findAll(description).toList()
    val artists = mutableListOf<ScrapedArtist>()
    labels.forEachIndexed { index, label ->
        val end = labels.getOrNull(index + 1)?.range?.first ?: description.length
        val names = listNames(description.substring(label.range.last + 1, end))
        val kind = label.groupValues[1].lowercase()
        names.forEach { name ->
            val role =
                when {
                    kind.startsWith("dj") -> ArtistRole.DJ
                    kind.startsWith("perform") -> ArtistRole.SUPPORT
                    artists.none { it.role == ArtistRole.HEADLINER } -> ArtistRole.HEADLINER
                    else -> ArtistRole.SUPPORT
                }
            artists += ScrapedArtist(name = name, role = role)
        }
    }
    return Lineup(artists = artists.distinctBy { it.name.lowercase() })
}

/** The names of one labelled list: [list] up to its line or sentence end, parted at commas and conjunctions. */
private fun listNames(list: String): List<String> =
    list
        .substringBefore('\n')
        .let { line -> LIST_SENTENCE_END.find(line)?.let { line.substring(0, it.range.first + 1) } ?: line }
        .trim()
        .trimEnd('-', '–', '|', ' ')
        .split(',')
        .flatMap { splitSegmentOnConjunctions(it.trim()) }
        .map { it.trim().trimEnd('.') }
        .filter { it.isNotBlank() && !isNonArtistName(it) }

/**
 * A list label and its colon, at the start of a line or after a separator: `Live music:`, `- Djs:`, `Performers:`.
 * The separator keeps prose such as `we play live: …` and a compound such as `Punk-Live:` from opening a list.
 */
private val BILL_LABEL =
    Regex(
        """(?:^\s*|\s[-–|•·]\s*|[;.]\s+)(live music|live|bands|concerts?|djs?|performers|performances?)\s*:""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
    )

/**
 * The full stop that ends a sentence after a list: three letters before it, so `Dr. Motte` keeps its stop, and a space
 * and a capital after it. The stop itself stays with the list, and [listNames] trims it.
 */
private val LIST_SENTENCE_END = Regex("""(?<=\p{L}{3})\.\s+(?=\p{Lu})""")
