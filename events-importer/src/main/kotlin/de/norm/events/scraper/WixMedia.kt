package de.norm.events.scraper

/**
 * A bare Wix media original (`https://static.wixstatic.com/media/<file>`) as a copy Wix resizes to fit 1600 × 1600 pixels.
 * A `/v1/` transform wider or higher than that becomes the same copy, because Wix Events names a poster's full size in its
 * JSON-LD (#7866). A smaller transform can be a crop the venue chose, so it stays, as does every other URL.
 *
 * A venue can upload a print file: Colosseum's 7518 × 5170 poster is 23 MB, and the image fetch refuses a file over its
 * `maxBytes` before it reads a byte (#6045). The resized copy of that poster is 0.3 MB. Wix does not enlarge a smaller
 * original, so a small poster keeps its size in pixels.
 */
internal fun wixFitImage(url: String): String {
    val file = WIX_ORIGINAL.matchEntire(url)?.groupValues?.get(1) ?: oversizedWixFile(url) ?: return url
    return "https://static.wixstatic.com/media/$file/v1/fit/w_$WIX_MAX_PIXELS,h_$WIX_MAX_PIXELS,q_90/$file"
}

private fun oversizedWixFile(url: String): String? {
    val (file, parameters) = WIX_TRANSFORMED.matchEntire(url)?.destructured ?: return null
    return file.takeIf { WIX_SIDE.findAll(parameters).any { side -> side.groupValues[1].toInt() > WIX_MAX_PIXELS } }
}

/**
 * A Wix media reference (`wix:image://v1/<file>/<title>#…`) as its static URL, resized by [wixFitImage]. A record that
 * holds a plain `https` URL keeps it, resized when it is a bare Wix original. A CMS collection stores its images this way.
 */
internal fun wixImageUrl(reference: String): String? =
    when {
        reference.startsWith("https://") -> reference
        else -> WIX_IMAGE.find(reference)?.let { "https://static.wixstatic.com/media/${it.groupValues[1]}" }
    }?.let(::wixFitImage)

private val WIX_IMAGE = Regex("""^wix:image://v1/([^/#]+)""")

/** One path segment after `/media/`: the original file, with no transform behind it. */
private val WIX_ORIGINAL = Regex("""https://static\.wixstatic\.com/media/([^/?#]+)""")

/** The file and the parameters of a URL with one transform step. A chained crop has more segments and does not match. */
private val WIX_TRANSFORMED = Regex("""https://static\.wixstatic\.com/media/([^/?#]+)/v1/[^/?#]+/([^/?#]+)/[^/?#]+""")

/** The `w_` or `h_` parameter. Nine digits at most, so a longer number still fits an `Int`. */
private val WIX_SIDE = Regex("""(?:^|,)[wh]_(\d{1,9})""")

private const val WIX_MAX_PIXELS = 1600
