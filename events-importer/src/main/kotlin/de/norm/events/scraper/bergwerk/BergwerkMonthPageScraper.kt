package de.norm.events.scraper.bergwerk

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseGermanShortDate
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTitleStatus
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.stripTitleStatusMarker
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Parser for one Bergwerk month page (`/veranstaltungen/dezember-2026/`). The Jimdo builder hashes every class, so a
 * night is a `static-text-element` block whose lines open with the title, a `mit <DJ>` line and `Fr 04.12.26, 20 Uhr`.
 * Its poster and button sit in the widest ancestor that holds no other text block. A night at another address
 * ([heldElsewhere]) and the PAINTWERK painting evening ([PARTICIPATION]) are dropped.
 */
class BergwerkMonthPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val blocks = document.select("[data-testid=static-page-main] $TEXT_BLOCK").filter { block -> lines(block).any { DATE_LINE.matches(it.text) } }
        return blocks.parseListing(logger, "Bergwerk event block", url = baseUrl) { parseBlock(it, baseUrl) }.distinctBy { it.sourceId }
    }

    private fun parseBlock(
        block: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val lines = lines(block)
        val dateAt = lines.indexOfFirst { DATE_LINE.matches(it.text) }
        val printedTitle = lines.first().text
        val date = DATE_LINE.matchEntire(lines[dateAt].text)?.let(::dateOf) ?: return null
        val subtitle = lines.subList(1, dateAt).joinToString(" ") { it.text }.ifEmpty { null }
        val after = lines.drop(dateAt + 1)
        val description =
            after
                .groupBy { it.paragraph }
                .values
                .joinToString("\n\n") { paragraph -> paragraph.joinToString("\n") { it.text } }
                .ifEmpty { null }
        val elsewhere = heldElsewhere(after.map { it.text })
        if (elsewhere != null || PARTICIPATION.containsMatchIn(printedTitle)) {
            logger.info { "Skipping Bergwerk night '$printedTitle' on $date: ${elsewhere?.let { "held at $it" } ?: "a participation format"}" }
            return null
        }
        val priceLines = after.map { it.text }.filter { PRICE_LINE.containsMatchIn(it) }
        val boxOffice = priceLines.mapNotNull(::parsePriceValue).maxOrNull()
        val priceNote = priceLines.joinToString(", ").ifEmpty { null }
        val card = cardOf(block)
        val title = stripTitleStatusMarker(printedTitle)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            eventType = EventType.PARTY.name,
            eventDate = date,
            startTime = DATE_LINE.matchEntire(lines[dateAt].text)?.let(::timeOf),
            imageUrl = posterUrl(card),
            sourceUrl = baseUrl,
            sourceId = EventSource.BERGWERK.dateTitleId(date, title),
            ticketUrl = card.select("a[href^=http]").map { it.attr("href") }.firstOrNull { !it.contains("bergwerk-club.de") },
            priceBoxOffice = boxOffice,
            priceNote = priceNote,
            free = detectFree(priceBoxOffice = boxOffice, priceNote = priceNote, title = title),
            soldOut = SOLD_OUT.containsMatchIn(block.text()),
            status = parseTitleStatus(printedTitle) ?: "SCHEDULED",
            artists = djsOf(subtitle)
        ).forChildrenIf(childrensShowPhrase(title, "${subtitle.orEmpty()} ${description.orEmpty()}"))
    }

    /** The block's lines, each with the index of the paragraph it stands in. */
    private fun lines(block: Element): List<Line> =
        block.select("p").flatMapIndexed { paragraph, p -> p.textLines().map { Line(paragraph, it.replace(NBSP, ' ').trim()) } }.filter { it.text.isNotEmpty() }

    /** The widest ancestor that holds only this text block: the night's card, with its poster and button. */
    private fun cardOf(block: Element): Element = block.parents().takeWhile { it.select(TEXT_BLOCK).size == 1 }.lastOrNull() ?: block

    /** The widest candidate of the card's poster `srcset`, `… 1920w`. */
    private fun posterUrl(card: Element): String? =
        card
            .selectFirst("img[srcset]")
            ?.attr("srcset")
            ?.split(SRCSET_SEPARATOR)
            ?.mapNotNull { candidate ->
                val (url, width) = candidate.trim().split(' ').let { it.first() to it.getOrNull(1)?.removeSuffix("w")?.toIntOrNull() }
                width?.takeIf { url.startsWith("http") }?.let { url to it }
            }?.maxByOrNull { it.second }
            ?.first

    /** The DJs of a `mit DJ Desert Fox` line; a `u.a.` tail drops off. A line without `mit` bills nobody. */
    private fun djsOf(subtitle: String?): List<ScrapedArtist> {
        val names = subtitle?.let { WITH_DJ.matchEntire(it) }?.groupValues?.get(1) ?: return emptyList()
        return splitDjList(names.replace(AND_OTHERS, "")).filterNot(::isNonArtistName).map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
    }

    /** The other address a night's text names, by its postcode, or null for a night at the club's own `14467`. */
    private fun heldElsewhere(lines: List<String>): String? =
        lines.firstNotNullOfOrNull { line ->
            POSTCODE
                .find(line)
                ?.takeIf {
                    it.groupValues[1] !=
                        OWN_POSTCODE
                }?.value
        }

    private fun dateOf(match: MatchResult): java.time.LocalDate? {
        val printed = match.groupValues[DATE]
        val date = (if (printed.length > SHORT_DATE_LENGTH) parseGermanDate(printed) else parseGermanShortDate(printed)) ?: return null
        return dateCheckedAgainstWeekday(date, parseGermanWeekdayAbbreviation(match.groupValues[WEEKDAY]), match.value)
    }

    private fun timeOf(match: MatchResult): LocalTime? {
        val hour = match.groupValues[HOUR].toIntOrNull() ?: return null
        val minute = match.groupValues[MINUTE].ifEmpty { "0" }.toInt()
        return runCatching { LocalTime.of(hour, minute) }.getOrNull()
    }

    private data class Line(
        val paragraph: Int,
        val text: String
    )

    private companion object {
        const val TEXT_BLOCK = "[data-testid=static-text-element]"
        const val OWN_POSTCODE = "14467"
        const val SHORT_DATE_LENGTH = 8
        const val WEEKDAY = 1
        const val DATE = 2
        const val HOUR = 3
        const val MINUTE = 4
        const val NBSP = '\u00A0'

        /** `Fr 04.12.26, 20 Uhr`, `Sa 05.12.2026, 20:30 Uhr`. */
        val DATE_LINE = Regex("""(Mo|Di|Mi|Do|Fr|Sa|So)\.?\s+(\d{1,2}\.\d{1,2}\.\d{2,4}),?\s+(\d{1,2})(?:[:.](\d{2}))?\s*Uhr""")

        val WITH_DJ = Regex("""mit\s+(.+)""", RegexOption.IGNORE_CASE)
        val AND_OTHERS = Regex("""\s+u\.\s?a\.?$""", RegexOption.IGNORE_CASE)

        /** The entry lines of a club night: `bis 21:59 Uhr Eintritt frei` and `ab 22:00 Uhr 10 €`, or `Abendkasse 10 €`. */
        val PRICE_LINE = Regex("""^(?:(?:bis|ab)\s+\d{1,2}[:.]\d{2}\s+Uhr\b.*(?:€|Eintritt)|abendkasse\b.*€)""", RegexOption.IGNORE_CASE)

        /** A painting evening, the `PAINTWERK` series: guests paint at the tables (EVENT_SCOPE.md §3.2). */
        val PARTICIPATION = Regex("""\bpaint""", RegexOption.IGNORE_CASE)

        val POSTCODE = Regex("""\b(1\d{4})\s+\p{L}.*""")
        val SOLD_OUT = Regex("""\bausverkauft\b""", RegexOption.IGNORE_CASE)
        val SRCSET_SEPARATOR = Regex(""",\s+(?=https?://)""")
    }
}
