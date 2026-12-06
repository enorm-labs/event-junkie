package de.norm.events.scraper

import de.norm.events.common.DescriptionMarkup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.util.IdentityHashMap

/**
 * Writes this element's headings and emphasis as [DescriptionMarkup] text nodes, in place, so [descriptionText] keeps
 * them (#5857). Runs on [descriptionText]'s own copy, before the breaks are marked.
 *
 * An element is skipped, and its words stay plain, when the markers could not be read back: a heading that holds a break
 * or a block, an emphasis that holds a block, a blank one, an emphasis inside a word (`foo<b>bar</b>`), and one whose text
 * starts or ends with its own marker character. An emphasis splits at each break first, and each line follows these rules
 * on its own. Emphasis inside a heading is dropped, because the heading is already bold.
 */
internal fun Element.writeMarkup() {
    selectWithSelf(HEADINGS).filter { it.isMarkable() }.forEach { heading ->
        heading.select(EMPHASIS).forEach { it.unwrap() }
        heading.trimEdges()?.let { (first, _) -> heading.childHolding(first).before(TextNode(DescriptionMarkup.HEADING)) }
    }
    val closers = IdentityHashMap<Node, String>()
    select(":scope :is($EMPHASIS)").forEach { it.splitAtBreaks() }
    select(":scope :is($EMPHASIS)").forEach { element ->
        val marker = if (element.normalName() in BOLD_TAGS) DescriptionMarkup.BOLD else DescriptionMarkup.ITALIC
        if (element.isInsideSame(marker) || !element.isMarkable() || !element.isAtWordEdge(this)) return@forEach
        val (first, last) = element.trimEdges() ?: return@forEach
        val content = element.text()
        if (content.startsWith(marker.first()) || content.endsWith(marker.last())) return@forEach
        // `<a><b>Matti Klein</b></a><b>.</b>` is one span, not `**Matti Klein****.**`, which reads back with the stars in it (#6023).
        val joined = element.wordBefore(this)?.takeIf { closers[it] == marker }
        if (joined != null) joined.remove() else element.childHolding(first).before(TextNode(marker))
        val closer = TextNode(marker)
        element.childHolding(last).after(closer)
        closers[closer] = marker
    }
}

/**
 * The last non-empty node right before this element inside [root] and its line, at any depth: where a marker written
 * before it would touch. `null` at the start of a line, so a span never joins across a break or a block.
 */
private fun Element.wordBefore(root: Element): Node? {
    var node: Node = this
    while (true) {
        var previous = node.previousSibling()
        while (previous == null) {
            node = node.parent()?.takeUnless { it === root || (it as? Element)?.isLineEnd() == true } ?: return null
            previous = node.previousSibling()
        }
        var leaf: Node = previous
        while (leaf is Element && !leaf.isLineEnd()) leaf = leaf.lastChild() ?: break
        if (leaf is Element && leaf.isLineEnd()) return null
        if (leaf !is TextNode || leaf.wholeText.isNotEmpty()) return leaf
        node = leaf
    }
}

/**
 * Splits this emphasis at each `<br>` inside it, at any depth, into one copy per line: `<b>one<br>two</b>` becomes
 * `<b>one</b><br><b>two</b>`, because a marker pair must not span a line (#6073). A blank copy is unwrapped, so a break
 * at an edge ends up outside, as Admiralspalast's `<b>Live!<br></b>` (#6065), and `<br><br>` stays a paragraph break.
 * An emphasis that holds a block stays whole.
 */
private fun Element.splitAtBreaks() {
    if (select(":scope :is($BLOCKS)").isNotEmpty()) return
    val outside = parent() ?: return
    select("br").forEach { br ->
        while (true) {
            val holder = br.parent()?.takeUnless { it === outside } ?: break
            val rest = holder.shallowClone()
            generateSequence(br.nextSibling(), Node::nextSibling).toList().forEach { rest.appendChild(it) }
            holder.after(rest)
            holder.after(br)
            listOf(holder, rest).filter { it.wholeText().isBlank() }.forEach { it.unwrap() }
        }
    }
}

private fun Element.isLineEnd(): Boolean = normalName() == "br" || normalName() in BLOCK_TAGS

private fun Element.isMarkable(): Boolean = text().isNotBlank() && select(":scope :is(br, $BLOCKS)").isEmpty()

/** Whether an ancestor already writes [marker], so `<b><strong>x</strong></b>` gives one pair, not `****x****`. */
private fun Element.isInsideSame(marker: String): Boolean =
    parents().any { parent ->
        parent.normalName() in HEADING_TAGS ||
            (parent.normalName() in EMPHASIS_TAGS && (parent.normalName() in BOLD_TAGS) == (marker == DescriptionMarkup.BOLD))
    }

/** Whether a letter or digit touches neither side. Whitespace at the element's own edge counts as a gap, as in `with<b> Name </b>`. */
private fun Element.isAtWordEdge(root: Element): Boolean {
    val own = wholeText()
    val before = charBeside(root, forward = false).takeUnless { own.first().isWhitespace() }
    val after = charBeside(root, forward = true).takeUnless { own.last().isWhitespace() }
    return listOfNotNull(before, after).none { it.isLetterOrDigit() }
}

/**
 * The character that touches this element on one side inside [root] and its line, past empty elements and across a closing
 * or opening parent: `<span><b>Echtzeit-</b></span><b>Ko</b>` and `<b>Otoo</b><b><span></span></b>ist` touch a letter (#6023).
 */
private fun Element.charBeside(
    root: Element,
    forward: Boolean
): Char? {
    var node: Node = this
    while (true) {
        var next = if (forward) node.nextSibling() else node.previousSibling()
        while (next == null) {
            node = node.parent()?.takeUnless { it === root || (it as? Element)?.isLineEnd() == true } ?: return null
            next = if (forward) node.nextSibling() else node.previousSibling()
        }
        if (next is Element && next.isLineEnd()) return null
        val text = textOf(next)
        if (text.isNotEmpty()) return if (forward) text.first() else text.last()
        node = next
    }
}

/** The child of this element that is or holds [node]: a marker beside it stays outside a nested emphasis, and after a leading image. */
private fun Element.childHolding(node: Node): Node = generateSequence(node) { it.parent() }.first { it.parent() === this }

private fun textOf(node: Node): String =
    when (node) {
        is TextNode -> node.wholeText
        is Element -> node.wholeText()
        else -> ""
    }

/**
 * Moves the whitespace at either edge of this element outside it, so `<b> Name </b>` reads ` **Name** `. A blank
 * text node at the edge counts too, as in `<b><a>Name</a> </b>`. Returns the first and the last text node with words, which
 * the markers go beside: an image before the text writes a space of its own, so `<b><img>Name</b>` would read `** Name**`.
 */
private fun Element.trimEdges(): Pair<TextNode, TextNode>? {
    val texts = buildList { traverse { node, _ -> if (node is TextNode) add(node) } }
    val first = texts.firstOrNull { it.wholeText.isNotBlank() } ?: return null
    val last = texts.last { it.wholeText.isNotBlank() }
    val own = wholeText()
    texts.takeWhile { it !== first }.forEach { it.text("") }
    texts.takeLastWhile { it !== last }.forEach { it.text("") }
    if (own.first().isWhitespace()) before(TextNode(" "))
    if (own.last().isWhitespace()) after(TextNode(" "))
    first.text(first.wholeText.trimStart())
    last.text(last.wholeText.trimEnd())
    return first to last
}

private val HEADING_TAGS = setOf("h2", "h3", "h4", "h5")
private val BOLD_TAGS = setOf("strong", "b")
private val EMPHASIS_TAGS = BOLD_TAGS + setOf("em", "i")
private val HEADINGS = HEADING_TAGS.joinToString(", ")
private val EMPHASIS = EMPHASIS_TAGS.joinToString(", ")

/** The elements that end a line or a paragraph in [descriptionText]: an emphasis or heading that holds one is not marked. */
private const val BLOCKS = "p, div, li, tr, h1, h2, h3, h4, h5, h6, blockquote, section, article, ul, ol, table"
private val BLOCK_TAGS = BLOCKS.split(", ").toSet()
