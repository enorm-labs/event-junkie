package de.norm.events.scraper

/**
 * A bare Wix media original (`https://static.wixstatic.com/media/<file>`) as a copy Wix resizes to fit 1600 × 1600 pixels.
 * Every other URL stays as it is, a Wix URL that already names a `/v1/` transform included.
 *
 * A venue can upload a print file: Colosseum's 7518 × 5170 poster is 23 MB, and the image fetch refuses a file over its
 * `maxBytes` before it reads a byte (#6045). The resized copy of that poster is 0.3 MB. Wix does not enlarge a smaller
 * original, so a small poster keeps its size in pixels.
 */
internal fun wixFitImage(url: String): String {
    val file = WIX_ORIGINAL.matchEntire(url)?.groupValues?.get(1) ?: return url
    return "$url/v1/fit/$WIX_FIT/$file"
}

/** One path segment after `/media/`: the original file, with no transform behind it. */
private val WIX_ORIGINAL = Regex("""https://static\.wixstatic\.com/media/([^/?#]+)""")

private const val WIX_FIT = "w_1600,h_1600,q_90"
