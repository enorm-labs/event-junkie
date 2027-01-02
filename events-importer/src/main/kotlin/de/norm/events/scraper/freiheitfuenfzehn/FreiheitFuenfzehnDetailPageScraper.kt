package de.norm.events.scraper.freiheitfuenfzehn

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.RunningOrderClock
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parseEnglishMonthAbbreviation
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaSoldOut
import de.norm.events.scraper.schemaStatus
import org.jsoup.nodes.Document
import java.time.LocalDate

/**
 * Pure parser for a night's own page, which adds the text, the status, the sold-out mark and the DJs to the listing.
 *
 * The text also corrects a type the listing only assumed ([ScrapedEvent.typeIsFallback]): an author's night in a dated page
 * is a reading, and a band's night there says that it is a concert.
 *
 * The site has no style field, and its party texts name the style in words the shared genre reader does not take
 * (`Schlagerparty`, `Ballermann-Hits`) or takes wrongly (`BERLIN HAT TECHNO` at a carnival party, event 22778). So
 * [partyGenre] reads the house's own phrases, and a party with none keeps the shared reading.
 */
class FreiheitFuenfzehnDetailPageScraper {
    fun enrich(
        listed: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val description = scrapeDescription(document) ?: return null
        val stated = if (listed.typeIsFallback) typeNamedIn(description) else null
        val eventType = stated ?: listed.eventType
        val schema = document.jsonLdEvents().firstOrNull()
        return listed.copy(
            description = description,
            eventType = eventType,
            typeIsFallback = listed.typeIsFallback && stated == null,
            genre = listed.genre ?: if (eventType == EventType.PARTY.name) partyGenre(listed.title, description) else null,
            status = schema?.schemaStatus() ?: EventStatus.SCHEDULED.name,
            soldOut = schema?.schemaSoldOut() == true,
            artists =
                if (eventType == EventType.PARTY.name) {
                    djs(description, listed.eventDate)
                } else {
                    buildArtistsForEventType(listed.title, null, eventType, description).ifEmpty { hosts(description) }
                }
        )
    }

    /**
     * The text of a night's English page, or null when it describes another night: the house keeps last year's English text on
     * the page it reuses, as `On 8 February` for the Super Bowl of 14 February 2027.
     */
    fun scrapeEnglishDescription(document: Document): String? {
        val text = scrapeDescription(document) ?: return null
        val night = document.jsonLdEvents().firstOrNull()?.schemaDate("startDate") ?: return null
        val named = ENGLISH_DAY.findAll(text).map { it.groupValues[1].toInt() to parseEnglishMonthAbbreviation(it.groupValues[2].take(MONTH_LETTERS)) }.toList()
        return text.takeIf { named.isEmpty() || (night.dayOfMonth to night.month) in named }
    }

    /**
     * The text without the price footnotes, the VIP lounge advert and the link button to the act's own site (`Zur Webseite`,
     * `Homepage`), which the page nests in the same block.
     */
    private fun scrapeDescription(document: Document): String? =
        document
            .selectFirst(".event-type__description")
            ?.clone()
            ?.apply { select(".event-type__price-footnotes, .event-type__vip-lounge, .button-secondary").remove() }
            ?.descriptionText()

    private fun typeNamedIn(description: String): String? =
        when {
            READING.containsMatchIn(description) -> EventType.READING.name
            CONCERT.containsMatchIn(description) -> EventType.CONCERT.name
            else -> null
        }

    private fun partyGenre(
        title: String,
        description: String
    ): String? =
        PARTY_GENRES
            .filter { (cue, _) -> cue.containsMatchIn("$title\n$description") }
            .map { (_, genre) -> genre }
            .distinct()
            .joinToString(", ")
            .ifEmpty { null }

    /** The hosts of a slam, whose competing poets the page does not name: `Moderation: Inke Sommerlang, Birdy & Ortwin Bader-Iskraut`. */
    private fun hosts(description: String): List<ScrapedArtist> =
        HOSTS
            .find(description)
            ?.groupValues
            ?.get(1)
            ?.split(HOST_SEPARATOR)
            .orEmpty()
            .map { ScrapedArtist(name = it.trim()) }

    /** A running order of list items `DJ Ilja – 22:00–23:30 Uhr`, or else the one DJ of `Für euch am Start: DJ MADZEE`. */
    private fun djs(
        description: String,
        night: LocalDate
    ): List<ScrapedArtist> {
        val clock = RunningOrderClock(night)
        val order =
            description.lines().mapNotNull { SET_LINE.find(it.trim()) }.mapNotNull { set ->
                val (name, from, to) = set.destructured
                parseTime(from)?.let { start ->
                    val (setStart, setEnd) = clock.slot(start, parseTime(to))
                    ScrapedArtist(name = name.trim(), setStart = setStart, setEnd = setEnd)
                }
            }
        return order.ifEmpty { listOfNotNull(AT_THE_DECKS.find(description)?.let { ScrapedArtist(name = it.groupValues[1]) }) }
    }

    private companion object {
        const val MONTH_LETTERS = 3

        /** `8 February`, the way the English pages write a date. */
        val ENGLISH_DAY =
            Regex("""\b(\d{1,2}) (January|February|March|April|May|June|July|August|September|October|November|December)\b""")
        val READING = Regex("""\bLesung(?:en)?\b""")
        val CONCERT = Regex("""\bKonzerte?\b""")
        val SET_LINE = Regex("""^(?:- )?(DJ\s.+?)\s+[-–]\s+(\d{2}:\d{2})\s*[-–]\s*(\d{2}:\d{2})\s*Uhr$""")
        val HOSTS = Regex("""^Moderation:\s*(\S.*)$""", RegexOption.MULTILINE)
        val HOST_SEPARATOR = Regex(""",\s*|\s+(?:&|und)\s+""")

        /** Carnival, Ballermann and après-ski parties play Schlager. A Lindy Hop night is danced to swing. */
        val PARTY_GENRES =
            listOf(
                Regex("""schlager|kölsche|mallorca|ballermann""", RegexOption.IGNORE_CASE) to "Schlager",
                Regex("""\belektronische tanzmusik\b""", RegexOption.IGNORE_CASE) to "Electronic",
                Regex("""^POP\.arty\b""") to "Pop",
                Regex("""\bafro ?beats\b""", RegexOption.IGNORE_CASE) to "Afrobeats",
                Regex("""\blindy ?hop\b""", RegexOption.IGNORE_CASE) to "Swing",
                Regex("""\blatein(?:musik|amerikanischen tänze)\b""", RegexOption.IGNORE_CASE) to "Latin"
            )
        val AT_THE_DECKS = Regex("""\bam Start:\s*(DJ\s[\p{L}\p{N}]+)""")
    }
}
