package de.norm.events.scraper.theaterjaro

import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.endOn
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * What a Theater JARO play page (`/stuecke/<slug>/`) adds to each of its performances: the `h4` under the title as the
 * subtitle (`Ein Theaterstück für Kinder von 3 – 8 Jahren`), the text under `Aus dem Inhalt`, the photo, and the
 * running time (`Dauer: 55 Minuten`), from which the end follows. A newer page puts the photo in a `div.featureImage`
 * and splits the text with bold `h4` subheadings, which stay in it; a plain `h4` starts the next section. The photo is
 * a ProcessWire size variant (`.350x0.jpg`); the original beside it is served too.
 */
class TheaterJaroPlayPage(
    private val subtitle: String?,
    private val description: String?,
    private val imageUrl: String?,
    private val minutes: Long?
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent {
        val end = event.startTime?.let { start -> minutes?.let(start::plusMinutes) }
        return event.copy(
            subtitle = subtitle ?: event.subtitle,
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            endDate = end?.let { endOn(event.eventDate, event.startTime, it) } ?: event.endDate,
            endTime = end ?: event.endTime
        )
    }

    companion object {
        fun parse(document: Document): TheaterJaroPlayPage? {
            val main = document.selectFirst("main#main") ?: return null
            val subtitle = main.selectFirst("h1 + h4")?.text().blankToNull()
            val image =
                main
                    .selectFirst(":scope > img[src], :scope > div.featureImage img[src]")
                    ?.absUrl("src")
                    .blankToNull()
                    ?.replace(SIZE_VARIANT, "")
            return TheaterJaroPlayPage(
                subtitle = subtitle,
                description = section(main, "Aus dem Inhalt"),
                imageUrl = image,
                minutes =
                    DURATION
                        .find(main.text())
                        ?.groupValues
                        ?.get(1)
                        ?.toLong()
            )
        }

        /** The elements between the `h4` named [heading] and the next plain `h4`, as one description, less a bare `Inhalt` subheading. */
        private fun section(
            main: Element,
            heading: String
        ): String? {
            val start = main.select(":scope > h4").firstOrNull { it.text().trim() == heading } ?: return null
            val body = Element("div")
            generateSequence(start.nextElementSibling()) { it.nextElementSibling() }
                .takeWhile { !(it.normalName() == "h4" && it.selectFirst("strong") == null) }
                .filterNot { it.normalName() == "h4" && it.text().trim() == "Inhalt" }
                .forEach { body.appendChild(it.clone()) }
            return body.descriptionText()
        }

        private val DURATION = Regex("""Dauer:\s*(\d{1,3})\s*Min""")
        private val SIZE_VARIANT = Regex("""\.\d+x\d+(?:-[\w-]+)?(?=\.\w+$)""")
    }
}
