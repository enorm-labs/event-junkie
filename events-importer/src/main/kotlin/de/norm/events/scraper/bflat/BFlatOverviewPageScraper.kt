package de.norm.events.scraper.bflat

import de.norm.events.common.BERLIN
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.endOn
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.lazyImgSrcAt
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Clock
import java.time.LocalDate

/**
 * Pure parser for B-Flat's Squarespace events page, which lists the upcoming concerts and then the past ones.
 *
 * - **Each upcoming `article` holds the title, the ISO date, the start and end time and the image.** The style, the doors
 *   time, the blurb and the price are on the event page only ([BFlatEventPageScraper]).
 * - **The "upcoming" list can still hold the last two nights**, so a past date is dropped here, before its page is read.
 * - **The title's act comes before a programme name**, `Jacqueline Boulanger & Band - “Reach out”`. A jam session or a
 *   tribute names a format or an honoree, so its musicians come from the event page's line-up.
 * - **A leader's band with a name in capitals is billed by that name**, `Emily Intsiful Band DENIM` as `DENIM` (event 22452).
 */
class BFlatOverviewPageScraper(
    private val clock: Clock = Clock.system(BERLIN)
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val today = LocalDate.now(clock)
        return document
            .select("article.eventlist-event--upcoming")
            .parseListing(logger, "a B-Flat upcoming event", url = sourceUrl) { article -> parseArticle(article, sourceUrl) }
            .filterNot { it.eventDate.isBefore(today) }
    }

    private fun parseArticle(
        article: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val link = article.selectFirst("a.eventlist-title-link[href]") ?: error("No event link found")
        val cleanedTitle = cleanEventTitle(link.text())
        val title = cleanedTitle.text
        if (title.isBlank()) {
            logger.warn { "B-Flat event on $sourceUrl has no title, skipping" }
            return null
        }
        val eventDate = article.attrAt("time.event-date", "datetime")?.let(::parseIsoDate)
        if (eventDate == null) {
            logger.warn { "No parseable date for B-Flat event '$title', skipping" }
            return null
        }
        val url = link.absUrl("href").ifEmpty { error("No absolute event URL for '$title' on $sourceUrl") }
        val eventType = inferConcertVenueType(title)
        val startTime = parseTime(article.textAt("time.event-time-localized-start"))
        val endTime = parseTime(article.textAt("time.event-time-localized-end"))

        return ScrapedEvent(
            title = title,
            eventType = eventType,
            eventDate = eventDate,
            startTime = startTime,
            endDate = endTime?.let { endOn(eventDate, startTime, it) },
            endTime = endTime,
            imageUrl = article.lazyImgSrcAt("img[data-src]"),
            sourceUrl = url,
            sourceId = "${EventSource.B_FLAT.sourceIdPrefix}${extractEventSlug(url)}",
            soldOut = cleanedTitle.soldOut,
            artists = if (namesNoAct(title)) emptyList() else buildArtistsForEventType(actOf(title), null, eventType)
        )
    }

    /**
     * The act before a programme name, `… & Band - “Reach out”`, without the band's countries or a guest's instrument:
     * `Ilona Damięcka Quartet /PL, F, BR`, `Tight Lines feat. Mette Nadja (voc)`. A possessive names the leader,
     * `James Crutchfield’s „The Joe Henderson Project“`, and a house band `present`s its guest. A `Large Ensemble` before
     * the name says what the act is (`Large Ensemble Big Mama Society`, event 22461).
     */
    private fun actOf(title: String): String {
        val act = title.split(PROGRAMME_SEPARATOR, limit = 2).first()
        val leader = POSSESSIVE.find(act)?.groupValues?.get(1) ?: NAMED_BAND.matchEntire(act.trim())?.groupValues?.get(1) ?: act
        return leader
            .replace(COUNTRIES, "")
            .replace(INSTRUMENT, "")
            .replace(PRESENTS, " feat. ")
            .replace(QUOTES, "")
            .replace(ENSEMBLE_LABEL, "")
            .trim()
    }

    private companion object {
        val PROGRAMME_SEPARATOR = Regex("""\s+[-–]\s+|[.…]*\s*\bplays\s+""", RegexOption.IGNORE_CASE)
        val POSSESSIVE = Regex("""^(.+?)[’']s\s""")

        /** `Tamara Lukasheva Band ZAKOHANA`: the leader, then the band's own name in capitals. */
        val NAMED_BAND = Regex("""\p{Lu}\p{Ll}.*\sBand\s+(\p{Lu}{4,})""")
        val ENSEMBLE_LABEL = Regex("""^Large\s+Ensemble\s+(?=\p{Lu})""")
        val COUNTRIES = Regex("""\s*(?:/\s*\p{Lu}{1,3}(?:\s*,\s*\p{Lu}{1,3})*|\(\p{Lu}{2,3}\))\s*$""")
        val INSTRUMENT = Regex("""\s*\(\p{Ll}[\p{Ll}., ]{0,15}\)""")
        val PRESENTS = Regex("""\s+presents?\s+""", RegexOption.IGNORE_CASE)
        val QUOTES = Regex("""[„“”"]""")

        /** `Robins Nest - Jamsession`, `Fuasi's Tribute To The Jazz Crusaders & Beyond`, `Kenny Burrell – Midnight Blue: A Tribute`. */
        private val NO_ACT = Regex("""jam\s*session|tribute""", RegexOption.IGNORE_CASE)

        fun namesNoAct(title: String): Boolean = NO_ACT.containsMatchIn(title)
    }
}
