package de.norm.events.scraper.berlinerensemble

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.textAt
import org.jsoup.nodes.Document
import java.net.URI

/** What a Berliner Ensemble production page adds: the opening text, the key visual and the `Besetzung`. */
data class BerlinerEnsembleProduction(
    val description: String?,
    val imageUrl: String?,
    val cast: List<ScrapedArtist> = emptyList()
) {
    /**
     * A reading or a concert bills its cast, else what the listing billed, plus a series host the title
     * names by surname. A play's cast are actors, so it bills nobody.
     */
    fun applyTo(event: ScrapedEvent): ScrapedEvent =
        event.copy(
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            artists = if (event.eventType in BILLING_TYPES) billed(event) else event.artists
        )

    private fun billed(event: ScrapedEvent): List<ScrapedArtist> {
        val acts = cast.ifEmpty { event.artists }
        val host = seriesHost(event.title, description ?: event.description)?.takeIf { name -> acts.none { it.name == name } }
        return listOfNotNull(host?.let { ScrapedArtist(name = it, titleDerived = true) }) + acts
    }

    companion object {
        private val BILLING_TYPES = setOf(EventType.READING.name, EventType.CONCERT.name)
        private val SERIES_HOST = Regex("""^(\p{Lu}\p{L}+) im Gespräch:""")

        /** `Friedman im Gespräch: …` names its host by surname, and the description writes the whole name (`Michel Friedman`). */
        fun seriesHost(
            title: String,
            description: String?
        ): String? {
            val surname = SERIES_HOST.find(title)?.groupValues?.get(1) ?: return null
            return Regex("""\b\p{Lu}\p{L}+\s+${Regex.escape(surname)}\b""").find(description.orEmpty())?.value
        }
    }
}

/**
 * Pure HTML parser for a production page (`/inszenierung/<slug>`). The first text in the
 * description panel is the production's own text; the magazine teasers below it are not.
 * The `Besetzung` panel (`#cast`) names a person per `li .s-h4` and the part below it (`.s-copy-l`);
 * a `Moderation` part is a guest. The `Regieteam` panel (`#team`) is not read.
 */
class BerlinerEnsembleProductionPageScraper {
    fun scrape(document: Document): BerlinerEnsembleProduction = BerlinerEnsembleProduction(description(document), image(document), cast(document))

    /**
     * The `og:image` as the page's own 1500 px rendition, else the `og:image` itself. The originals are
     * photographers' files of up to 13 MB, over the image fetch's byte cap, so they are never served
     * (#7263). A style URL needs the `itok` token Drupal signs it with, so it is read, not built.
     */
    fun image(document: Document): String? {
        val original = document.selectFirst("meta[property=og:image]")?.absUrl("content").blankToNull() ?: return null
        val path = original.substringAfter(FILES_PATH, missingDelimiterValue = "").ifEmpty { return original }
        val rendition = "$FILES_PATH$RENDITION_STYLE$path"
        return document
            .select("source[srcset], img[srcset]")
            .asSequence()
            .flatMap { it.attr("srcset").split(',') }
            .map { it.trim().substringBefore(' ') }
            .firstOrNull { it.substringBefore('?').let { url -> url.endsWith(rendition) || url.endsWith("$rendition.webp") } }
            ?.let { runCatching { URI(original).resolve(it).toString() }.getOrNull() }
            ?: original
    }

    fun description(document: Document): String? =
        document
            .selectFirst(".s-description-toggle__panel .s-text-long")
            ?.descriptionText()
            ?.replace(STRAY_PERIOD, "$1")
            .blankToNull()

    fun cast(document: Document): List<ScrapedArtist> =
        document
            .select("#cast li")
            .mapNotNull { person ->
                val name = person.textAt(".s-h4")?.replace(PARENTHESIS, "").blankToNull() ?: return@mapNotNull null
                val role = if (person.textAt(".s-copy-l") == MODERATION) ArtistRole.GUEST else ArtistRole.HEADLINER
                ScrapedArtist(name = name, role = role)
            }.distinctBy { it.name }

    private companion object {
        private const val MODERATION = "Moderation"
        private const val FILES_PATH = "/sites/default/files/"
        private const val RENDITION_STYLE = "styles/s_1500_auto/public/"

        /** A note after the name: `Bakr Khleifi (Live-Musik)`. */
        private val PARENTHESIS = Regex("""\s*\([^)]*\)""")

        /** A period typed again after a sentence's end, as `society. .` on the English Kellerloch page (event 20710). */
        private val STRAY_PERIOD = Regex("""([.!?])[\s\u00a0]+\.(?=[\s\u00a0]|$)""")
    }
}
