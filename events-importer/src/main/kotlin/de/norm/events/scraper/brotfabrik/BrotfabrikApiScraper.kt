package de.norm.events.scraper.brotfabrik

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.inferVenueFormatType
import de.norm.events.scraper.parseTecPage
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.tecCostAmounts
import de.norm.events.scraper.tecDateTime
import de.norm.events.scraper.tecDescription
import de.norm.events.scraper.tecFromPrice
import de.norm.events.scraper.tecImageUrl
import de.norm.events.scraper.tecTermNames
import de.norm.events.scraper.tecText
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.net.URI

/**
 * Pure JSON parser for the Brotfabrik's **The Events Calendar** REST API; the page shape and the field readers are [parseTecPage]'s.
 *
 * - **Only the stage and the readings are the programme** ([isStageProgramme]): `Bühne` and `Literatur`. The cinema, the
 * courses, the sound project and the gallery's open days are dropped (EVENT_SCOPE.md §3.2).
 * - **The stage plays children's theatre in the morning**, billed by an age range (`4 – 8 Jahren`) or as `KINDERSHOWS`.
 * Those are marked `for-children` (EVENT_SCOPE.md §3.5); `ab 13 Jahren` stays unmarked.
 * - **A run's dates share one `slug`**, so the key is the URL path, which carries the date of each (`trotzdem/2026-10-19`).
 * - **Every event ends two hours after it starts**, the plugin's default, so the end is not read.
 * - **The description stays plain text on purpose** (#5983). Its bold marks the date line every page opens with
 * (`30.11. – 3.12. | 10 Uhr | 3 – 8 Jahre / Dauer ca. 40 Min.`) and the credit labels (`Regie:`, `Ausstattung:`),
 * which the event page already shows or needs no emphasis for.
 */
class BrotfabrikApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrapePage(json: String): TecPage = parseTecPage(json, EventSource.BROTFABRIK, ::toScrapedEvent)

    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val url = event.stringOrNull("url") ?: return null
        val start = event.tecDateTime("start_date") ?: return null
        val cleanedTitle = event.tecText("title")?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Brotfabrik event '$url' has no title, skipping" }
            return null
        }
        val categories = event.tecTermNames("categories")
        val description = event.tecDescription()
        if (!isStageProgramme(categories)) {
            logger.debug { "Skipping Brotfabrik event '$title': not the evening stage programme" }
            return null
        }
        val prices = event.tecCostAmounts()

        return ScrapedEvent(
            title = title,
            description = description,
            eventType = typeOf(title, categories),
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            imageUrl = event.tecImageUrl(),
            sourceUrl = url,
            sourceId = "${EventSource.BROTFABRIK.sourceIdPrefix}${URI(url).path.removePrefix(EVENT_PATH).trim('/')}",
            ticketUrl = event.stringOrNull("website"),
            pricePresale = tecFromPrice(prices),
            priceNote = event.tecText("cost")?.takeIf { prices.size != 1 },
            free = prices.singleOrNull()?.compareTo(BigDecimal.ZERO) == 0,
            soldOut = cleanedTitle.soldOut
        ).forChildrenIf(childrensPhrase(title, description?.replace('\n', ' ')))
    }

    /**
     * A reading is a reading wherever it sits. A stage night is theatre unless its title names another format: the house's
     * own concert words ([STAGE_FORMATS]) first, then the shared cues. The category is `Bühne` for a concert too.
     */
    private fun typeOf(
        title: String,
        categories: List<String>
    ): String =
        if (LITERATURE in categories) {
            EventType.READING.name
        } else {
            inferVenueFormatType(title, null, STAGE_FORMATS).takeUnless { it == EventType.OTHER.name } ?: EventType.SHOW.name
        }

    private companion object {
        const val STAGE = "Bühne"
        const val LITERATURE = "Literatur"
        const val EVENT_PATH = "/veranstaltung/"

        /**
         * The concerts the stage bills in its own words: the `Jazz am Helmholzplatz` series and a `…konzert` title
         * (`Neujahreskonzert der Band Komponistenviertel`, event 17494).
         */
        val STAGE_FORMATS = linkedMapOf("jazz am helmholzplatz" to EventType.CONCERT.name, "konzert" to EventType.CONCERT.name)

        /** A morning show for small children: an age range up to twelve, a `Kindershow` or a show for a Kita group. */
        val CHILDRENS_SHOW_CUE = Regex("""\b[1-9]\s*[–-]\s*(?:[1-9]|1[0-2])\s+jahren?\b|kindershow|kitavorstellung""", RegexOption.IGNORE_CASE)

        /** The house's stage and literature programme, by the category it files the night under. */
        fun isStageProgramme(categories: List<String>): Boolean = categories.any { it == STAGE || it == LITERATURE }

        /** The words that bill a show for small children, or null: [childrensShowPhrase] or this house's own [CHILDRENS_SHOW_CUE]. */
        fun childrensPhrase(
            title: String,
            description: String?
        ): String? =
            childrensShowPhrase(title, description)
                ?: CHILDRENS_SHOW_CUE.find("$title ${description.orEmpty()}")?.value
    }
}
