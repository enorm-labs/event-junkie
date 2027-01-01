package de.norm.events.scraper.madameclaude

import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.artistProfileLinks
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.slug.SlugGenerator
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * [artists] with the profiles the description [html] prints under each act's heading (#5564):
 *
 * ```html
 * <h3>SAM THERAPY</h3> … bio … <a href="https://samtherapy.bandcamp.com">https://samtherapy.bandcamp.com</a>
 * ```
 *
 * Only a link on a line of its own counts. A link inside a sentence can be another band of the act, or the night's host
 * (`Follow us: …`). A night with one act and no heading for it gives that act every such link.
 */
internal fun withProfileLinks(
    artists: List<ScrapedArtist>,
    html: String?
): List<ScrapedArtist> {
    if (html.isNullOrBlank() || artists.isEmpty()) return artists
    val sections = linkSections(html)
    val keys = artists.map { actKey(it.name) }
    val headed = sections.any { it.heading in keys }
    return artists.mapIndexed { index, act ->
        val own =
            when {
                headed -> sections.filter { it.heading == keys[index] }
                artists.size == 1 -> sections
                else -> emptyList()
            }
        act.copy(links = artistProfileLinks(own.flatMap { it.urls }))
    }
}

/** The links between one heading and the next. [heading] is the [actKey] of its text, null before the first one. */
private data class LinkSection(
    val heading: String?,
    val urls: List<String>
)

private fun linkSections(html: String): List<LinkSection> {
    val body = Jsoup.parseBodyFragment(html).body()
    val urls = mutableListOf<String>()
    body.select("a[href]").filterNot { VENUE_ACCOUNT.containsMatchIn(it.attr("href")) }.forEach { link ->
        link.text("$LINK_MARK${urls.size}$LINK_MARK")
        urls += link.attr("href")
    }
    body.select("h1, h2, h3, h4, h5, h6").filter { it.text().isNotBlank() }.forEach { it.markAsHeading() }
    body.select("p, div, li").forEach { it.appendText("\n") }

    val sections = mutableListOf(LinkSection(heading = null, urls = emptyList()))
    for (line in body.wholeText().lines().map { it.trim() }) {
        if (line.startsWith(HEADING_MARK)) {
            sections += LinkSection(actKey(line.removePrefix(HEADING_MARK)), emptyList())
        } else if (LINK_LINE.matches(line)) {
            val found = LINK_REFERENCE.findAll(line).map { urls[it.groupValues[1].toInt()] }
            sections[sections.lastIndex] = sections.last().let { it.copy(urls = it.urls + found) }
        }
    }
    return sections
}

private fun Element.markAsHeading() {
    text("\n$HEADING_MARK${text()}\n")
}

/** One spelling of an act's name for its title and its heading: `DJ OBERST PANIZZA` and `OBERST PANIZZA (DJ-SET)`. */
private fun actKey(name: String): String = SlugGenerator.slugify(stripArtistSuffix(name.trim())).removePrefix("dj-")

private const val LINK_MARK = '\u0001'
private const val HEADING_MARK = "\u0002"
private val LINK_REFERENCE = Regex("$LINK_MARK(\\d+)$LINK_MARK")

/** A line that holds links and nothing else but space and separators. */
private val LINK_LINE = Regex("""(?:[\s\u00A0|/,·•-]*$LINK_MARK\d+$LINK_MARK[\s\u00A0|/,·•-]*)+""")

/** The venue's own accounts, which a description may print too. */
private val VENUE_ACCOUNT = Regex("""madame[._-]?claude""", RegexOption.IGNORE_CASE)
