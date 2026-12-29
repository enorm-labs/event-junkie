package de.norm.events.scraper.stachelschweine

import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stripAcademicTitle
import org.jsoup.nodes.Document

/** What a Stachelschweine programme page adds to its performances: the text, the first photo, the cast and whether it is a podcast. */
data class StachelschweineProgramme(
    val description: String?,
    val imageUrl: String?,
    val cast: List<ScrapedArtist> = emptyList(),
    val podcast: Boolean = false
)

/**
 * Pure HTML parser for a Stachelschweine programme page (`/programm-details/<slug>`), which every
 * performance of the programme shares. The text is the `.content-text` paragraphs, the photo the first
 * `.content-image`, a header or a slider's first slide: the lightbox's full size where it links one, as the `img` can be a resized copy.
 *
 * The cast is the `Auf der Bühne` row of the credits table. A live podcast's guests stand in a
 * `Special Guests` row and change from date to date, so they stay in the text and are not billed.
 */
class StachelschweineProgrammPageScraper {
    fun scrape(document: Document): StachelschweineProgramme {
        val reader = document.selectFirst(".mod_eventreader .event")
        val onStage =
            reader
                ?.select(".content-table tr")
                ?.firstOrNull { it.selectFirst("td")?.text()?.trim() == ON_STAGE }
                ?.select("td")
                ?.getOrNull(1)
                ?.text()
        return StachelschweineProgramme(
            description =
                reader
                    ?.select(".content-text .rte > p")
                    ?.mapNotNull { it.descriptionText() }
                    ?.joinToString("\n\n")
                    ?.ifBlank { null },
            imageUrl =
                (reader?.selectFirst(".content-image a[data-lightbox][href]")?.absUrl("href") ?: reader?.selectFirst(".content-image img[src]")?.absUrl("src"))
                    ?.ifEmpty { null },
            cast = onStage?.let(::castOf).orEmpty(),
            podcast = reader?.selectFirst("h1")?.text()?.let(PODCAST::containsMatchIn) == true
        )
    }

    /** `Constantin Moll, Bianca Waechter, Jessica von Wehner`; `Prof. Dr. Karl-Rudolf Korte und Dennis Rink, Chefredakteur der VRM`. */
    private fun castOf(line: String): List<ScrapedArtist> =
        line
            .split(',')
            .map { it.trim() }
            .filterNot { it.isEmpty() || ROLE_APPOSITIVE.containsMatchIn(it) }
            .flatMap(::splitSegmentOnConjunctions)
            .map(::stripAcademicTitle)
            .filterNot { it.isEmpty() || isNonArtistName(it) }
            .distinct()
            .map { ScrapedArtist(name = it) }

    private companion object {
        const val ON_STAGE = "Auf der Bühne"
        val PODCAST = Regex("""(?<!\p{L})podcast(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** A job title after a name, `Chefredakteur der VRM`: one word, then an article. */
        val ROLE_APPOSITIVE = Regex("""^\p{Lu}\p{Ll}+\s+(?:der|des)\s""")
    }
}
