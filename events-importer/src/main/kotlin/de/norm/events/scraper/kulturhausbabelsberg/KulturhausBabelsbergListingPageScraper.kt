package de.norm.events.scraper.kulturhausbabelsberg

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.classifyByTitleKeyword
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.endOn
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseListing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for one page of the Contao event list on `/de/veranstaltungen/`. A card prints the title, a subtitle that
 * is either the format (`Konzert`, `Vernissage`, `Puppentheater (ab 3 Jahre)`, `Vortrag: …`) or a line about the night,
 * the regular and reduced price, the date, the clock range and the room. The event page's slug is the sourceId.
 *
 * The house's `Musikalische Soireen` are classical recitals by UdK students (EVENT_SCOPE.md §3.4), dropped here.
 */
class KulturhausBabelsbergListingPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(CARD)
            .parseListing(logger, "Kulturhaus Babelsberg card", url = baseUrl) { toScrapedEvent(it) }
            .filter(::inScope)

    private fun toScrapedEvent(card: Element): ScrapedEvent? {
        val url = card.selectFirst(LINK)?.absUrl("href")?.takeIf { it.startsWith("http") } ?: return null
        val slug =
            SLUG
                .find(url)
                ?.groupValues
                ?.get(1)
                ?.let { URLDecoder.decode(it, Charsets.UTF_8) } ?: return null
        val cleaned = cleanEventTitle(card.selectFirst(TITLE)?.text().orEmpty())
        val title = cleaned.text.blankToNull() ?: return null
        val subtitle = card.selectFirst(SUBTITLE)?.text().blankToNull()
        val meta = card.selectFirst(META)?.text().orEmpty()
        val date =
            DATE
                .find(
                    meta
                )?.let { runCatching { LocalDate.of(it.groupValues[3].toInt(), it.groupValues[2].toInt(), it.groupValues[1].toInt()) }.getOrNull() }
        if (date == null) {
            logger.warn { "Kulturhaus Babelsberg card '$title' ($url) has no parseable date, skipping" }
            return null
        }
        val clocks = CLOCK.findAll(meta).map { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.toList()
        val eventType = typeOf(title, subtitle)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = card.selectFirst(TEASER)?.text().blankToNull(),
            eventType = eventType,
            eventDate = date,
            startTime = clocks.getOrNull(0),
            endDate = clocks.getOrNull(1)?.let { endOn(date, clocks.getOrNull(0), it) },
            endTime = clocks.getOrNull(1),
            room =
                ROOM
                    .find(meta)
                    ?.groupValues
                    ?.get(1)
                    ?.trim(),
            imageUrl = card.selectFirst(IMAGE)?.absUrl("src")?.takeIf { it.startsWith("http") },
            sourceUrl = url,
            sourceId = "${EventSource.KULTURHAUS_BABELSBERG.sourceIdPrefix}$slug",
            pricePresale = euroAmounts(meta).firstOrNull(),
            free = FREE.containsMatchIn(meta),
            soldOut = cleaned.soldOut,
            artists = actsOf(title, subtitle, eventType)
        ).forChildrenIf(childrensShowPhrase(title, subtitle))
    }

    private fun inScope(event: ScrapedEvent): Boolean {
        if (!CLASSICAL.containsMatchIn(event.title)) return true
        logger.info { "Dropping Kulturhaus Babelsberg card '${event.title}' (${event.sourceId}): a classical recital" }
        return false
    }

    /**
     * The jazz series bills its guest after `feat.`, a concert its act after `mit` (`mit Harro Hübner und Überraschungsgast`),
     * and the reading salon its author in the subtitle (`Mit Andrea Maluga`).
     */
    private fun actsOf(
        title: String,
        subtitle: String?,
        eventType: String
    ): List<ScrapedArtist> {
        val name =
            when (eventType) {
                EventType.CONCERT.name -> (FEATURING.find(title) ?: TITLE_ACT.find(title))?.groupValues?.get(1)
                EventType.READING.name -> subtitle?.let { SUBTITLE_ACT.matchEntire(it) }?.groupValues?.get(1)
                else -> null
            }
        return listOfNotNull(name?.trim()?.blankToNull()?.let { ScrapedArtist(deshout(it), ArtistRole.HEADLINER) })
    }

    private companion object {
        const val CARD = ".mod_eventlist .event-kachel"
        const val LINK = "a[href]"
        const val TITLE = ".card-title"
        const val SUBTITLE = ".card-subtitle"
        const val TEASER = ".card-text.text-dark"
        const val META = "small.text-muted"
        const val IMAGE = "figure img[src]"

        val SLUG = Regex("""/veranstaltung/([^/?#]+)/?$""")
        val DATE = Regex("""\b(\d{1,2})\.(\d{1,2})\.(\d{4})\b""")
        val CLOCK = Regex("""\b(\d{1,2}):(\d{2})\b""")
        val ROOM = Regex("""Kulturhaus Babelsberg \(([^)]+)\)""")
        val FREE = Regex("""\bkostenlos\b""", RegexOption.IGNORE_CASE)
        val CLASSICAL = Regex("""\bMusikalische Soireen\b""", RegexOption.IGNORE_CASE)
        val FEATURING = Regex("""\bfeat\.?\s+(.+)$""", RegexOption.IGNORE_CASE)
        val TITLE_ACT = Regex("""\bmit\s+(.+?)(?:\s+und\s+Überraschungsgast)?$""", RegexOption.IGNORE_CASE)
        val SUBTITLE_ACT = Regex("""^Mit\s+(.+)$""")

        /** The house's own words for its formats, in the title or the subtitle. */
        val FORMATS =
            listOf(
                Regex("""\bPuppentheater\b|\bUnterhaltungsprogramm\b""", RegexOption.IGNORE_CASE) to EventType.SHOW.name,
                Regex("""\bImpro""", RegexOption.IGNORE_CASE) to EventType.COMEDY.name,
                Regex("""\bVortrag\b|\bLesesalon\b|\bLesung\b""", RegexOption.IGNORE_CASE) to EventType.READING.name
            )

        fun typeOf(
            title: String,
            subtitle: String?
        ): String =
            mapEventType(subtitle?.substringBefore(':')?.substringBefore(" (")?.trim())
                ?: FORMATS.firstOrNull { (words, _) -> words.containsMatchIn("$title ${subtitle.orEmpty()}") }?.second
                ?: classifyByTitleKeyword(title)
                ?: EventType.CONCERT.name
    }
}
