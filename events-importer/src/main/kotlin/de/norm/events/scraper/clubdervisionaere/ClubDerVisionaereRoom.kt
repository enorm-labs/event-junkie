package de.norm.events.scraper.clubdervisionaere

import de.norm.events.scraper.EventSource

/**
 * The three rooms sharing the one Club der Visionäre listing page.
 *
 * The page (`clubdervisionaere.com/programm/`, mirrored byte-identically at
 * `hoppetosse.berlin/program/`) interleaves all three rooms' nights chronologically. The
 * **only** room marker is the colour class on the title paragraph — no per-room page,
 * category or data attribute, and the WordPress REST API exposes no room either. So each room
 * is its own import source with its own venue and `sourceId` prefix, all served by
 * [ClubDerVisionaereProgrammePageScraper] filtering on [titleClass].
 */
enum class ClubDerVisionaereRoom(
    /** The CSS class the theme puts on a title paragraph belonging to this room. */
    val titleClass: String,
    /** The import source this room's events are attributed to. */
    val eventSource: EventSource,
    /** The room's default genre where it programmes one sound, since the venue names none; null where it varies. */
    val genre: String?,
    /** The titles [genre] applies to, where the room also hosts other nights; null for every title. */
    private val genreTitle: Regex? = null
) {
    /** The open-air club on the Flutgraben — the summer programme. */
    CLUB("cdvRed", EventSource.CLUB_DER_VISIONAERE, "Techno, House"),

    /**
     * The indoor concert space next door. Its residency is jazz, but it also hosts DJ nights such as a New Year's Day
     * afterhour (event 20722), so only a jazz or Earkestra title takes the genre.
     */
    SONNENRAUM("sonnenraumYellow", EventSource.SONNENRAUM, "Jazz", Regex("""\b(?:earkestra|jazz)\b""", RegexOption.IGNORE_CASE)),

    /** The moored salon boat — the winter location. */
    MS_HOPPETOSSE("hoppetosseYellow", EventSource.MS_HOPPETOSSE, "Techno, House");

    /** The genre of a night titled [title]: the room's default, where the title is one it applies to. */
    fun genreFor(title: String): String? = genre?.takeIf { genreTitle?.containsMatchIn(title) ?: true }
}
