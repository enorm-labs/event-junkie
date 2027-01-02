package de.norm.events.scraper.showfenster

import de.norm.events.scraper.CONCESSION_LABELS
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.germanDecimals
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.parseLabelledPrices
import java.math.BigDecimal

/** What a Showfenster text says about the price. [note] is the line or lines that price, when the amounts alone do not tell all. */
internal data class TextPrice(
    val presale: BigDecimal? = null,
    val boxOffice: BigDecimal? = null,
    val note: String? = null
)

/** Whether [text] states free entry. `Der Eintritt ist frei wählbar` names a price the visitor picks, so it does not. */
internal fun isFreeEntry(text: String?): Boolean = hasFreeEntryPhrase(text?.replace(CHOSEN_ENTRY, " "))

/**
 * The prices in a calendar text or an event page's text; none for a free night.
 *
 * - A presale and a box-office amount on one line fill both fields: `Eintritt 15 € im Vorverkauf und 20 € an der Abendkasse`.
 * - Otherwise the lowest amount that is no concession is the box-office price: `Eintritt 18 €, ermäßigt 15 €`.
 * - Of an entry the visitor chooses, the lowest amount is the price and the line is always the note:
 *   `frei wählbar zwischen 20/15 und 10 €`, `Ticketpreise: 18/14/9 - frei wählbar` (#7976).
 */
internal fun textPrice(text: String?): TextPrice {
    if (isFreeEntry(text)) return TextPrice()
    val lines =
        text
            .orEmpty()
            .lines()
            .map { it.trim() }
            .filter { euroAmounts(it).isNotEmpty() || isChosenEntry(it) }
    val amounts = lines.flatMap(::euroAmounts).distinct()
    val pair = lines.firstNotNullOfOrNull(::presaleAndBoxOffice)
    val named = pair?.toList() ?: listOfNotNull(lines.flatMap(::fullPriceAmounts).minOrNull())
    val noted = lines.any(::isChosenEntry) || (amounts.size > 1 && (amounts - named.toSet()).isNotEmpty())
    return TextPrice(
        presale = pair?.first,
        boxOffice = named.lastOrNull(),
        note = lines.joinToString("; ").takeIf { noted && it.isNotEmpty() }
    )
}

/** The presale and the box-office amount of [line], each label after its amount (`20 € an der Abendkasse`) or before it. */
private fun presaleAndBoxOffice(line: String): Pair<BigDecimal, BigDecimal>? {
    val labelled = parseLabelledPrices(line)
    val presale = PRESALE_AFTER_AMOUNT.find(line)?.groupValues?.get(1)
    val boxOffice = BOX_OFFICE_AFTER_AMOUNT.find(line)?.groupValues?.get(1)
    return if (presale != null && boxOffice != null) {
        bothOrNull(presale.germanDecimalOrNull(), boxOffice.germanDecimalOrNull())
    } else {
        bothOrNull(labelled.presale, labelled.boxOffice)
    }
}

private fun bothOrNull(
    presale: BigDecimal?,
    boxOffice: BigDecimal?
): Pair<BigDecimal, BigDecimal>? = if (presale != null && boxOffice != null) presale to boxOffice else null

/** The amounts of [line] without the first one after each concession word, and the bare numbers of a chosen entry's price list. */
private fun fullPriceAmounts(line: String): List<BigDecimal> {
    val segments = line.split(CONCESSION).map(::euroAmounts)
    val listed = if (isChosenEntry(line)) PRICE_LIST.findAll(line).flatMap { germanDecimals(it.value) }.toList() else emptyList()
    return segments.first() + segments.drop(1).flatMap { it.drop(1) } + listed
}

/** A line that lets the visitor choose the price. The price word keeps out a seat that is `frei wählbar`. */
private fun isChosenEntry(line: String): Boolean =
    CHOSEN_ENTRY.containsMatchIn(line) && PRICE_WORD.containsMatchIn(line) && (euroAmounts(line).isNotEmpty() || PRICE_LIST.containsMatchIn(line))

private val CONCESSION = Regex("""(?<!\p{L})(?:$CONCESSION_LABELS)(?!\p{L})""", RegexOption.IGNORE_CASE)

/** `frei wählbar`, `frei bestimmbar`, `Ihr könnt die Höhe des Eintrittspreises frei wählen`. */
private val CHOSEN_ENTRY = Regex("""(?<!\p{L})frei\s+(?:zu\s+)?(?:wähl|bestimm)(?:bar|en)(?!\p{L})""", RegexOption.IGNORE_CASE)

private val PRICE_WORD = Regex("""eintritt|preis|€""", RegexOption.IGNORE_CASE)

private const val LISTED_AMOUNT = """(?<![\d.,:])\d+(?:[.,]\d{1,2})?(?![\d:])"""

/** Two or more amounts in a row, the `€` after the last one or nowhere: `20/15 und 10 €`, `18/14/ und 9€`, `18/14/9`. */
private val PRICE_LIST = Regex("""$LISTED_AMOUNT(?:(?:\s*(?:/|–|-|und|bis|oder))+\s*$LISTED_AMOUNT)+(?!\s*uhr)""", RegexOption.IGNORE_CASE)

private const val AMOUNT_BEFORE_LABEL = """(\d+(?:[.,]\d{1,2})?)[\s\u00a0]*€[\s\u00a0]+(?:im\s+|in\s+der\s+|an\s+der\s+)?"""

private val PRESALE_AFTER_AMOUNT = Regex("""$AMOUNT_BEFORE_LABEL(?:vorverkauf|vvk)(?!\p{L})""", RegexOption.IGNORE_CASE)

private val BOX_OFFICE_AFTER_AMOUNT = Regex("""$AMOUNT_BEFORE_LABEL(?:abendkasse|ak)(?!\p{L})""", RegexOption.IGNORE_CASE)
