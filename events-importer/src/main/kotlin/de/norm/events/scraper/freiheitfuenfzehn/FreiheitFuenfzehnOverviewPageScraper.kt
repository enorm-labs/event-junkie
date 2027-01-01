package de.norm.events.scraper.freiheitfuenfzehn

import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.inferVenueFormatType
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseGermanMonthAbbreviation
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Pure parser for the `/kulturwelt` programme. Each night is a `.event-list__item` with the day, a
 * `Sa · Jan 2027` line, the title, doors, start and prices.
 *
 * A night of a series links a dated page (`/kulturwelt/poetry-slam/2027-03-18-19-00`), a single night an undated one
 * (`/kulturwelt/jailbreakers`). The site names no category. So a night is typed by its title, and then by its link: an
 * undated page is a band's concert, a dated one a party of the house.
 */
class FreiheitFuenfzehnOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> =
        document.select(".event-list__item").parseListing(logger, "a freiheit fünfzehn night", url = sourceUrl) { parseNight(it, sourceUrl) }

    private fun parseNight(
        item: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val title = item.textAt(".event__info-title h3") ?: error("No title found")
        if (NOT_PROGRAMME.containsMatchIn(title)) return null
        val href = item.hrefAt(".event__info-title h3 a[href]") ?: error("No event link found for '$title'")
        val date = parseDate(item)
        if (date == null) {
            logger.warn { "No parseable date for freiheit fünfzehn night '$title', skipping" }
            return null
        }
        val url = resolveUrl(sourceUrl, href)
        val slug = extractEventSlug(url, EVENT_PATH)
        val cued = inferVenueFormatType(title, null, VENUE_FORMATS).takeUnless { it == EventType.OTHER.name && !HOUSE_EVENING.containsMatchIn(title) }
        val eventType = cued ?: if (DATED_PAGE.containsMatchIn(slug)) EventType.PARTY.name else EventType.CONCERT.name
        val subtitle = item.textAt(".event__info-title p")
        val times = item.textAt(".event-info__times")
        val prices = readPrices(item)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            eventType = eventType,
            typeIsFallback = cued == null,
            eventDate = date,
            doorsTime = labelledClock(times, DOORS_LABELS),
            startTime = labelledClock(times, START_LABELS),
            imageUrl = item.imgSrcAt(".event__poster img")?.replace(RESIZED_IMAGE, "."),
            sourceUrl = url,
            sourceId = "${EventSource.FREIHEIT_FUENFZEHN.sourceIdPrefix}${slug.replace('/', '-')}",
            ticketUrl = item.hrefAt("a.button-primary[href]:contains(Tickets)"),
            pricePresale = prices.presale,
            priceBoxOffice = prices.boxOffice,
            priceNote = prices.note,
            free = detectFree(prices.presale, prices.boxOffice, subtitle),
            artists = buildArtistsForEventType(title, null, eventType)
        )
    }

    /** The day and the `Sa · Jan 2027` line beside it. The site spells some months out (`Juni`), so a month is read by its first three letters. */
    private fun parseDate(item: Element): LocalDate? {
        val day = item.textAt(".event-meta-date__day")?.toIntOrNull() ?: return null
        val line = item.textAt(".event-meta-date__month").orEmpty()
        val (weekday, monthName, year) = MONTH_LINE.find(line)?.destructured ?: return null
        val month = parseGermanMonthAbbreviation(monthName.take(MONTH_LETTERS)) ?: return null
        val date = dateOrNull { LocalDate.of(year.toInt(), month, day) } ?: return null
        return dateCheckedAgainstWeekday(date, parseGermanWeekdayAbbreviation(weekday), "$day $line")
    }

    /** Each price is a `<span>` whose `abbr[title]` names it. A combination ticket is a note, because it pays for a second night. */
    private fun readPrices(item: Element): Prices {
        val byLabel =
            item.select(".event-info__costs .event-info__values > span").associate { price ->
                val label = price.selectFirst("abbr[title]")?.attr("title").orEmpty()
                label to euroAmounts(price.clone().apply { select("sup").remove() }.text()).firstOrNull()
            }
        val combined = byLabel[COMBINED_LABEL]
        return Prices(byLabel["Vorverkauf"], byLabel["Abendkasse"], combined?.let { "$COMBINED_LABEL: ${it.toPlainString()} €" })
    }

    private class Prices(
        val presale: BigDecimal?,
        val boxOffice: BigDecimal?,
        val note: String?
    )

    private companion object {
        const val EVENT_PATH = "/kulturwelt/"
        const val MONTH_LETTERS = 3
        const val COMBINED_LABEL = "Kombi-Ticket"

        val MONTH_LINE = Regex("""(\p{L}{2})\s*·\s*(\p{L}+)\.?\s+(\d{4})""")

        /** The date and time that close a series night's page path. */
        val DATED_PAGE = Regex("""/\d{4}-\d{2}-\d{2}""")

        /** The width in a resized picture's name, `schlager-linkpost-721x.webp`; the name without it is the original. */
        val RESIZED_IMAGE = Regex("""-\d+x\d*\.(?=\w+$)""")

        /** Nobody performs: the guests burn their Christmas trees, compete at beer pong or shop at a market. */
        val NOT_PROGRAMME = Regex("""baum-?\s?verbrennen|bier-?pong|markt\b""", RegexOption.IGNORE_CASE)

        /** An evening in the garden with no stage act, which is no concert although its page is undated. */
        val HOUSE_EVENING = Regex("""\bim biergarten\b""", RegexOption.IGNORE_CASE)

        /** The house's own names for its formats, from the programme and its site index (`/llms.txt`). */
        val VENUE_FORMATS =
            linkedMapOf(
                "raten im garten" to EventType.QUIZ.name,
                "bingo" to EventType.QUIZ.name,
                "super bowl" to EventType.SCREENING.name,
                "kinosommer" to EventType.SCREENING.name,
                "das stück" to EventType.SHOW.name,
                "lounge" to EventType.PARTY.name
            )
    }
}
