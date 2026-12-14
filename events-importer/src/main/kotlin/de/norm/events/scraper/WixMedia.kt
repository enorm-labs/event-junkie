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

private const val WIX_FIT = "w_1600,h_1600,q_90"
