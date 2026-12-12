@file:Suppress("TooManyFunctions") // Small single-purpose readers and URL helpers that every scraper shares.

package de.norm.events.scraper

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.net.URI

/**
 * The first element matching [cssQuery]: this element itself, or else its first descendant.
 *
 * jsoup's legacy query mode includes the element a query runs on. Its web mode, the default from
 * jsoup 1.25.1, matches descendants only (#4871). This keeps the legacy result in both modes.
 */
fun Element.selectFirstOrSelf(cssQuery: String): Element? = if (`is`(cssQuery)) this else selectFirst(":scope :is($cssQuery)")

/** Every element matching [cssQuery]: this element itself first, then its descendants, in both query modes (#4871). */
fun Element.selectWithSelf(cssQuery: String): List<Element> = listOfNotNull(takeIf { it.`is`(cssQuery) }) + select(":scope :is($cssQuery)")

/**
 * [selectWithSelf] over each element, without duplicates. This is what `Elements.select` returns in
 * the legacy query mode. The web mode drops the listed elements themselves (#4871).
 */
fun List<Element>.selectWithSelf(cssQuery: String): List<Element> = flatMap { it.selectWithSelf(cssQuery) }.distinct()

/** This element and every element below it, in document order: legacy `select("*")`, without a query (#4871). */
fun Element.selfAndDescendants(): List<Element> = buildList { traverse { node, _ -> if (node is Element) add(node) } }

/**
 * Extracts trimmed text content from the first child element matching [cssQuery].
 *
 * Returns `null` if no element matches or the text is blank.
 */
fun Element.textAt(cssQuery: String): String? =
    selectFirst(cssQuery)
        ?.text()
        ?.blankToNull()

/**
 * Extracts an attribute value from the first child element matching [cssQuery].
 *
 * Returns `null` if no element matches or the attribute value is blank.
 */
fun Element.attrAt(
    cssQuery: String,
    attributeKey: String
): String? =
    selectFirst(cssQuery)
        ?.attr(attributeKey)
        ?.takeIf { it.isNotBlank() }

/**
 * Extracts an absolute image URL from the `src` attribute of the first
 * `<img>` element matching [cssQuery].
 *
 * Returns `null` if no element matches, the `src` is blank, or the URL
 * is not absolute (does not start with `http`). This filters out
 * placeholder values like empty strings or relative paths.
 */
fun Element.imgSrcAt(cssQuery: String): String? =
    attrAt(cssQuery, "src")
        ?.takeIf { it.startsWith("http") }

/**
 * The absolute image URL in the `data-src` of the first element matching [cssQuery], or `null` as for [imgSrcAt].
 * A lazy-loading theme keeps a placeholder in `src` and the real URL here.
 */
fun Element.lazyImgSrcAt(cssQuery: String): String? =
    attrAt(cssQuery, "data-src")
        ?.takeIf { it.startsWith("http") }

/**
 * Extracts an absolute URL from the `href` attribute of the first
 * anchor element matching [cssQuery].
 *
 * Returns `null` if no element matches, the `href` is blank, or the URL
 * is not absolute (does not start with `http`).
 */
fun Element.hrefAt(cssQuery: String): String? =
    attrAt(cssQuery, "href")
        ?.takeIf { it.startsWith("http") }

/**
 * Reads the value cell of the `.details table` row whose label cell is `"<label>:"`.
 *
 * Quasimodo and Wuhlheide run one template, which files every scalar field in that
 * table. Returns `null` when the row is absent, which is normal: a night omits the
 * rows it has no value for.
 */
fun Element.detailTableCell(label: String): String? =
    select(".details table tr")
        .firstOrNull { it.textAt("td").equals("$label:", ignoreCase = true) }
        ?.select("td")
        ?.getOrNull(1)
        ?.text()
        ?.blankToNull()

/**
 * Resolves the `href` of every element matching [cssQuery] against [baseUrl], dropping
 * blanks and duplicates.
 *
 * Used by the entry pages that link a month page per month (ÆDEN, AMT). The hrefs are
 * absolute in the rendered markup, and are resolved so a relative one also works.
 */
fun Element.absoluteLinksAt(
    cssQuery: String,
    baseUrl: String
): List<String> =
    select(cssQuery)
        .map { it.attr("href") }
        .filter { it.isNotBlank() }
        .map { resolveUrl(baseUrl, it) }
        .distinct()

/**
 * Checks whether any child element matching [cssQuery] is visible in the
 * Webflow CMS conditional visibility system and contains the given [text].
 *
 * Webflow CMS uses the `w-condition-invisible` class to hide elements
 * that don't meet a CMS condition. This is commonly used for status flags
 * (e.g. "Sold-Out", "Cancelled") that are always present in the DOM but
 * conditionally shown based on a CMS toggle field.
 */
fun Element.hasVisibleWebflowFlag(
    cssQuery: String,
    text: String
): Boolean =
    select(cssQuery)
        .any { !it.hasClass("w-condition-invisible") && it.text().contains(text, ignoreCase = true) }

/**
 * Splits the text under the first element matching [cssQuery] into its
 * `<br>`-delimited lines, each trimmed, with blank lines dropped.
 *
 * Reading a multi-line subtitle/blurb as discrete lines — rather than the
 * whitespace-flattened `.text()` — lets callers target a specific line (e.g. the
 * "Support:" line) without absorbing the others (e.g. a trailing cancellation
 * note appended on a later line). Only direct-child `<br>` elements break a line;
 * text inside nested inline elements is appended to the current line. Returns an
 * empty list when no element matches.
 */
fun Element.textLinesAt(cssQuery: String): List<String> = selectFirst(cssQuery)?.textLines().orEmpty()

/**
 * Splits this element's own text into its `<br>`-delimited lines, each trimmed, with blank lines
 * dropped.
 *
 * The self-referential counterpart to [textLinesAt], for callers that already hold the element —
 * e.g. after picking one paragraph out of a prose block (ÆDEN's `Lineup:` roster). Only direct-child
 * `<br>` elements break a line; text inside nested inline elements is appended to the current line.
 * With [keepBlankLines] a `<br><br>` run yields an empty line, for a caller that reads the blank as a
 * paragraph break (Astra's subtitle notices).
 */
fun Element.textLines(keepBlankLines: Boolean = false): List<String> {
    val lines = mutableListOf<String>()
    val current = StringBuilder()
    for (node in childNodes()) {
        when {
            node is Element && node.tagName().equals("br", ignoreCase = true) -> {
                lines.add(current.toString())
                current.clear()
            }

            node is TextNode -> {
                current.append(node.wholeText)
            }

            // Not `text()`, which trims: `<span>one </span><span>Navigator</span>` keeps its space (#6054).
            node is Element -> {
                current.append(node.wholeText())
            }
        }
    }
    lines.add(current.toString())
    // A TextNode's text() is jsoup's own whitespace collapse, the one text() applies.
    return lines.map { TextNode(it).text().trim() }.filter { keepBlankLines || it.isNotBlank() }
}

/**
 * This element's text with the source's paragraphs and lines kept. A paragraph ends with a blank line, `\n\n`:
 * a [PARAGRAPH_BLOCKS] element, or a `<br>` right after another one. A line ends with `\n`: a [LINE_BLOCKS]
 * element, or a single `<br>` at any depth. A run of breaks counts as its strongest one. Lines are trimmed, and
 * the text opens and ends with no break; `null` when nothing is left.
 *
 * The shape of a description, which the event page renders line by line, a blank line as a gap. A `div` ends
 * only a line, because page builders wrap single lines in one. [textLines] breaks only at a direct-child `<br>`,
 * and [paragraphText] not inside a paragraph (#4778).
 *
 * A list item's line opens with [LIST_ITEM], so the event page renders the venue's list as one (#6185). It is plain
 * text, not markup: a venue that types its own `- ` stores the same, and an item that opens with a typed bullet gets none.
 *
 * With [keepMarkup], the source's `<h2>`–`<h5>`, bold and italic stay as [de.norm.events.common.DescriptionMarkup]
 * (#5857). Off by default: a scraper opts in, and every other description stays plain text.
 */
fun Element.descriptionText(keepMarkup: Boolean = false): String? {
    val copy = clone()
    if (keepMarkup) copy.writeMarkup()
    copy.select(":scope li").forEach { it.markListItem() }
    val breaks = copy.select("br").associateWith { br -> if (br.previousSibling()?.let(::skipBlankBefore).isBreak()) PARAGRAPH_MARK else LINE_MARK }
    breaks.forEach { (br, mark) -> br.replaceWith(TextNode(mark)) }
    copy.select(":scope :is($PARAGRAPH_BLOCKS)").forEach { it.surroundWith(PARAGRAPH_MARK) }
    copy.select(":scope :is($LINE_BLOCKS)").forEach { it.surroundWith(LINE_MARK) }
    return joinAtBreaks(copy.text())
}

/** [text]'s lines between the break marks, trimmed, each run of marks written as its strongest break. */
private fun joinAtBreaks(text: String): String? {
    val out = StringBuilder()
    var gap: String? = null
    var last = 0
    (BREAK_RUN.findAll(text) + sequenceOf(null)).forEach { run ->
        val line = text.substring(last, run?.range?.first ?: text.length).trim()
        if (line.isNotEmpty()) {
            if (out.isNotEmpty()) out.append(gap)
            out.append(line)
            gap = null
        }
        if (run != null) {
            gap = if (gap == PARAGRAPH_BREAK || PARAGRAPH_MARK in run.value) PARAGRAPH_BREAK else "\n"
            last = run.range.last + 1
        }
    }
    return out.toString().ifEmpty { null }
}

private fun Node?.isBreak(): Boolean = this is Element && tagName().equals("br", ignoreCase = true)

/** The node before [node] that is not blank text, so a `<br> <br>` counts as two breaks in a row. */
private fun skipBlankBefore(node: Node): Node? = if (node is TextNode && node.isBlank) node.previousSibling()?.let(::skipBlankBefore) else node

/** Writes [LIST_ITEM] before this item's first text, unless that text opens with a bullet. A nested item's text is its own. */
internal fun Element.markListItem() {
    val first =
        nodeStream(TextNode::class.java)
            .filter { !it.isBlank && it.parent()?.closest("li") === this }
            .findFirst()
            .orElse(null) ?: return
    if (!TYPED_BULLET.containsMatchIn(first.wholeText)) first.before(TextNode(LIST_ITEM))
}

private fun Element.surroundWith(mark: String) {
    before(TextNode(mark))
    after(TextNode(mark))
}

/** [descriptionText] of an HTML fragment, such as a WordPress `content.rendered` field. */
fun descriptionTextOf(
    html: String,
    keepMarkup: Boolean = false
): String? = Jsoup.parseBodyFragment(html).body().descriptionText(keepMarkup)

/** The elements that end a paragraph in [descriptionText]. */
private const val PARAGRAPH_BLOCKS = "p, h1, h2, h3, h4, h5, h6, blockquote, section, article, ul, ol, table"

/** The elements that end a line in [descriptionText]. */
private const val LINE_BLOCKS = "div, li, tr"

/** What [descriptionText] writes before a list item's line. */
const val LIST_ITEM = "- "

/** A line that already opens with a bullet the venue typed. */
private val TYPED_BULLET = Regex("""^\s*[-–—•·▪*]\s""")

/** Private-use characters, so the whitespace collapsing in `text()` keeps them. */
private const val LINE_MARK = "\uE000"
private const val PARAGRAPH_MARK = "\uE001"
private const val PARAGRAPH_BREAK = "\n\n"

/** A run of break marks, with the blank text between them. */
private val BREAK_RUN = Regex("""[\s\u00A0]*[\uE000\uE001][\s\u00A0\uE000\uE001]*""")

/**
 * These elements' texts, trimmed, blank ones dropped, a blank line between each; `null` when none is left.
 *
 * The shape of a detail page's description: its prose paragraphs, joined, so the event page shows a gap
 * between them (#4778). With [distinct] a paragraph that two layouts both carry (Lido's and Astra's bio and
 * blurb blocks) is kept once.
 */
fun Iterable<Element>.paragraphText(distinct: Boolean = false): String? =
    map { it.text().trim() }
        .filter { it.isNotBlank() }
        .let { if (distinct) it.distinct() else it }
        .joinToString("\n\n")
        .takeIf { it.isNotBlank() }

/**
 * Resolves a potentially relative [href] against the [baseUrl].
 */
fun resolveUrl(
    baseUrl: String,
    href: String
): String {
    if (href.startsWith("http")) return href
    return URI(baseUrl).resolve(href).toString()
}

/**
 * The URL inside a CSS `url(…)` value, with or without quotes, trimmed. Without a [property] the first `url(…)` in [style]
 * answers, whichever declaration carries it — a `background-image`, a `--bg` custom property. With one, only that property's
 * value does, so a `--bg-mobil: url(…)` beside the `background-image` is never read whatever the order. `null` when [style]
 * is absent, carries no such `url(…)`, or its value is no address a caller can resolve against the page: an empty `url()`,
 * a fragment or an unrendered template token (`#_CUSTOMEVENTIMAGETHUMB`, `{{image}}`), or a scheme other than `http(s)`
 * such as `data:` (#6425). A relative path stays, because Orangerie's `url(images/…)` is resolved by its caller.
 */
fun cssUrlValue(
    style: String?,
    property: String? = null
): String? {
    val pattern =
        property?.let { Regex("""${Regex.escape(it)}\s*:\s*${CSS_URL_VALUE.pattern}""", RegexOption.IGNORE_CASE) } ?: CSS_URL_VALUE
    return pattern
        .find(style.orEmpty())
        ?.groupValues
        ?.get(1)
        ?.trim()
        ?.takeIf { it.isNotEmpty() && !it.startsWith("#") && TEMPLATE_MARK !in it && it.hasHttpSchemeOrNone() }
}

private val CSS_URL_VALUE = Regex("""url\(\s*['"]?([^'")]+)['"]?\s*\)""")

/** Characters a template placeholder carries and an address never does unencoded: `{{image}}`, `${thumb}`, `<%= img %>`. */
private val TEMPLATE_MARK = Regex("""[{}<>]""")

private val URL_SCHEME = Regex("""^[a-z][a-z0-9+.-]*:""", RegexOption.IGNORE_CASE)

private fun String.hasHttpSchemeOrNone(): Boolean {
    val scheme = URL_SCHEME.find(this)?.value ?: return true
    return scheme.equals("http:", ignoreCase = true) || scheme.equals("https:", ignoreCase = true)
}

/**
 * Extracts the event slug from a Kulturhäuser-platform detail URL by stripping
 * the path [prefix] (default `/events/`) and any trailing slash.
 *
 * The slug is the stable URL identity even when its embedded date is stale (the
 * platform keeps the original slug when an event is rescheduled), so it is used
 * to build a stable `sourceId`. Shared by Astra and Lido.
 */
fun extractEventSlug(
    url: String,
    prefix: String = "/events/"
): String = URI(url).path.removePrefix(prefix).trimEnd('/')

/**
 * Length of the leading ISO `YYYY-MM-DD` date that some platforms bake into every event slug
 * (Mikropol's and Metropol's Events-Manager `/event/2026-09-05-mucco`, Huxleys' equivalent).
 * Pair with [extractEventSlug] and `parseIsoDate(slug.take(ISO_DATE_LENGTH))` to read the date
 * from the canonical URL rather than the venue's German rendering.
 */
const val ISO_DATE_LENGTH = 10

/** The page's `og:image`, trimmed, or null when it has none or names no absolute `http(s)` URL. */
fun Element.ogImageUrl(): String? = attrAt("meta[property=og:image]", "content")?.trim()?.takeIf { it.startsWith("http") }

/** This WordPress image URL without its size suffix (`-300x200.jpg` becomes `.jpg`): the upload itself, not a thumbnail. */
fun String.withoutThumbnailSize(): String = replace(THUMBNAIL_SIZE_SUFFIX, "")

private val THUMBNAIL_SIZE_SUFFIX = Regex("""-\d+x\d+(?=\.\w+$)""")

/** This text with every run of two or more blank lines cut to one, trimmed. A line of only spaces counts as blank (event 14614). */
fun String.collapseBlankLines(): String = replace(BLANK_LINE_RUN, "\n\n").trim()

private val BLANK_LINE_RUN = Regex("""\n(?:[ \t\u00A0]*\n){2,}""")
