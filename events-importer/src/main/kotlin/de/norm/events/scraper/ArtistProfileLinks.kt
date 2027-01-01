package de.norm.events.scraper

import de.norm.events.common.ArtistLinkKind
import java.net.URI

/**
 * The profile links among [urls], one per kind, in one spelling each (#5564). Two different profiles of one kind give
 * none of that kind: they belong to an act's members, or to somebody else.
 */
internal fun artistProfileLinks(urls: List<String>): Map<ArtistLinkKind, String> =
    urls
        .mapNotNull(::artistProfileLink)
        .distinct()
        .groupBy({ it.first }, { it.second })
        .filterValues { it.size == 1 }
        .mapValues { (_, links) -> links.single() }

/**
 * The kind and the normal form of [url] when it is a profile on a site an artist row has a column for, else null. A post, a
 * track, an album and a short link are no profile. The query goes, because it only tracks (`?fbclid=…`).
 */
fun artistProfileLink(url: String): Pair<ArtistLinkKind, String>? {
    val uri = runCatching { URI(url.trim()) }.getOrNull()?.takeIf { it.scheme?.lowercase() in WEB_SCHEMES } ?: return null
    val host = (uri.host ?: return null).lowercase().removePrefix("www.").removePrefix("m.")
    val path =
        uri.path
            .orEmpty()
            .split('/')
            .filter { it.isNotBlank() }
    return when (host) {
        "instagram.com" -> path.onlyHandle(INSTAGRAM_PAGES)?.let { ArtistLinkKind.INSTAGRAM to "https://www.instagram.com/$it/" }
        "soundcloud.com" -> path.onlyHandle(SOUNDCLOUD_PAGES)?.let { ArtistLinkKind.SOUNDCLOUD to "https://soundcloud.com/$it" }
        "open.spotify.com" -> path.idAfter("artist")?.let { ArtistLinkKind.SPOTIFY to "https://open.spotify.com/artist/$it" }
        "ra.co", "residentadvisor.net" -> path.idAfter("dj")?.let { ArtistLinkKind.RESIDENT_ADVISOR to "https://ra.co/dj/$it" }
        else -> bandcampProfile(host, path)?.let { ArtistLinkKind.BANDCAMP to it }
    }
}

private fun bandcampProfile(
    host: String,
    path: List<String>
): String? = "https://$host/".takeIf { BANDCAMP_HOST.matches(host) && (path.isEmpty() || path == listOf("music")) }

private fun List<String>.onlyHandle(pages: Set<String>): String? = singleOrNull()?.lowercase()?.takeIf { it !in pages }

/** The last segment when [section] stands right before it: `/artist/<id>`, and `/intl-de/artist/<id>`. */
private fun List<String>.idAfter(section: String): String? = if (size >= 2 && this[size - 2] == section) last() else null

private val WEB_SCHEMES = setOf("http", "https")

/** Sections of each site that stand where a profile's handle does. */
private val INSTAGRAM_PAGES = setOf("p", "reel", "reels", "explore", "stories", "tv", "accounts")
private val SOUNDCLOUD_PAGES = setOf("discover", "search", "stream", "you", "upload")

/** An act's own subdomain. `daily.bandcamp.com` is the site's magazine. */
private val BANDCAMP_HOST = Regex("""(?!daily\.)[a-z0-9-]+\.bandcamp\.com""")
