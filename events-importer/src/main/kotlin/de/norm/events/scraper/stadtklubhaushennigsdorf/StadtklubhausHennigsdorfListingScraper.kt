package de.norm.events.scraper.stadtklubhaushennigsdorf

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.parseGermanDayMonth
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.time.LocalDate

/**
 * Pure parser for the Hennigsdorf town calendar, filtered to the Stadtklubhaus (`vo=ID:1101.193.1`). Each `ul.result-list` item
 * links its event page and shows the title, the date (`19. Dezember 2026`, or `31. Dezember 2026 bis 01. Januar 2027`), a
 * teaser and a picture. The featured `Veranstaltungstipp` above the list is not read: it repeats a listed event.
 *
 * A row is keyed by the page's `FID`, which picks the event whatever the page's slug: the ten `Tanztee 2027` dates share one
 * slug. The music school's pupil concerts are out of scope, as the Kulturhaus Babelsberg's student recitals are (EVENT_SCOPE.md §3.4).
 */
class StadtklubhausHennigsdorfListingScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> =
        document
            .select("ul.result-list > li > a[href]")
            .parseListing(logger, "a Stadtklubhaus Hennigsdorf calendar item", url = sourceUrl) { parseItem(it, sourceUrl) }

    private fun parseItem(
        item: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val title =
            item
                .selectFirst("h3.list-title")
                ?.text()
                ?.collapseWhitespace()
                ?.blankToNull() ?: return null
        if (isOutOfScope(title)) {
            logger.debug { "Stadtklubhaus Hennigsdorf '$title' is a music school concert, skipping" }
            return null
        }
        val fid = FID.find(item.attr("href"))?.groupValues?.get(1) ?: return null
        val dates = germanDates(item.selectFirst("p.date")?.text().orEmpty())
        val date = dates.firstOrNull()
        if (date == null) {
            logger.warn { "Stadtklubhaus Hennigsdorf '$title' has no readable date, skipping" }
            return null
        }
        val teaser =
            item
                .select("div.list-text > p:not(.date)")
                .text()
                .collapseWhitespace()
                .blankToNull()
        val type = eventTypeOf(title, teaser)
        return ScrapedEvent(
            title = title,
            description = teaser,
            eventType = type ?: FALLBACK_TYPE,
            typeIsFallback = type == null,
            eventDate = date,
            endDate = dates.getOrNull(1)?.takeIf { it.isAfter(date) },
            imageUrl =
                item
                    .selectFirst("[style*=background-image]")
                    ?.attr("style")
                    ?.let { BACKGROUND_URL.find(it)?.groupValues?.get(1) }
                    ?.let { resolveUrl(sourceUrl, it) },
            sourceUrl = eventPageUrl(item.absUrl("href"), fid),
            sourceId = EventSource.STADTKLUBHAUS_HENNIGSDORF.sourceIdPrefix + fid
        )
    }

    companion object {
        private val FID = Regex("""[?&]FID=([\d.]+)""")
        private val BACKGROUND_URL = Regex("""url\(['"]?([^'")]+)""")
        private val GERMAN_DATE = Regex("""(?<day>\d{1,2})\.\s*(?<month>\p{L}+)\s+(?<year>\d{4})""")
        private val MUSIC_SCHOOL = Regex("""\bMusikschul""", RegexOption.IGNORE_CASE)

        /** The event types the title and text name, in the order they decide: a New Year's Eve party with a live band is a party. */
        private val TYPES =
            listOf(
                Regex("""\bparty\b|silvester|tanztee|\bdisco\b""", RegexOption.IGNORE_CASE) to EventType.PARTY.name,
                Regex("""comedy|lachnacht|kabarett|sketch""", RegexOption.IGNORE_CASE) to EventType.COMEDY.name,
                Regex("""theater|musical|festspiele|\bshow\b""", RegexOption.IGNORE_CASE) to EventType.SHOW.name,
                Regex("""konzert|tribute|\bband\b|\brock\b""", RegexOption.IGNORE_CASE) to EventType.CONCERT.name,
                Regex("""\blesung\b|\bvortrag\b""", RegexOption.IGNORE_CASE) to EventType.READING.name
            )

        /** The type a stage night falls back to: the house books theatre, comedy and tribute shows. */
        val FALLBACK_TYPE = EventType.SHOW.name

        /** The type the [title] names, else the one the [text] names, or null when neither names one. */
        fun eventTypeOf(
            title: String,
            text: String?
        ): String? = typeIn(title) ?: text?.let(::typeIn)

        private fun typeIn(text: String): String? = TYPES.firstOrNull { (pattern, _) -> pattern.containsMatchIn(text) }?.second

        /** A music school concert, by its title: `Neujahrskonzert | Musikschule Hennigsdorf`, and the typo `Musikschulke`. */
        fun isOutOfScope(title: String): Boolean = MUSIC_SCHOOL.containsMatchIn(title)

        /** Every `19. Dezember 2026` in [text], in order. */
        fun germanDates(text: String): List<LocalDate> =
            GERMAN_DATE
                .findAll(text)
                .mapNotNull { m ->
                    val (day, month, year) = m.destructured
                    parseGermanDayMonth(day, month)?.atYear(year.toInt())
                }.toList()

        /** The event page without the calendar's filter parameters: the `FID` alone picks the event. */
        fun eventPageUrl(
            href: String,
            fid: String
        ): String = URI(href).let { "${it.scheme}://${it.host}${it.rawPath}?ModID=11&FID=$fid" }
    }
}
