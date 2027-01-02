package de.norm.events.scraper.voidclub

import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.textLines
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalTime

/** What a card's paragraphs below the line-up state: the night's hours and what it costs. */
internal data class VoidClubCardFacts(
    val start: LocalTime?,
    val end: LocalTime?,
    val presale: BigDecimal?,
    val boxOffice: BigDecimal?,
    val priceNote: String?,
    val freeEntry: Boolean
)

/**
 * Reads the paragraphs of [card] that carry no `.void-event-lineup` class, since a floor heading in the billing
 * (`Hall of Souls · from 00:00`) is not the night's hours.
 *
 * Each `·`- or `<br>`-separated part names one amount with its label behind it (`€13 presale · €15 at the door`), so
 * [de.norm.events.scraper.parseLabelledPrices], which reads the amount after a label, would shift every price by one.
 * Only a part that is nothing but an amount and a known label fills a price column. An early entry or a student
 * rate goes into the note, because the page calls neither the presale nor the door price.
 */
internal fun readCardFacts(card: Element): VoidClubCardFacts {
    val parts =
        card
            .select("p:not(.void-event-lineup)")
            .flatMap { it.textLines() }
            .flatMap { it.split('·') }
            .map(String::trim)
    val hours = parts.firstNotNullOfOrNull(HOURS::matchEntire)
    val priced = parts.filter { euroAmounts(it).isNotEmpty() }
    val onlyAmount = priced.singleOrNull()?.takeIf(BARE_AMOUNT::matches)
    val presale = priced.firstOrNull(PRESALE::matches)
    val boxOffice = priced.firstOrNull(AT_THE_DOOR::matches) ?: onlyAmount
    // A single amount that fills a column says all there is; a "from" price or an unread tier needs the venue's words.
    val columnsSayItAll = priced.size == 1 && (boxOffice != null || (presale != null && !FROM.containsMatchIn(presale)))
    return VoidClubCardFacts(
        start = parseClock(hours?.groupValues?.get(1)),
        end = parseClock(hours?.groupValues?.get(2)),
        presale = presale?.let { euroAmounts(it).first() },
        boxOffice = boxOffice?.let { euroAmounts(it).first() },
        priceNote = priced.joinToString(" · ").takeIf { it.isNotEmpty() && !columnsSayItAll },
        freeEntry = priced.isEmpty() && parts.any { it.equals("Free entry", ignoreCase = true) }
    )
}

private const val AMOUNT = """€\s*\d+(?:[.,]\d{1,2})?"""

/** `23:00–07:00`, the whole part. */
private val HOURS = Regex("""(\d{1,2}:\d{2})\s*[-–—]\s*(\d{1,2}:\d{2})""")
private val BARE_AMOUNT = Regex(AMOUNT)
private val PRESALE = Regex("""$AMOUNT\s+presale|(?:tickets\s+)?from\s+$AMOUNT""", RegexOption.IGNORE_CASE)
private val AT_THE_DOOR = Regex("""$AMOUNT\s+at\s+the\s+door""", RegexOption.IGNORE_CASE)
private val FROM = Regex("""\bfrom\b""", RegexOption.IGNORE_CASE)
