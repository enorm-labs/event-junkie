package de.norm.events.scraper.schokoladen

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.isNonArtistName

/**
 * The DJs of a description's `DJs:` block, one name a line, each followed by its `(genre)` line (event 11908):
 *
 * ```text
 * DJs:
 * Future Sailor
 * (northern soul, girl groups, C86 and rock'n'roll)
 * ```
 *
 * The block is read only in that shape, so a blurb that mentions DJs bills nobody. It ends at the first name without a note.
 * A blank line inside the block is skipped. The names keep the description's spelling and any `&` inside a name.
 */
internal fun descriptionDjs(description: String?): List<ScrapedArtist> {
    val lines =
        description
            .orEmpty()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    val label = lines.indexOfFirst { DJS_BLOCK_LABEL.matches(it) }
    if (label < 0) return emptyList()
    return lines
        .drop(label + 1)
        .chunked(2)
        .takeWhile { it.size == 2 && !DJS_BLOCK_NOTE.matches(it[0]) && DJS_BLOCK_NOTE.matches(it[1]) }
        .map { it[0].replace(DJ_LABEL, "").trim() }
        .filterNot { it.isBlank() || isNonArtistName(it) || it.split(WHITESPACE).size > MAX_DJ_NAME_WORDS }
        .distinct()
        .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
}

/** The label line that opens a description's DJ block: `DJs:`, `DJ:`, `DJ's:`. */
private val DJS_BLOCK_LABEL = Regex("""djs?'?s?\s*:""", RegexOption.IGNORE_CASE)

/** A line that is one `(genre)` note: `(post punk, indie, 60s beat, garage und soul)`. */
private val DJS_BLOCK_NOTE = Regex("""\([^()]*\)""")
