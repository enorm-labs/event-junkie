package de.norm.events.scraper.thewall

import de.norm.events.scraper.descriptionText
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure parser for a The Wall Comedy Club event page (`/events/<slug>/`). The listing's JSON-LD gives the
 * description as one run of text; the page renders the same text from Markdown, a `<p>` per paragraph, so
 * this reads it with its paragraphs (#4778). `null` when the page has no such block.
 *
 * A show that names its comedians lists them under a `<p><strong>COMEDIANS</strong></p>` heading, one name per
 * paragraph, up to an empty `<p><br></p>` (events 16537, 16538). Most shows name none.
 */
class TheWallEventPageScraper {
    fun page(document: Document): TheWallEventPage? =
        document.selectFirst(DESCRIPTION)?.let { body ->
            body.descriptionText(keepMarkup = true)?.let { TheWallEventPage(it, comedians(body)) }
        }

    fun description(document: Document): String? = page(document)?.description

    /** The names after the comedians heading, or none when the page has no such heading. */
    private fun comedians(body: Element): List<String> {
        val heading = body.select("p").firstOrNull { it.isComediansHeading() } ?: return emptyList()
        return generateSequence(heading.nextElementSibling()) { it.nextElementSibling() }
            .takeWhile { it.normalName() == "p" && it.text().isNotBlank() }
            .map { it.text().trim() }
            .takeWhile { NAME.matches(it) }
            .toList()
    }

    private fun Element.isComediansHeading(): Boolean = text().trim().matches(COMEDIANS_HEADING) && selectFirst("strong, b") != null

    private companion object {
        const val DESCRIPTION = ".card-body .card-text.markdown"

        val COMEDIANS_HEADING = Regex("""comedians:?""", RegexOption.IGNORE_CASE)

        /** A name, not a sentence: at most four words and no sentence punctuation. */
        val NAME = Regex("""[^.!?:,;\s]+(?:\s+[^.!?:,;\s]+){0,3}""")
    }
}

/** What an event page adds to its listing row: the [description] with its paragraphs, and the [comedians] it names. */
data class TheWallEventPage(
    val description: String,
    val comedians: List<String>
)
