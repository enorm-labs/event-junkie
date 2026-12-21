package de.norm.events.scraper.lindenpark

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.classifyByTitleKeyword
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.forChildren
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseLabelledPrices
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal

/** An event page read: the row with the page's fields, and why it is out of scope, or null when it is in. */
data class LindenparkEventPage(
    val event: ScrapedEvent,
    val outOfScope: String?
)

/**
 * Reads an event's own page for the clocks, prices, categories, labels, promoter, text and image.
 *
 * - The time box prints `Beginn: 20:00 UHR` and `Einlass: 19:00 UHR`. The page's JSON-LD is no help: its
 * clock is late by Berlin's UTC offset (`21:00+01:00` for a printed 20:00).
 * - The categories type the night. `Highlight` is the homepage slider and types nothing. `Kinder` marks a
 * show for children (EVENT_SCOPE.md §3.5), as does a `Kinderkonzert` label or a `KINDERFASCHING` title.
 * - A night filed only under a course, camp or market category is out, and so is a competition that
 * charges each starter (`Startgebühr`).
 * - The `Achtung` labels carry `Ausverkauft`, `Kostenfrei` for free entry and the age limits; `NEU` and `Ersatztermin` mean nothing here.
 * - The text keeps its bold and headings. A video's consent box is no part of it.
 *
 * Null when the page holds no Modern Events Calendar event.
 */
class LindenparkEventPageScraper {
    fun read(
        event: ScrapedEvent,
        document: Document
    ): LindenparkEventPage? {
        val content = document.selectFirst(".mec-wrap .mec-single-event") ?: return null
        val categories = content.select(CATEGORY).map { it.text().trim() }.filter { it.isNotEmpty() }
        val labels =
            content
                .select(LABEL)
                .flatMap { it.text().split(',') }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val description =
            content
                .selectFirst(DESCRIPTION)
                ?.clone()
                ?.apply { select(CONSENT_PLACEHOLDER).remove() }
                ?.descriptionText(keepMarkup = true)
                ?.let(::withoutShortcodes)
                .blankToNull()
        val plainDescription = stripMarkupOrNull(description)
        val eventType = typeOf(categories) ?: event.eventType
        val times = content.selectFirst(TIMES)?.text()
        val prices = pricesOf(content, labels)
        val promoter = promoterOf(content)
        val enriched =
            event.copy(
                eventType = eventType,
                typeIsFallback = typeOf(categories) == null && event.typeIsFallback,
                description = description ?: event.description,
                startTime = labelledClock(times, START_LABELS) ?: event.startTime,
                doorsTime = labelledClock(times, DOORS_LABELS) ?: event.doorsTime,
                imageUrl = content.httpUrl(IMAGE, "src") ?: event.imageUrl,
                ticketUrl = content.httpUrl(TICKET, "href") ?: event.ticketUrl,
                pricePresale = prices.presale,
                priceBoxOffice = prices.boxOffice,
                priceNote = prices.note,
                free = prices.free,
                soldOut = event.soldOut || labels.any { SOLD_OUT.matches(it) },
                status = if (labels.any { CANCELLED.matches(it) }) EventStatus.CANCELLED.name else event.status,
                promoters = listOfNotNull(promoter?.first),
                promoterWebsites = promoter?.second?.let { mapOf(promoter.first to it) }.orEmpty(),
                artists = artistsOf(event, eventType, plainDescription)
            )
        return LindenparkEventPage(markedForChildren(enriched, categories, labels), outOfScope(categories, plainDescription))
    }

    /**
     * A concert bills `ACT – tour name` ([lindenparkBilling]); a comedy or show title reads better whole, through the shared
     * billing. When that bills nobody, a comedy night bills the name before the dash if the text repeats it:
     * `SERAPHINA KALZE – JETZT FETZT!` (event 18053). One word (`CAVEWOMAN`) or an article (`DIE PUBERTÄTS-DOCS`) names a show.
     * A party bills only the DJs its text names ([partyDjs]).
     */
    private fun artistsOf(
        event: ScrapedEvent,
        eventType: String?,
        description: String?
    ): List<ScrapedArtist> {
        if (eventType == EventType.PARTY.name) return partyDjs(description)
        if (eventType == EventType.CONCERT.name) {
            return lindenparkBilling(event.title).let { buildArtistsForEventType(it.act, it.rest, eventType, description) }
        }
        val shared = buildArtistsForEventType(event.title, event.subtitle, eventType, description)
        if (shared.isNotEmpty() || eventType != EventType.COMEDY.name) return shared
        val act = lindenparkBilling(event.title).act
        val repeated = description?.contains(act, ignoreCase = true) == true
        val format = isNonArtistName(act) || classifyByTitleKeyword(act) != null || FORMAT_WORD.containsMatchIn(act)
        return if (COMEDIAN_NAME.matches(act) && repeated &&
            !format
        ) {
            listOf(ScrapedArtist(name = act, role = ArtistRole.HEADLINER, titleDerived = true))
        } else {
            emptyList()
        }
    }

    /**
     * The names after an `AN DEN DECKS:` line, and a `DJ` the text credits after `Musik von` or `mit` (events 18035, 18013).
     * A name keeps its `DJ` and ends at a comma, `und`, `!` or the line's end; in the text it also ends at a word in lower case.
     */
    private fun partyDjs(description: String?): List<ScrapedArtist> {
        val text = description ?: return emptyList()
        val runs = DECKS_LINE.findAll(text).map { it.groupValues[1] } + CREDITED_DJS.findAll(text).map { it.groupValues[1] }
        return runs
            .flatMap { it.split(NAME_END) }
            .map { it.trim().trimEnd('.', ':', ';') }
            .filter { it.isNotEmpty() && !isNonArtistName(it) }
            .distinctBy { it.lowercase() }
            .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
            .toList()
    }

    private fun markedForChildren(
        event: ScrapedEvent,
        categories: List<String>,
        labels: List<String>
    ): ScrapedEvent =
        if ("Kinder" in categories) {
            event.forChildren("Kinder")
        } else {
            event.forChildrenIf(childrensShowPhrase(event.title, labels.joinToString(" ")) ?: KINDERFASCHING.find(event.title)?.value)
        }

    /**
     * The `Vorverkauf` and `Abendkasse` lines. An `ab` price or a tiered presale (`12€ Normalpreis / 8€ Studierende`) stores the
     * cheapest tier, so the lines are kept as the note too (#2083). A free-entry label counts only where no line prints a price above zero.
     */
    private fun pricesOf(
        content: Element,
        labels: List<String>
    ): Prices {
        val lines = content.select(PRICE).map { it.text().trim() }.filter { it.isNotEmpty() }
        val labelled = parseLabelledPrices(lines.joinToString(" · "))
        val labelledFree = labels.any { FREE.matches(it) || hasFreeEntryPhrase(it) }
        val priced = lines.flatMap(::euroAmounts).any { it.signum() > 0 }
        return Prices(
            presale = labelled.presale,
            boxOffice = labelled.boxOffice,
            note = if (labelled.fromPrice || labelled.tieredPresale) lines.joinToString(" · ") else null,
            free = lines.any(::hasFreeEntryPhrase) || (labelledFree && !priced)
        )
    }

    /**
     * The main organiser and its site, unless it is the house itself. A house night still names an outside one under
     * `Weitere Veranstalter` now and then (`LCC Productions`), with no site.
     */
    private fun promoterOf(content: Element): Pair<String, String?>? {
        val main = content.selectFirst(ORGANIZER)?.text().blankToNull()
        if (main != null && !HOUSE.containsMatchIn(main)) return main to content.httpUrl(ORGANIZER_URL, "href")
        return content
            .select(ADDITIONAL_ORGANIZER)
            .map { it.text().trim() }
            .firstOrNull { it.isNotEmpty() && !HOUSE.containsMatchIn(it) }
            ?.let { it to null }
    }

    private fun Element.httpUrl(
        selector: String,
        attribute: String
    ): String? = selectFirst(selector)?.absUrl(attribute)?.takeIf { it.startsWith("http") }

    private data class Prices(
        val presale: BigDecimal?,
        val boxOffice: BigDecimal?,
        val note: String?,
        val free: Boolean
    )

    private fun typeOf(categories: List<String>): String? = TYPE_BY_CATEGORY.firstNotNullOfOrNull { (category, type) -> type.takeIf { category in categories } }

    private fun outOfScope(
        categories: List<String>,
        description: String?
    ): String? =
        when {
            description != null && STARTER_FEE.containsMatchIn(description) -> {
                "a competition with a fee per starter"
            }

            categories.isNotEmpty() && typeOf(categories) == null && categories.any { it in OUT_CATEGORIES } -> {
                "filed under ${categories.joinToString()}"
            }

            else -> {
                null
            }
        }

    /** The Avada builder leaves its shortcodes in some texts: `[/fusion_text][/fusion_builder_column]`. */
    private fun withoutShortcodes(text: String): String = text.replace(SHORTCODE, "").replace(BLANK_LINES, "\n\n").trim()

    private companion object {
        const val CATEGORY = ".mec-single-event-category a[rel=tag]"
        const val LABEL = ".mec-single-event-label dd"
        const val DESCRIPTION = ".mec-single-event-description"

        /** Avada's stand-in for a video until the visitor consents: `Aus datenschutzrechtlichen Gründen benötigt YouTube …`. */
        const val CONSENT_PLACEHOLDER = ".fusion-privacy-placeholder"
        const val TIMES = ".mec-single-event-time"
        const val PRICE = ".mec-event-cost dd.mec-events-event-cost"
        const val TICKET = ".mec-event-cost a[href]:has(img.ticket-link-border)"
        const val IMAGE = ".mec-events-event-image img[src]"
        const val ORGANIZER = ".mec-single-event-organizer .mec-organizer h6"
        const val ORGANIZER_URL = ".mec-single-event-organizer .mec-organizer-url a[href]"
        const val ADDITIONAL_ORGANIZER = ".mec-single-event-additional-organizer .mec-organizer h6"

        /** The type of each category, in the order that decides a night filed under several: a carnival session is `Fest`, `Kabarett` and `Party`. */
        val TYPE_BY_CATEGORY: List<Pair<String, String>> =
            listOf(
                "Konzert" to EventType.CONCERT.name,
                "Festival" to EventType.FESTIVAL.name,
                "Comedy" to EventType.COMEDY.name,
                "Kabarett" to EventType.COMEDY.name,
                "Theater" to EventType.SHOW.name,
                "Zauberei" to EventType.SHOW.name,
                "Lesung" to EventType.READING.name,
                "Quiz" to EventType.QUIZ.name,
                "Kino" to EventType.SCREENING.name,
                "Public Viewing" to EventType.SCREENING.name,
                "Party" to EventType.PARTY.name,
                "Fest" to EventType.SHOW.name
            )

        /** The categories of the courses, camps and markets the calendar also files (EVENT_SCOPE.md). */
        val OUT_CATEGORIES =
            setOf("Kurs", "Camps", "j.w.d. Camp", "Mach Musik Camps", "Workshop", "Funsport", "Flohmarkt", "Angebot", "Livestream")

        val HOUSE = Regex("""^Lindenpark\b""", RegexOption.IGNORE_CASE)
        val SOLD_OUT = Regex("""ausverkauft""", RegexOption.IGNORE_CASE)
        val FREE = Regex("""kostenfrei""", RegexOption.IGNORE_CASE)
        val CANCELLED = Regex("""abgesagt|entfällt|fällt aus""", RegexOption.IGNORE_CASE)
        val KINDERFASCHING = Regex("""\bkinderfasching\b""", RegexOption.IGNORE_CASE)
        val STARTER_FEE = Regex("""\bstartgeb(?:ü|ue)hr""", RegexOption.IGNORE_CASE)
        val COMEDIAN_NAME = Regex("""^(?!(?:die|der|das|the)\s)\p{L}[\p{L}'’.-]*(?:\s+\p{L}[\p{L}'’.-]*){1,2}$""", RegexOption.IGNORE_CASE)
        val FORMAT_WORD = Regex("""fasching|karneval|weihnacht|comedy|kabarett|show""", RegexOption.IGNORE_CASE)
        val SHORTCODE = Regex("""\[/?fusion_[^\]]*]""")
        val BLANK_LINES = Regex("""\n{3,}""")
        val DECKS_LINE = Regex("""^[ \t]*an den decks:[ \t]*(.+)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

        /** `DJ` and one to three capitalised words, as in `Musik von DJ Pasi feiern wir`. */
        const val DJ_NAME = """DJ(?:[ \t]+[\p{Lu}\d][\p{L}\d'’.-]*){1,3}"""
        val CREDITED_DJS = Regex("""(?<!\p{L})(?i:musik von|mit)[ \t]+($DJ_NAME(?:[ \t]*(?:,|(?i:und))[ \t]*$DJ_NAME)*)""")
        val NAME_END = Regex("""\s*(?:[,!]|(?<!\p{L})und(?!\p{L}))\s*""", RegexOption.IGNORE_CASE)
    }
}
