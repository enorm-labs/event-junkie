package de.norm.events.scraper.ballhausost

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.endOn
import de.norm.events.scraper.textAt
import org.jsoup.nodes.Document
import java.math.BigDecimal
import java.time.Duration

/** What a Ballhaus Ost production page adds to each of its performances. */
data class BallhausOstProduction(
    val description: String?,
    val imageUrl: String?,
    val ticketUrl: String?,
    val room: String?,
    val duration: Duration?,
    /** The regular price: the second of `20 | 15 | 10` (supporter, regular, reduced), or the only one. */
    val regularPrice: BigDecimal?,
    /** The price line as printed: `20 | 15 | 10 Euro`. */
    val priceNote: String?
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent =
        withEnd(event).copy(
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            ticketUrl = ticketUrl ?: event.ticketUrl,
            room = room ?: event.room,
            pricePresale = regularPrice ?: event.pricePresale,
            priceNote = priceNote ?: event.priceNote
        )

    /** The start plus the run time, and the day it ends on: an end time needs its date. */
    private fun withEnd(event: ScrapedEvent): ScrapedEvent {
        val start = event.startTime ?: return event
        val end = duration?.let { start.plus(it) } ?: return event
        return event.copy(endTime = end, endDate = endOn(event.eventDate, start, end))
    }
}

/**
 * Pure HTML parser for a production page (`/produktion/<slug>/`, WordPress). Below the programme table
 * it repeats, the `article` holds a slider of photos, the shop link (`.ticket-link`), the run time
 * (`60 Minuten`, `4 Stunden`, `60 Minuten + 45 Minuten Basteln`: the first part is the performance),
 * the room, the text (`.entry-content-inner`, up to the credits), and a `Tickets` panel whose first
 * line is the price: `20 | 15 | 10 Euro.` or `15 Euro`. The English page (`?lang=en`) has the same shape.
 */
class BallhausOstProductionPageScraper {
    fun scrape(document: Document): BallhausOstProduction? {
        val article = document.selectFirst("article.produktion_basic") ?: return null
        val prices = priceLine(document)
        return BallhausOstProduction(
            description = description(document),
            imageUrl = article.selectFirst(".flexslider img[src]")?.absUrl("src").blankToNull(),
            ticketUrl = article.selectFirst(".ticket-link a[href]")?.absUrl("href").blankToNull(),
            room = article.textAt(".meta-info-spielort-inner"),
            duration = article.textAt(".meta-info-dauer-inner")?.let(::duration),
            regularPrice = prices?.let(::regularPrice),
            priceNote = prices
        )
    }

    fun description(document: Document): String? {
        val content = document.selectFirst("article.produktion_basic .entry-content-inner")?.clone() ?: return null
        content.select(".info-content-2").remove()
        return content.descriptionText().blankToNull()
    }

    /** The first line of the `Tickets` panel, when it names an amount in euros. */
    private fun priceLine(document: Document): String? =
        document
            .selectFirst(".meta-info-tickets-inner dd p")
            ?.wholeText()
            ?.lineSequence()
            ?.firstOrNull()
            ?.trim()
            ?.removeSuffix(".")
            ?.takeIf { EUROS.containsMatchIn(it) }

    /** The house's scale opens with the supporter price, then the regular one, then the reductions (`/besuch/`); a single amount is the price. */
    private fun regularPrice(line: String): BigDecimal? {
        val amounts = AMOUNT.findAll(line).mapNotNull { it.value.replace(',', '.').toBigDecimalOrNull() }.toList()
        return amounts.getOrNull(1) ?: amounts.firstOrNull()
    }

    private fun duration(text: String): Duration? {
        val (amount, unit) = RUN_TIME.find(text)?.destructured ?: return null
        val length = if (unit.startsWith("Stunde")) Duration.ofHours(amount.toLong()) else Duration.ofMinutes(amount.toLong())
        return length.takeIf { it < MAX_DURATION }
    }

    private companion object {
        val AMOUNT = Regex("""\d+(?:,\d{1,2})?""")
        val EUROS = Regex("""^[\d\s|,]+Euro$""")
        val RUN_TIME = Regex("""(\d+)\s*(Minuten|Min\.|Stunden?)""")

        /** A run time past half a day is no evening's length. */
        val MAX_DURATION: Duration = Duration.ofHours(12)
    }
}
