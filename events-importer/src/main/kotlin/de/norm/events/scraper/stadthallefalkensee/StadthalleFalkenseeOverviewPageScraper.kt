package de.norm.events.scraper.stadthallefalkensee

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.classifyByTitleKeyword
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.text.Normalizer
import java.time.LocalTime

/**
 * Pure parser for `/veranstaltungen/`, one TYPO3 page of cards that hold the whole programme: an ISO `date` and the
 * `event-<id>` on the card, the title, the doors and start, the price line, the organiser's link, the ticket shop, and
 * the text in a folded `Info` box. The card's id is the sourceId, and the page opens that card at `#event-<id>`.
 *
 * The site files no category, and a card's title is often the production alone (`Tarzan`, `Loriot`), so the title's own
 * cues type the night first and the text's words after them ([typeOf]). A card without text is a concert.
 *
 * Out of scope (EVENT_SCOPE.md §3.2, §3.3): the town's business-network breakfast and the tax office's ELSTER session.
 */
class StadthalleFalkenseeOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(CARD)
            .parseListing(logger, "Stadthalle Falkensee card", url = baseUrl) { toScrapedEvent(it, baseUrl) }
            .filter(::inScope)

    private fun toScrapedEvent(
        card: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val id = CARD_ID.find(card.id())?.groupValues?.get(1) ?: return null
        val cleaned = cleanEventTitle(card.selectFirst(TITLE)?.text().orEmpty())
        val title = cleaned.text.blankToNull() ?: return null
        val date = parseIsoDate(card.attr("date")) ?: return null.also { logger.warn { "Stadthalle Falkensee card $id has no parseable date, skipping" } }
        val times = card.selectFirst(TIMES)?.text().orEmpty()
        val start = clock(START, times)
        val description =
            card
                .selectFirst(INFO)
                ?.descriptionText()
                ?.let(::withoutPromoterTag)
                .blankToNull()
        val priceLine = card.selectFirst(PRICE)?.text().blankToNull()
        val prices = parseLabelledPrices(priceLine)
        val organiser = card.selectFirst(ORGANISER)?.attr("href").blankToNull()
        val eventType = typeOf(title, description)
        val ticketUrl = card.selectFirst(TICKET)?.absUrl("href")?.takeIf { it.startsWith("http") }
        return ScrapedEvent(
            title = title,
            description = description,
            eventType = eventType,
            typeIsFallback = true,
            eventDate = date,
            doorsTime = clock(DOORS, times)?.takeIf { start != null && it < start },
            startTime = start,
            imageUrl = card.selectFirst(IMAGE)?.absUrl("src")?.takeIf { it.startsWith("http") },
            sourceUrl = "$baseUrl#event-$id",
            sourceId = "${EventSource.STADTHALLE_FALKENSEE.sourceIdPrefix}$id",
            ticketUrl = ticketUrl,
            pricePresale = prices.presale,
            free = hasFreeEntryPhrase(priceLine),
            soldOut = cleaned.soldOut,
            status = if (description != null && POSTPONED_FROM_HERE.containsMatchIn(description)) EventStatus.POSTPONED.name else EventStatus.SCHEDULED.name,
            artists = actOf(title, eventType, organiser, description, ticketUrl)
        ).forChildrenIf(childrensShowPhrase(title, description) ?: description?.let { FAMILY_SHOW.find(it)?.value })
    }

    private fun inScope(event: ScrapedEvent): Boolean {
        val text = "${event.title} ${event.description.orEmpty()}"
        if (!NO_PROGRAMME.containsMatchIn(text)) return true
        logger.info { "Dropping Stadthalle Falkensee card '${event.title}' (${event.sourceId}): not a programme" }
        return false
    }

    /**
     * The act whose own site the organiser's link is. The title names it (`Heinz Rudolf Kunze` at heinzrudolfkunze.de), or
     * for a tribute, which titles the idol, the text does (`Udo Jürgens` by `Alex Parker` at alexparker.de). A card with no
     * text can still spell it in its ticket link: `…/roland-jankowsky-es-wird-tote-geben-…` at rolandjankowsky.de.
     */
    private fun actOf(
        title: String,
        eventType: String,
        organiser: String?,
        description: String?,
        ticketUrl: String?
    ): List<ScrapedArtist> {
        if (eventType != EventType.CONCERT.name && eventType != EventType.COMEDY.name) return emptyList()
        val host = hostOf(organiser) ?: return emptyList()
        val site = letters(host)
        val name =
            title.takeIf { letters(it).length >= MIN_NAME_LETTERS && letters(it) in site }
                ?: namesIn(description).firstOrNull { letters(it).length >= MIN_NAME_LETTERS && letters(it) in site }
                ?: nameInLink(ticketUrl, letters(host.removePrefix("www.").substringBefore('.')))
        return listOfNotNull(name?.let { ScrapedArtist(it, ArtistRole.HEADLINER) })
    }

    /** Every run of two or three capitalised words in [text]: `Alex Parker`, `Heinz Rudolf Kunze`. */
    private fun namesIn(text: String?): List<String> =
        CAPITALISED_RUN
            .findAll(stripMarkupOrNull(text).orEmpty())
            .flatMap { run ->
                val words = run.value.split(' ')
                (2..MAX_NAME_WORDS).flatMap { size -> words.windowed(size).map { it.joinToString(" ") } }
            }.toList()

    /** The words of [url]'s path that spell the site's [label] exactly, capitalised: `Roland Jankowsky`. */
    private fun nameInLink(
        url: String?,
        label: String
    ): String? {
        val path = url?.let { runCatching { URI(it).path }.getOrNull() } ?: return null
        val words = path.lowercase().split(NON_WORD).filter { it.isNotEmpty() }
        return (2..MAX_NAME_WORDS)
            .flatMap { size -> words.windowed(size) }
            .firstOrNull { it.joinToString("") == label }
            ?.joinToString(" ") { word -> word.replaceFirstChar(Char::uppercaseChar) }
    }

    private fun hostOf(link: String?): String? = link?.let { runCatching { URI(if (it.contains("://")) it else "https://$it").host }.getOrNull() }

    private fun clock(
        label: Regex,
        text: String
    ): LocalTime? = label.find(text)?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }

    private companion object {
        const val CARD = "div.event-outer[date]"
        const val TITLE = ".event-title"
        const val TIMES = ".event-time"
        const val PRICE = ".event-price"
        const val ORGANISER = ".event-organizer a[href]"
        const val TICKET = ".event-ticket a[href]"
        const val INFO = ".event-info"
        const val IMAGE = ".event-image img[src]"
        const val MIN_NAME_LETTERS = 6
        const val MAX_NAME_WORDS = 3

        val CAPITALISED_RUN = Regex("""\p{Lu}\p{Ll}+(?: \p{Lu}\p{Ll}+)+""")
        val NON_WORD = Regex("""[^a-z0-9]+""")

        val CARD_ID = Regex("""^event-(\d+)$""")
        val DOORS = Regex("""Einlass:\s*(\d{1,2}):(\d{2})""")
        val START = Regex("""Beginn:\s*(\d{1,2}):(\d{2})""")

        /** A card that says its night moves to a later date; `verschoben vom …` on the new date stays scheduled. */
        val POSTPONED_FROM_HERE = Regex("""\bverschoben\s+auf\b""", RegexOption.IGNORE_CASE)

        /** A touring family show: `Familienmusical`, `Familientheater`, `für neugierige Kinder von 5-99 Jahren`, `ab vier Jahren`. */
        val FAMILY_SHOW =
            Regex("""\bFamilien(?:musical|theater)\b|\bKinder(?:n)? von \d|\bab (?:zwei|drei|vier|fünf|sechs) Jahren\b""", RegexOption.IGNORE_CASE)

        /** The town's network breakfast for founders and the tax office's ELSTER session for pensioners. */
        val NO_PROGRAMME = Regex("""\bNetzwerkfrühstück\b|\bSteuererklärung\b""", RegexOption.IGNORE_CASE)

        /** The organiser's tag the site appends after a quoted text: `"…" theaterliberi`. */
        val PROMOTER_TAG = Regex("""^"(.*)"\s*[\p{L}&. -]{0,40}$""", RegexOption.DOT_MATCHES_ALL)

        /** The words of the text that type a card whose title gives no cue, in this order. */
        val TEXT_TYPES =
            listOf(
                Regex("""\bMusical""", RegexOption.IGNORE_CASE) to EventType.SHOW.name,
                Regex("""\b(?:Wissenschafts-Show|Showproduktion|Theaterensemble|Irish Dance)\b""", RegexOption.IGNORE_CASE) to EventType.SHOW.name,
                Regex("""\b(?:Rechtsmedizin\w*|True-Crime)\b""", RegexOption.IGNORE_CASE) to EventType.READING.name,
                Regex("""\b(?:Party\w*|DJ|Linedance)\b""", RegexOption.IGNORE_CASE) to EventType.PARTY.name,
                Regex("""\b(?:Comedy|Comedian|Kabarett|Gag|Humor)\b""", RegexOption.IGNORE_CASE) to EventType.COMEDY.name
            )

        fun typeOf(
            title: String,
            description: String?
        ): String =
            classifyByTitleKeyword(title)
                ?: TEXT_TYPES.firstOrNull { (words, _) -> words.containsMatchIn("$title ${description.orEmpty()}") }?.second
                ?: EventType.CONCERT.name

        fun withoutPromoterTag(text: String): String =
            PROMOTER_TAG
                .matchEntire(text.trim())
                ?.groupValues
                ?.get(1)
                ?.trim() ?: text

        fun letters(text: String): String =
            Normalizer
                .normalize(text.lowercase().replace("ß", "ss"), Normalizer.Form.NFD)
                .filter { it in 'a'..'z' }
    }
}
