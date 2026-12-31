package de.norm.events.scraper.leopoldbloom

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.dateOrNull
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.hasSoldOutMarker
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.selectWithSelf
import de.norm.events.scraper.stripSoldOutMarker
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.Month

/**
 * Pure parser for the `Concerts` section of the Leopold Bloom one-pager, a hand-written list of `<p>` lines such as
 * `January 11th 2027: Heinrich Köbberling Trio – neo bop, post bop`, each followed by its Eventim Light link.
 *
 * The site keeps past nights and comments out their links, so a comment is skipped like the browser skips it. A line
 * can name two nights, `October 18 | 19 2026`, and repeat its year, `December 19 2026: 2026:`. A lower-case tail after
 * the dash is the genre. A sold-out night gains a note, `– Sold out | ausverkauft`, which comes off before anything else
 * is read, so the night keeps its `sourceId` (#7815). A page without the section fails the run, since an empty month keeps the heading.
 */
class LeopoldBloomOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val section =
            checkNotNull(document.select("section").firstOrNull { it.selectFirst("h2")?.text()?.trim() == "Concerts" }) {
                "No 'Concerts' section on the Leopold Bloom page (title '${document.title()}') — not the programme"
            }
        val lines = section.select("p").filter { MONTH_LEAD.containsMatchIn(it.text()) }
        return lines.parseListing(logger, "Leopold Bloom concert line", url = baseUrl) { parseLine(it, baseUrl) }.flatten()
    }

    private fun parseLine(
        line: Element,
        baseUrl: String
    ): List<ScrapedEvent>? {
        val text = line.text().trim()
        val match = DATE_LINE.matchEntire(text)
        val month = match?.let { monthOf(it.groupValues[1]) }
        if (match == null || month == null) {
            logger.warn { "Leopold Bloom line '$text' has no readable date, skipping" }
            return null
        }
        val (_, firstDay, moreDays, year, printedBill) = match.destructured
        val dates =
            (listOf(firstDay) + DAY.findAll(moreDays).map { it.value })
                .mapNotNull { day -> dateOrNull { LocalDate.of(year.toInt(), month, day.toInt()) } }
        if (dates.isEmpty()) {
            logger.warn { "Leopold Bloom line '$text' names no real day, skipping" }
            return null
        }
        // Once per language: the shared marker reads one half of `Sold out | ausverkauft` at a time.
        val bill = stripSoldOutMarker(stripSoldOutMarker(printedBill))
        val genreTail = GENRE_TAIL.find(bill)
        val billed = genreTail?.let { bill.substring(0, it.range.first) }?.trim() ?: bill.trim()
        val guest = GUEST_CLAUSE.find(billed)
        val title = guest?.let { billed.substring(0, it.range.first) }?.trim() ?: billed
        val subtitle = guest?.groupValues?.get(1)?.trim()
        val eventType = inferConcertVenueType(title, subtitle, VENUE_KEYWORDS)
        val ticketUrl = ticketLinkAfter(line)
        val artists =
            buildArtistsForEventType(title.replace(DAY_OF_RUN, ""), subtitle, eventType)
                .map { it.copy(name = it.name.replace(INSTRUMENT, "")) }
                .filterNot { NEW_YEARS_EVE.matches(it.name) }
        return dates.map { date ->
            ScrapedEvent(
                title = title,
                subtitle = subtitle,
                eventType = eventType,
                eventDate = date,
                sourceUrl = baseUrl,
                sourceId = EventSource.LEOPOLD_BLOOM.dateTitleId(date, title),
                ticketUrl = ticketUrl,
                soldOut = hasSoldOutMarker(printedBill),
                genre = genreTail?.groupValues?.get(1),
                artists = artists
            )
        }
    }

    /** The first Eventim Light link between this line and the next dated one, which an unclosed tag can nest deeper. */
    private fun ticketLinkAfter(line: Element): String? =
        line
            .nextElementSiblings()
            .takeWhile { sibling -> sibling.selectWithSelf("p").none { MONTH_LEAD.containsMatchIn(it.text()) } }
            .firstNotNullOfOrNull { sibling ->
                sibling
                    .select("a[href*=eventim-light.com]")
                    .firstOrNull()
                    ?.absUrl("href")
                    ?.takeIf { it.isNotBlank() }
            }

    private fun monthOf(name: String): Month? = Month.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private companion object {
        /** A line that opens with a spelled-out month and a day number: a dated night, readable or not. */
        val MONTH_LEAD = Regex("""^\s*(?:${Month.entries.joinToString("|") { it.name }})\s+\d""", RegexOption.IGNORE_CASE)

        /** `<Month> <day>[st] [| <day>…] <year>: [<year>:] <bill>`. */
        val DATE_LINE = Regex("""^(\p{L}+)\s+(\d{1,2})(?:st|nd|rd|th)?((?:\s*[|&/,]\s*\d{1,2}(?:st|nd|rd|th)?)*)\s+(\d{4})\s*:\s*(?:\d{4}\s*:\s*)?(.+)$""")

        val DAY = Regex("""\d{1,2}""")

        /** `, special guest: Davida Dayle (vocals)`: the guest goes to the subtitle, where the support reader finds it. */
        val GUEST_CLAUSE = Regex(""",\s*(special\s+guests?\s*:.+)$""", RegexOption.IGNORE_CASE)

        /** `– day 1` of a run: part of the title, not of the act. */
        val DAY_OF_RUN = Regex("""\s+[–—-]\s+day\s+\d+\s*$""", RegexOption.IGNORE_CASE)

        /** `Davida Dayle (vocals)`: the instrument after a guest's name. */
        val INSTRUMENT = Regex("""\s*\(\p{Ll}[\p{Ll} ,&]*\)\s*$""")

        /** `New Years Eve Special`: the night's name, not an act. */
        val NEW_YEARS_EVE = Regex("""new\s+year['’]?s?\s+eve(?:\s+(?:special|party|concert))?""", RegexOption.IGNORE_CASE)

        /** The `Literatur Lounge`, a spoken-word open stage. */
        val VENUE_KEYWORDS = mapOf("literatur" to EventType.READING.name)

        /** `– fado jazz, world music`: lower-case words and commas only, so `– day 1` stays in the title. */
        val GENRE_TAIL = Regex("""\s+[–—-]\s+([a-z][a-z ,]*[a-z])\s*$""")
    }
}
