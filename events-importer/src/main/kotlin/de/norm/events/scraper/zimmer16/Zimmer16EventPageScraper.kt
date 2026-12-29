package de.norm.events.scraper.zimmer16

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.EventType
import de.norm.events.scraper.PAY_WHAT_YOU_WANT
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.endOn
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.schemaOfferPrices
import de.norm.events.scraper.schemaSoldOut
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.stringOrNull
import org.jsoup.nodes.Document

/**
 * Pure parser for one event's YesTicket page, which the homepage card links: a schema.org `Event` with the
 * start, the end, the price and the status, and the full text in the first `div.spacer--C`, with its paragraphs,
 * line breaks and emphasis kept: an act's name can head its paragraph in italics (event 17428). The JSON-LD text
 * is cut at about 300 characters. The billing and the price note read the text without its markup.
 * Tickets are reserved there and paid at the door, so the price is the box office's.
 * A €0 night whose text says "Eintritt frei, pay what you want" is not free ([PAY_WHAT_YOU_WANT]), and that
 * sentence becomes the price note. The €0 is not stored, because the site would show it as a price of 0 €.
 * Its `image` is not read: `cdn.yesticket.org/robots.txt` disallows the picture script it points to (#2905).
 * A concert bills the acts this text names ([billedFromPage]), ahead of the card's support act. A concert
 * card whose text calls it a literary-musical evening is a show ([LITERARY_MUSICAL]). Else a concert card whose text's
 * first sentence names a Kabarettist is comedy ([KABARETTIST]): Kabarett is comedy at every venue. A show, comedy
 * or reading whose card billed nobody bills from its title and this text ([buildArtistsForEventType]), because a
 * card has no text to read (event 17538). A one-word theatre format that heads the title is no act ([THEATRE_FORMAT]).
 */
class Zimmer16EventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val node = document.jsonLdEvents().firstOrNull() ?: return null
        val start = node.schemaTime("startDate")
        val end = node.schemaTime("endDate")
        val price = node.schemaOfferPrices().firstOrNull()
        document.outputSettings().prettyPrint(false)
        val text = htmlParagraphText(document.selectFirst("div.spacer--C")?.html(), keepMarkup = true)
        val description = text ?: node.stringOrNull("description") ?: event.description
        val plain = stripMarkupOrNull(description)
        val payWhatYouWant = plain?.takeIf { price?.signum() == 0 }?.let(::payWhatYouWantSentence)
        val eventType = typeFromText(event.eventType, plain)
        return event.copy(
            eventType = eventType,
            description = description,
            startTime = start ?: event.startTime,
            endDate = end?.let { endOn(event.eventDate, start, it) } ?: event.endDate,
            endTime = end ?: event.endTime,
            priceBoxOffice = price?.takeIf { it.signum() > 0 } ?: event.priceBoxOffice,
            priceNote = payWhatYouWant ?: event.priceNote,
            free = price?.signum() == 0 && payWhatYouWant == null,
            soldOut = node.schemaSoldOut(),
            status = node.schemaStatus(),
            artists = artistsFromText(event, eventType, plain)
        )
    }
}

/** The card's acts, or the acts [text] names: a concert's headliner, or the act of a show, comedy or reading whose card billed nobody. */
private fun artistsFromText(
    event: ScrapedEvent,
    eventType: String?,
    text: String?
): List<ScrapedArtist> =
    when {
        eventType == EventType.CONCERT.name -> {
            billedFromPage(event.title, text) + event.artists
        }

        eventType in TEXT_BILLED_TYPES && event.artists.isEmpty() -> {
            buildArtistsForEventType(event.title, event.subtitle, eventType, description = text).filterNot { THEATRE_FORMAT.matches(it.name) }
        }

        else -> {
            event.artists
        }
    }

/** The card's [cardType], or the format the [text] names when the card took it for a concert. */
private fun typeFromText(
    cardType: String?,
    text: String?
): String? =
    when {
        cardType != EventType.CONCERT.name || text == null -> cardType
        LITERARY_MUSICAL.containsMatchIn(text) -> EventType.SHOW.name
        KABARETTIST.containsMatchIn(text.trim().split(ZIMMER16_SENTENCE_BREAK).first()) -> EventType.COMEDY.name
        else -> cardType
    }

/** A card the title types as a concert is a show when its text calls it a literary-musical evening (event 17538). */
private val LITERARY_MUSICAL = Regex("""musikalisch-literarisch|literarisch-musikalisch""", RegexOption.IGNORE_CASE)

/**
 * A concert card is comedy when its text's first sentence introduces a Kabarettist (event 17433). Only the first
 * sentence counts: a band's text can name a cabaret in passing (event 13395).
 */
private val KABARETTIST = Regex("""\bKabarettist(?:in)?\b""")

/** A one-word theatre format heads a title as a person's name would: `Improtheater – Im Freien Fall` (event 17422). */
private val THEATRE_FORMAT = Regex("""\p{L}+theater""", RegexOption.IGNORE_CASE)

private val TEXT_BILLED_TYPES = setOf(EventType.SHOW.name, EventType.COMEDY.name, EventType.READING.name)

private val ZIMMER16_SENTENCE_BREAK = Regex("""\n|(?<=[.!?])\s+""")

/** The sentence of [text] that asks to pay what you want, or the bare match when it spans a break. */
private fun payWhatYouWantSentence(text: String): String? {
    val match = PAY_WHAT_YOU_WANT.find(text) ?: return null
    return text.split(ZIMMER16_SENTENCE_BREAK).map(String::trim).firstOrNull(PAY_WHAT_YOU_WANT::containsMatchIn) ?: match.value
}
