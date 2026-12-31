package de.norm.events.scraper.blokantine

import de.norm.events.common.deshout
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.PRESENTS_VERBS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isTicketShop
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.splitPromoterCredit
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Reads one B.L.O. Ateliers event page, a WordPress post in free text. The post's tags are the only category: they set
 * the scope ([isOutOfScope]) and mark a film night. Clocks, prices and the ticket link are read from the text by label.
 *
 * The acts are the bold lines under `About the bands`. A page without that heading bills the acts of a title that
 * lists them (`X presents: A + B`, `Night – w/ A, B`). Any other title names the night, so it bills nobody.
 */
class BloKantineDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        url: String
    ): ScrapedEvent? {
        val title = document.textAt(".document-title .front-mobile") ?: return null
        val entry = document.selectFirst(".entry")?.clone() ?: return null
        entry.select(".single-event-metadata, figure").remove()
        val description = entry.descriptionText()
        val lines = description.orEmpty().lines()
        val prices = parseLabelledPrices(lines.filter { '€' in it }.joinToString("\n"))
        return ScrapedEvent(
            title = title,
            description = description,
            eventType = if (document.postTags().any { it in SCREENING_TAGS }) EventType.SCREENING.name else inferConcertVenueType(title),
            eventDate = UNRESOLVED_EVENT_DATE,
            doorsTime = labelledClock(description, DOORS) ?: clockBeforeDoors(description),
            startTime = labelledClock(description, START),
            sourceUrl = url,
            sourceId = bloKantineSourceId(url),
            ticketUrl = shopLink(entry, description),
            pricePresale = prices.presale,
            priceBoxOffice = prices.boxOffice,
            priceNote = lines.firstOrNull { PRICE_LINE.containsMatchIn(it) }?.replace(LEADING_SYMBOLS, ""),
            artists = aboutTheBands(entry, title).ifEmpty { titleActs(title, description) },
            promoters =
                PRESENTER_FRAME
                    .find(title)
                    ?.let { splitPromoterCredit(it.groupValues[1]) }
                    .orEmpty()
        )
    }

    /** True for a post that is no concert, party or film night by its tags, and for a tour or workshop with a concert's tags. */
    fun isOutOfScope(document: Document): Boolean {
        val title = document.textAt(".document-title .front-mobile").orEmpty()
        val outOfScope = document.postTags().none { it in PROGRAMME_TAGS || it in SCREENING_TAGS } || PARTICIPATION_TITLE.containsMatchIn(title)
        if (outOfScope) logger.info { "Skipping B.L.O. Kantine event '$title': no concert or film tag, or a tour or workshop" }
        return outOfScope
    }

    private fun Document.postTags(): Set<String> =
        selectFirst(".post.category-veranstaltungen")
            ?.classNames()
            .orEmpty()
            .filter { it.startsWith(TAG_CLASS) }
            .mapTo(mutableSetOf()) { it.removePrefix(TAG_CLASS) }

    /** The first ticket shop, from a link or else from an address typed into the text. */
    private fun shopLink(
        entry: Element,
        description: String?
    ): String? =
        (entry.select("a[href]").map { it.absUrl("href") } + TYPED_URL.findAll(description.orEmpty()).map { it.value })
            .firstOrNull { isTicketShop(it, TICKET_SHOPS) }

    /** A shouted name takes the title's spelling where the title has it: `THE ALLERS` is `The Allers`. */
    private fun aboutTheBands(
        entry: Element,
        title: String
    ): List<ScrapedArtist> =
        entry
            .descriptionText(keepMarkup = true)
            .orEmpty()
            .lines()
            .dropWhile { !ABOUT_HEADING.containsMatchIn(it) }
            .drop(1)
            .mapNotNull {
                BOLD_LINE
                    .matchEntire(it.trim())
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
            }.filterNot { isNonArtistName(it) }
            .map { name -> Regex(Regex.escape(name), RegexOption.IGNORE_CASE).find(title)?.value ?: deshout(name) }
            .distinctBy { it.lowercase() }
            .map { ScrapedArtist(name = it) }

    private fun titleActs(
        title: String,
        description: String?
    ): List<ScrapedArtist> {
        if (!BILLS_ACTS.containsMatchIn(title)) return emptyList()
        val billing = if (" + " in title) title.replace(NIGHT_FRAME, "") else title.replace(WITH_THE, " w/ ")
        return headlinersFromTitle(billing, unpackWithFrame = true, description = description)
    }

    private fun clockBeforeDoors(text: String?): LocalTime? = text?.let { CLOCK_BEFORE_DOORS.find(it) }?.let { parseTime(it.groupValues[1]) }

    private companion object {
        const val TAG_CLASS = "tag-"
        val PROGRAMME_TAGS = setOf("konzert", "concert")
        val SCREENING_TAGS = setOf("film-screenings", "kino", "filmnacht")

        val PARTICIPATION_TITLE = Regex("""führung|workshop""", RegexOption.IGNORE_CASE)

        /** `doors/dj: 19:30` opens the doors with a DJ. */
        const val DOORS = """doors/dj|$DOORS_LABELS"""

        /** `doors: 19:45h / concerts: 20h`. */
        const val START = """$START_LABELS|concerts?"""

        /** The running-order form, clock first: `19:30h doors`. */
        val CLOCK_BEFORE_DOORS = Regex("""(\d{2}:\d{2})\s*h?\s+doors\b""", RegexOption.IGNORE_CASE)

        val TICKET_SHOPS = setOf("tixforgigs.com", "rausgegangen.de")

        /** A line that says what entry costs: `Entrance: 10-20€, sliding scale`, `Eintritt Frei / Free Entry`, `Entry: Donations welcome`. */
        val PRICE_LINE = Regex("""^[^\p{L}]*(?:entrance|entry|eintritt|free\s+entry|price)\b.{0,100}$""", RegexOption.IGNORE_CASE)
        val LEADING_SYMBOLS = Regex("""^[^\p{L}\d]+""")

        val TYPED_URL = Regex("""https?://\S+""")

        val ABOUT_HEADING = Regex("""about\s+the\s+(?:bands|artists)""", RegexOption.IGNORE_CASE)

        /** A line that is one bold name, with an optional origin: `**ANNEXATION** (Berlin)`. */
        val BOLD_LINE = Regex("""\*\*([^*:]{2,60})\*\*(?:\s*\([^)]*\))?""")

        val BILLS_ACTS = Regex("""\s\+\s|\bw/|\bwith\b""", RegexOption.IGNORE_CASE)

        /** `Una Notte Dei Morti – with the <band>`, read as the `w/` frame that bills only the band. */
        val WITH_THE = Regex("""\s+[-–]\s+with\s+(?:the\s+)?""", RegexOption.IGNORE_CASE)

        /** What stands before the acts of a `A + B` title: `URBAN EXPLORER:`, `pink noise presents:`. */
        val NIGHT_FRAME = Regex("""^[^:+]{2,80}:\s+""")

        val PRESENTER_FRAME =
            Regex("""^(.{2,80}?)\s+(?:$PRESENTS_VERBS|present|presenta|präsentieren|presentieren|presentiert)(?::|\s)""", RegexOption.IGNORE_CASE)
    }
}
