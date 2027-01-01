package de.norm.events.common

/** One link column of an artist row. Here rather than in `artist`, because `scraper` reads links and may not depend on `artist`. */
enum class ArtistLinkKind {
    WEBSITE,
    FACEBOOK,
    INSTAGRAM,
    YOUTUBE,
    BANDCAMP,
    SOUNDCLOUD,
    DISCOGS,
    WIKIDATA,
    RESIDENT_ADVISOR,
    SPOTIFY,
    DEEZER;

    /** The value `artist_link_refusal.kind` stores. */
    val key: String = name.lowercase()

    /** The column of `artist` that holds the link. */
    val column: String = "${key}_url"
}
