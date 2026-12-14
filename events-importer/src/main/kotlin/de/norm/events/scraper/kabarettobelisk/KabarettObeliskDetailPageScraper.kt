package de.norm.events.scraper.kabarettobelisk

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.RESERVIX_EVENT_ID
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.textAt
import de.norm.events.scraper.textLines
import org.jsoup.nodes.Document

/**
 * Pure parser for one Reservix event page, `/tickets-<slug>/e<id>`: the blurb, the start and the
 * shop's "Tickets ab … €", the cheapest online ticket, fees included. The blurb keeps the venue's
 * own line breaks. The billing is the listing's, so the title here is only the page's `h1`, and the
 * artists are the cast the blurb names in capitals ([obeliskBlurbCast]), for a show the listing bills nobody for.
 */
class KabarettObeliskDetailPageScraper {
    fun scrape(
        document: Document,
        url: String
    ): ScrapedEvent? {
        val id = RESERVIX_EVENT_ID.find(url)?.groupValues?.get(1)
        val title = document.textAt("h1")
        val dateTime = document.selectFirst("time.c-event-date[datetime]")?.attr("datetime").orEmpty()
        val date = parseIsoDate(dateTime)
        if (id == null || title == null || date == null) return null
        val blurb =
            document
                .selectFirst(".c-compact-info__event-text .c-text__paragraph")
                ?.textLines(keepBlankLines = true)
                .orEmpty()
                .joinToString("\n")
                .replace(BLANK_LINES, "\n\n")
                .trim()
        return ScrapedEvent(
            title = title,
            description = blurb.ifEmpty { null },
            eventDate = date,
            startTime = parseClockPrefix(dateTime.substringAfter("T")),
            imageUrl = document.imgSrcAt(".c-ticket-fan img"),
            sourceUrl = url,
            sourceId = "${EventSource.KABARETT_OBELISK.sourceIdPrefix}$id",
            ticketUrl = url,
            pricePresale = parsePriceValue(document.textAt(".c-ticket-fan__price-info")),
            artists = obeliskBlurbCast(blurb).map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
        )
    }

    private companion object {
        val BLANK_LINES = Regex("""\n{3,}""")
    }
}

/**
 * The cast an ensemble show's blurb names in capitals, as a list: `Dafür sorgen BELLA LIERE, ANDREAS ZIEGER, HELMUT FENSCH und
 * der Zaubermeister CHRISTIAN DE LA MOTTE.` A line in capitals throughout is a heading, and a name in capitals alone is a show
 * or the house (`das POTSDAMER KABARETT macht`), so only two names or more joined by a comma or `und` count.
 */
internal fun obeliskBlurbCast(blurb: String): List<String> =
    blurb
        .lines()
        .filter { line -> line.any { it.isLowerCase() } }
        .flatMap { line -> CAST_LIST.findAll(line).flatMap { list -> CAPITALS_NAME.findAll(list.value).map { it.value } } }
        .map(::castName)
        .filterNot(::isNonArtistName)
        .distinct()

/** `CHRISTIAN DE LA MOTTE` to `Christian de la Motte`: a particle after the first name stays small. */
private fun castName(shouted: String): String =
    deshout(shouted)
        .split(' ')
        .mapIndexed { index, word -> if (index > 0 && word.lowercase() in PARTICLES) word.lowercase() else word }
        .joinToString(" ")

/** Two to four words in capitals, each of two letters or more. */
private const val NAME = """\p{Lu}[\p{Lu}'-]+(?:[ \u00A0]+\p{Lu}[\p{Lu}'-]+){1,3}"""

/** A comma, or `und` with an optional role between it and the name: `und der Zaubermeister`. */
private const val JOIN = """(?:,\s*|\s+(?:und|&)\s+(?:(?:der|die)\s+\p{Lu}\p{Ll}+\s+)?)"""

private val CAPITALS_NAME = Regex(NAME)

private val CAST_LIST = Regex("""(?<![\p{L}'-])$NAME(?:$JOIN$NAME)+(?![\p{L}'-])""")

private val PARTICLES = setOf("de", "la", "le", "von", "van", "der", "zu", "di", "del")
