package de.norm.events.scraper.theaterschiffpotsdam

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.LabelledPrices
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseLabelledPrices
import org.jsoup.nodes.Document
import java.time.LocalTime

/**
 * One showing's page under `/frei/`: the full text, and labelled fields, each an Elementor heading (`Künstler:`, `Ort:`,
 * `Beginn:`, `Abendkasse:`, `Vorverkauf`) followed by its text. The credits name the performers after `Mit`; the
 * director before it stays out, and so does a closing `u.A.`. A doors time, when one is printed, reads
 * `19:30 Uhr (Einlass ab 18:30 Uhr)`. A tiered presale (`38 € (Erwachsene) / 28 € (Kinder bis 16 Jahre)`) or an `ab` price stores
 * its cheapest tier, so the price lines are kept as the note too (#2083).
 */
class TheaterschiffPotsdamProductionPageScraper {
    fun scrape(document: Document): TheaterschiffPotsdamProduction? {
        val fields = labelledFields(document)
        if (fields.isEmpty()) return null
        val details = fields.entries.joinToString(" ") { (label, value) -> "$label $value" }
        val prices = parseLabelledPrices(details)
        return TheaterschiffPotsdamProduction(
            description = document.selectFirst(TEXT)?.descriptionText(),
            place = fields["Ort"],
            artists = creditsOf(fields["Künstler"]),
            prices = prices,
            priceNote =
                PRICE_LABELS
                    .mapNotNull { label -> fields[label]?.let { "$label: $it" } }
                    .joinToString(" · ")
                    .takeIf { prices.tieredPresale || prices.fromPrice }
                    .blankToNull(),
            doorsByStart =
                DOORS
                    .findAll(details)
                    .associate { match ->
                        val (startHour, startMinute, doorsHour, doorsMinute) = match.destructured
                        clock(startHour, startMinute) to clock(doorsHour, doorsMinute)
                    }
        )
    }

    /** Each heading's label, without its colon, to the text of the widgets up to the next heading. */
    private fun labelledFields(document: Document): Map<String, String> {
        val fields = linkedMapOf<String, String>()
        var label: String? = null
        document.select(WIDGETS).forEach { widget ->
            val text = widget.text().trim()
            if (widget.hasClass(HEADING)) {
                label = text.removeSuffix(":").trim().takeIf { it in LABELS }
            } else if (text.isNotEmpty()) {
                label?.let { fields.merge(it, text) { old, new -> "$old $new" } }
            }
        }
        return fields
    }

    private fun creditsOf(text: String?): List<ScrapedArtist> {
        val names =
            text
                ?.let { PERFORMERS.find(it)?.groupValues?.get(1) ?: it }
                ?.substringBefore("Foto:") ?: return emptyList()
        return names
            .replace(ROLE, " ")
            .replace(OTHERS, "")
            .split(NAME_SEPARATOR)
            .map { it.trim().trimEnd('.', ',').trim() }
            .filter { it.isNotBlank() && !isNonArtistName(it) }
            .distinct()
            .map { ScrapedArtist(it, ArtistRole.HEADLINER) }
    }

    private fun clock(
        hour: String,
        minute: String
    ): LocalTime = LocalTime.of(hour.toInt(), minute.toInt())

    private companion object {
        const val TEXT = ".elementor-widget-theme-post-content"
        const val HEADING = "elementor-widget-heading"
        const val WIDGETS = ".elementor-widget-heading, .elementor-widget-text-editor"
        val PRICE_LABELS = listOf("Vorverkauf", "Abendkasse")
        val LABELS = setOf("Künstler", "Termine", "Ort", "Beginn") + PRICE_LABELS

        val PERFORMERS = Regex("""(?:^|\s)(?:Von und mit|Mit|Lesung und Spiel):?\s+(.+)$""", RegexOption.IGNORE_CASE)
        val ROLE = Regex("""\([^)]*\)""")
        val OTHERS = Regex("""\s+(?:u\.\s?a\.?|und andere)\s*$""", RegexOption.IGNORE_CASE)
        val NAME_SEPARATOR = Regex("""\s*,\s*|\s+und\s+|\s+&\s+""")
        val DOORS = Regex("""(\d{1,2}):(\d{2})\s*Uhr\s*\(Einlass ab (\d{1,2}):(\d{2})""")
    }
}

/** What a showing's page adds to its row. */
data class TheaterschiffPotsdamProduction(
    val description: String?,
    val place: String?,
    val artists: List<ScrapedArtist>,
    val prices: LabelledPrices,
    val priceNote: String?,
    val doorsByStart: Map<LocalTime, LocalTime>
) {
    /** The row with the page's fields, or null for a showing at another house (EVENT_SCOPE.md §3.2). */
    fun applyTo(event: ScrapedEvent): ScrapedEvent? {
        if (place != null && !place.contains(HOUSE, ignoreCase = true)) return null
        return event.copy(
            description = description.blankToNull() ?: event.description,
            artists = artists.ifEmpty { event.artists },
            pricePresale = prices.presale ?: event.pricePresale,
            priceBoxOffice = prices.boxOffice ?: event.priceBoxOffice,
            priceNote = priceNote ?: event.priceNote,
            doorsTime = event.startTime?.let { doorsByStart[it] }?.takeIf { it < event.startTime }
        )
    }

    private companion object {
        const val HOUSE = "Theaterschiff"
    }
}
