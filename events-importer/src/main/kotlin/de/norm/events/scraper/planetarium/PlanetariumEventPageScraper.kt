package de.norm.events.scraper.planetarium

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.ogImageUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** What a production's page adds to its dates: the text, the header image, and whether a live act plays. */
data class PlanetariumEventPage(
    val description: String?,
    val imageUrl: String?,
    val live: Boolean
)

/**
 * Pure parser for a production's page, `/veranstaltungen/<slug>`, which every date of the production shares.
 *
 * The body opens with a label where the page has one: `Live`, `Live moderiert`, `Hörspiel im 3D-Surround-Sound`. The
 * label is no part of the text. `Live` alone, or a `Live-Konzert` or `Live-Musik` in the text, marks a music row a
 * concert. Without it, a music row is a dome show to a recording, as `Queen Heaven` is.
 */
class PlanetariumEventPageScraper {
    fun parse(document: Document): PlanetariumEventPage? {
        val body = document.selectFirst(BODY) ?: return null
        val label = body.label()
        return PlanetariumEventPage(
            description = body.textBelowLabel(),
            imageUrl = document.ogImageUrl() ?: document.attrAt("$PAGE img[src*=hero]", "abs:src"),
            live = label?.text()?.trim() == LIVE || LIVE_MUSIC.containsMatchIn(body.text())
        )
    }

    /** [page] read into [event]; a [music] row with a live act becomes a concert. */
    fun apply(
        page: PlanetariumEventPage,
        event: ScrapedEvent,
        music: Boolean
    ): ScrapedEvent =
        event.copy(
            description = page.description ?: event.description,
            imageUrl = page.imageUrl ?: event.imageUrl,
            eventType = if (music && page.live) EventType.CONCERT.name else event.eventType
        )

    /** The English page's text, for the second language. */
    fun description(document: Document): String? = document.selectFirst(BODY)?.textBelowLabel()

    /** The body's first block, when it is an `<h3>` or a lone `Live`. */
    private fun Element.label(): Element? = children().firstOrNull()?.takeIf { it.tagName() == "h3" || it.text().trim() == LIVE }

    private fun Element.textBelowLabel(): String? {
        val copy = clone()
        if (label() != null) copy.child(0).remove()
        return copy.descriptionText()
    }
}

private const val PAGE = "article.event-page.full"
private const val BODY = "$PAGE .field--name-field-body-wo-summary"
private const val LIVE = "Live"
private val LIVE_MUSIC = Regex("""\bLive-(?:Konzert|Musik)""")
