package de.norm.events.scraper.galilaeakirche

import de.norm.events.scraper.CONCESSION_LABELS
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.LabelledPrices
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseLabelledPrices
import org.jsoup.nodes.Document

/**
 * Pure parser for one Galiläakirche event page: the plugin's custom fields `vsel-acf-*`, each a name and a value. `doors`
 * holds `Einlass: 19:30 Uhr`, `vorverkauf_preis` and `eintrittspreis` the prices as prose, `vorverkauf` the ticket link,
 * and `beschreibung` and `band_1`, `band_2` the event text. The `band_*` fields hold prose or a video, not a line-up.
 *
 * Each price field is read on its own. A labelled amount (`Vorverkauf: 20,00€`, `Abendkasse: 15 €`) goes to its label's
 * column. A field with no labelled amount (`Tickets: 15 €`) gives its lowest amount to the field's own column:
 * `vorverkauf_preis` to presale, `eintrittspreis` to box office (#5704). The low end of a range counts, and an amount
 * after a concession word does not.
 *
 * A price note keeps the venue's words where the amounts do not tell the whole price: a social or solidarity tier in
 * brackets, or a text with no amount. The bracketed tiers do not count towards the amounts. A table of tiers under one
 * `VVK//AK` label pairs each presale amount with a door amount, so it stays a note without amounts.
 */
class GalilaeakircheEventPageScraper {
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val fields = document.selectFirst("main .vsel-content") ?: return null
        val title = document.selectFirst("main h1.entry-title")?.text().blankToNull() ?: return null
        val priceFields =
            PRICE_FIELDS.mapNotNull { (field, column) ->
                fields
                    .selectFirst(".vsel-acf-$field .acf-field-value")
                    ?.text()
                    .blankToNull()
                    ?.let { it to column }
            }
        val priceText = priceFields.joinToString(" / ") { it.first }.blankToNull()
        val prices =
            if (priceText != null && PAIRED_LABELS.containsMatchIn(priceText)) {
                LabelledPrices()
            } else {
                priceFields
                    .map { (text, column) -> fieldPrices(text.replace(BRACKETED, " "), column) }
                    .fold(LabelledPrices()) { acc, next ->
                        LabelledPrices(acc.presale ?: next.presale, acc.boxOffice ?: next.boxOffice)
                    }
            }
        return ScrapedEvent(
            title = title,
            description = description(document),
            eventDate = UNRESOLVED_EVENT_DATE,
            doorsTime = labelledClock(fields.selectFirst(".vsel-acf-doors .acf-field-value")?.text(), DOORS_LABELS),
            pricePresale = prices.presale,
            priceBoxOffice = prices.boxOffice,
            priceNote = priceText?.takeIf { '(' in it || (prices.presale == null && prices.boxOffice == null) },
            ticketUrl = fields.selectFirst(".vsel-acf-vorverkauf a[href]")?.absUrl("href").blankToNull(),
            sourceUrl = sourceUrl,
            sourceId = galilaeakircheSourceId(sourceUrl)
        )
    }

    private fun fieldPrices(
        text: String,
        column: PriceColumn
    ): LabelledPrices {
        val labelled = parseLabelledPrices(text)
        if (labelled.presale != null || labelled.boxOffice != null) return labelled
        val beforeConcession = CONCESSION.find(text)?.let { text.substring(0, it.range.first) } ?: text
        val rangeStarts = RANGE_START.findAll(beforeConcession).mapNotNull { it.groupValues[1].germanDecimalOrNull() }
        val lowest = (euroAmounts(beforeConcession) + rangeStarts).minOrNull()
        return when (column) {
            PriceColumn.PRESALE -> LabelledPrices(presale = lowest)
            PriceColumn.BOX_OFFICE -> LabelledPrices(boxOffice = lowest)
        }
    }

    private fun description(document: Document): String? =
        document
            .select("main .vsel-content .vsel-acf-beschreibung .acf-field-value, main .vsel-content div[class^=vsel-acf-band_] .acf-field-value")
            .mapNotNull { htmlParagraphText(it.html()) }
            .joinToString("\n\n")
            .blankToNull()

    private enum class PriceColumn { PRESALE, BOX_OFFICE }

    private companion object {
        val PRICE_FIELDS = listOf("vorverkauf_preis" to PriceColumn.PRESALE, "eintrittspreis" to PriceColumn.BOX_OFFICE)

        val PAIRED_LABELS = Regex("""\b(?:vvk|vorverkauf)\s*/+\s*(?:ak|abendkasse)\b""", RegexOption.IGNORE_CASE)

        val BRACKETED = Regex("""\([^)]*\)""")

        val CONCESSION = Regex("""(?<!\p{L})(?:$CONCESSION_LABELS)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** The low end of a range whose sign follows only the high end: the `15` of `15–20 €`. */
        val RANGE_START = Regex("""(?<![\d.,])(\d+(?:[.,]\d{1,2})?)\s*[-–]\s*(?=\d+(?:[.,]\d{1,2})?\s*(?:€|eur))""", RegexOption.IGNORE_CASE)
    }
}
