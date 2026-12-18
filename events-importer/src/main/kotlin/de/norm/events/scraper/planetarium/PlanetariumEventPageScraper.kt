package de.norm.events.scraper.planetarium

import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.ogImageUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal

/** What a production's page adds to its dates: the text, the header image, the prices, and whether a live act plays. */
data class PlanetariumEventPage(
    val description: String?,
    val imageUrl: String?,
    val live: Boolean,
    val price: BigDecimal? = null,
    val priceNote: String? = null
)

/**
 * Pure parser for a production's page, `/veranstaltungen/<slug>`, which every date of the production shares.
 *
 * The body opens with a label where the page has one: `Live`, `Live moderiert`, `Hörspiel im 3D-Surround-Sound`. The
 * label is no part of the text. `Live` alone, or a `Live-Konzert` or `Live-Musik` in the text, marks a music row a
 * concert. Without it, a music row is a dome show to a recording, as `Queen Heaven` is. A paragraph that links another
 * production speaks of that one: `Major Tom: völlig losgelöst` points to its `Live-Konzert` on a page of its own (event 19768).
 *
 * The `Tickets` box prints the regular price and, for most shows, a reduced one (event 19919). The regular price is the
 * price, and the note keeps both.
 *
 * A concert bills the act its title names ([titleActs]); the feed names no performer.
 */
class PlanetariumEventPageScraper {
    fun parse(document: Document): PlanetariumEventPage? {
        val body = document.selectFirst(BODY) ?: return null
        val label = body.label()
        val prices = document.select("$PAGE dl:has($REGULAR_PRICE) dt")
        return PlanetariumEventPage(
            description = body.textBelowLabel(),
            imageUrl = document.ogImageUrl() ?: document.attrAt("$PAGE img[src*=hero]", "abs:src"),
            live = label?.text()?.trim() == LIVE || LIVE_MUSIC.containsMatchIn(body.textOfThisProduction()),
            price = document.selectFirst("$PAGE $REGULAR_PRICE")?.attr("content")?.toBigDecimalOrNull(),
            priceNote =
                prices
                    .map { "${it.text().removeSuffix(":").trim()} ${it.nextElementSibling()?.text().orEmpty()}".trim() }
                    .takeIf { it.size > 1 }
                    ?.joinToString(" / ")
        )
    }

    /** [page] read into [event]; a [music] row with a live act becomes a concert and bills its title's act. */
    fun apply(
        page: PlanetariumEventPage,
        event: ScrapedEvent,
        music: Boolean
    ): ScrapedEvent {
        val concert = music && page.live
        return event.copy(
            description = page.description ?: event.description,
            imageUrl = page.imageUrl ?: event.imageUrl,
            eventType = if (concert) EventType.CONCERT.name else event.eventType,
            pricePresale = page.price ?: event.pricePresale,
            priceNote = page.priceNote ?: event.priceNote,
            artists = if (concert) titleActs(event.title) else event.artists
        )
    }

    /** The English page's text, for the second language. */
    fun description(document: Document): String? = document.selectFirst(BODY)?.textBelowLabel()

    /** The body's first block, when it is an `<h3>` or a lone `Live`. */
    private fun Element.label(): Element? = children().firstOrNull()?.takeIf { it.tagName() == "h3" || it.text().trim() == LIVE }

    private fun Element.textBelowLabel(): String? {
        val copy = clone()
        if (label() != null) copy.child(0).remove()
        return copy.descriptionText()
    }

    /** The body's text without the paragraphs that link another production's page. */
    private fun Element.textOfThisProduction(): String {
        val copy = clone()
        copy.select("p:has(a[href*=$PRODUCTION_PATH])").remove()
        return copy.text()
    }

    companion object {
        /**
         * The acts a concert's title bills, or none when the title names only the production. A series opens the title
         * before a colon (`Live Radiant: Lie Ning`, `musical spheres: elimako, Bruno Kawelke & Apollo Online`), and the
         * programme follows the act after a dash (`Live Radiant: EMIKA – Fountain Immersive`, `Kai Schumacher – Metamorphoses`).
         * A title with neither, such as `25 Jahre »Le Voyage Abstrait«`, names the production alone.
         */
        fun titleActs(title: String): List<ScrapedArtist> {
            val series = SERIES.find(title)
            val bill =
                when {
                    series != null -> title.substring(series.range.last + 1).substringBefore(PROGRAMME_DASH)
                    PROGRAMME_DASH in title -> title.substringBefore(PROGRAMME_DASH)
                    else -> return emptyList()
                }
            return headlinersFromTitle(bill.trim())
        }

        private const val PAGE = "article.event-page.full"
        private const val BODY = "$PAGE .field--name-field-body-wo-summary"
        private const val REGULAR_PRICE = ".field--name-field-price-regular[content]"
        private const val PRODUCTION_PATH = "/veranstaltungen/"
        private const val LIVE = "Live"
        private const val PROGRAMME_DASH = " – "
        private val LIVE_MUSIC = Regex("""\bLive-(?:Konzert|Musik)""")

        /** The Stiftung's concert series, named before the act. */
        private val SERIES = Regex("""^(?:Live Radiant|musical spheres)\s*:\s*""", RegexOption.IGNORE_CASE)
    }
}
