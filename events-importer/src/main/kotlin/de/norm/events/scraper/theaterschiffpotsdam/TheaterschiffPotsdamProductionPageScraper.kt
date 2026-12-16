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
 * One production page under `/repertoire-2/`, shared by every date of its run: the full text, the credits line
 * (`Mit: …`, `Von und mit …`, `Lesung und Spiel: …`), the place, the prices and a doors time per start
 * (`19:30 Uhr (Einlass ab 18:30 Uhr)`). The run's dates are prose (`19./20.02. & 26./27.02.`), so the listing keeps them.
 */
class TheaterschiffPotsdamProductionPageScraper {
    fun scrape(document: Document): TheaterschiffPotsdamProduction? {
        val details = document.selectFirst(DETAILS) ?: return null
        val detailText = details.text()
        return TheaterschiffPotsdamProduction(
            description = document.selectFirst(TEXT)?.descriptionText(),
            place =
                PLACE
                    .find(detailText)
                    ?.groupValues
                    ?.get(1)
                    ?.trim(),
            artists = creditsOf(detailText.substringBefore("Termin")),
            prices = parseLabelledPrices(detailText),
            doorsByStart =
                DOORS
                    .findAll(detailText)
                    .associate { match ->
                        val (startHour, startMinute, doorsHour, doorsMinute) = match.destructured
                        clock(startHour, startMinute) to clock(doorsHour, doorsMinute)
                    }
        )
    }

    private fun creditsOf(text: String): List<ScrapedArtist> {
        val names =
            CREDITS
                .find(text)
                ?.groupValues
                ?.get(1)
                ?.substringBefore("Foto:") ?: return emptyList()
        return names
            .replace(ROLE, " ")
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
        const val TEXT = "[id^=span-71-]"
        const val DETAILS = "[id^=span-76-]"

        val PLACE = Regex("""\bOrt:\s*(.+?)(?=\s+Tickets\b|\s+Ticketlink\b|$)""")
        val CREDITS = Regex("""^\s*(?:Mit:?|Von und mit|Lesung und Spiel:)\s*(.+)$""", RegexOption.IGNORE_CASE)
        val ROLE = Regex("""\([^)]*\)""")
        val NAME_SEPARATOR = Regex("""\s*,\s*|\s+und\s+|\s+&\s+""")
        val DOORS = Regex("""(\d{1,2}):(\d{2})\s*Uhr\s*\(Einlass ab (\d{1,2}):(\d{2})""")
    }
}

/** What a production page adds to each of its dates. */
data class TheaterschiffPotsdamProduction(
    val description: String?,
    val place: String?,
    val artists: List<ScrapedArtist>,
    val prices: LabelledPrices,
    val doorsByStart: Map<LocalTime, LocalTime>
) {
    /** The row with the page's fields, or null for a run played at another house (EVENT_SCOPE.md §3.2). */
    fun applyTo(event: ScrapedEvent): ScrapedEvent? {
        if (place != null && !place.contains(HOUSE, ignoreCase = true)) return null
        return event.copy(
            description = description.blankToNull() ?: event.description,
            artists = artists.ifEmpty { event.artists },
            pricePresale = prices.presale ?: event.pricePresale,
            priceBoxOffice = prices.boxOffice ?: event.priceBoxOffice,
            doorsTime = event.startTime?.let { doorsByStart[it] }?.takeIf { it < event.startTime }
        )
    }

    private companion object {
        const val HOUSE = "Theaterschiff"
    }
}
