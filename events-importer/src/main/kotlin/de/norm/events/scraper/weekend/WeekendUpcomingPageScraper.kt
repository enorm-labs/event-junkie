package de.norm.events.scraper.weekend

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.genretag.isGenreLabel
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotPart
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.backToBackParts
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.endOn
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.firstUnpaired
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.lazyImgSrcAt
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Parser for Weekend's Squarespace `/upcoming` list, which holds the upcoming nights and then the past ones.
 *
 * - **Each upcoming `article` holds the whole record**: title, start and end with their dates, image and the blurb.
 * - **The times are 12-hour clocks** (`10:00 PM`) with a narrow no-break space before the meridiem.
 * - **The ticket link is an Xceed anchor** in the blurb (`a.wknd-xceed-link`), whose `<p>` blocks are its paragraphs. The older
 *   pages embedded the shop as an `iframe`, so that shape stays the fallback.
 * - **The DJs are a paragraph of their own**: a `🎶 LINE UP` or `🎶 CLUB – …` heading, or a `DJs:` line, names split at ` · `.
 *   A `Line-Up:` line can follow other lines of its paragraph (`Genres: …`), and each name after it can open with `🎧`.
 *   A `Line-Up` that lists only styles (`Salsa · Bachata`) bills nobody.
 * - **A `Line-Up:` list that marks its DJs with `🎧` marks the rest of the night with other emoji** (`🎤 Hosting & Live on Stage`,
 *   `👑 Drag Show`): only the `🎧` lines are DJs. A `🎧 Hot DJs` names no act (event 18832).
 * - **A ` · ` after a name can open its role** (`Amuze · Visiting Professor`), not a second name: the role is dropped (#6679).
 *
 * The blurb stays plain on purpose (#6023): its bold is layout, promo headlines and shouts (`**YOU ALREADY KNOW THE ENERGY.**`)
 * and the date line (`**📅 12.12.2026 · 📍 Weekend Club Berlin**`).
 */
class WeekendUpcomingPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        sourceUrl: String
    ): List<ScrapedEvent> {
        val articles = document.select("article.eventlist-event--upcoming")
        return articles.parseListing(logger, "Weekend event item") { parseArticle(it, sourceUrl) }
    }

    private fun parseArticle(
        article: Element,
        sourceUrl: String
    ): ScrapedEvent? {
        val link = article.selectFirst("a.eventlist-title-link[href]") ?: error("No event link found")
        val cleanedTitle = cleanEventTitle(link.text())
        val title = cleanedTitle.text
        if (title.isBlank()) {
            logger.warn { "Weekend event on $sourceUrl has no title, skipping" }
            return null
        }
        val eventDate = article.attrAt("time.event-date", "datetime")?.let(::parseIsoDate)
        if (eventDate == null) {
            logger.warn { "No parseable date for Weekend event '$title', skipping" }
            return null
        }
        val url = link.absUrl("href").ifEmpty { error("No absolute event URL for '$title' on $sourceUrl") }
        val times = article.select(".eventlist-meta-date time[class^=event-time-localized]")
        val startTime = times.firstOrNull()?.let(::clockOf)
        val end = times.takeIf { it.size > 1 }?.last()
        val endTime = end?.let(::clockOf)
        val text = article.selectFirst(".eventlist-description .sqs-html-content")

        return ScrapedEvent(
            title = title,
            description = text?.let(::paragraphs),
            eventType = EventType.PARTY.name,
            eventDate = eventDate,
            startTime = startTime,
            endDate = endTime?.let { end.attr("datetime").let(::parseIsoDate) ?: endOn(eventDate, startTime, it) },
            endTime = endTime,
            imageUrl = article.lazyImgSrcAt("img[data-src]"),
            sourceUrl = url,
            sourceId = "${EventSource.WEEKEND.sourceIdPrefix}${extractEventSlug(url, "/upcoming/")}",
            ticketUrl =
                article.hrefAt(".eventlist-description a.wknd-xceed-link[href*=xceed.me]")
                    ?: article.attrAt(".eventlist-description iframe[src*=xceed.me]", "src"),
            soldOut = cleanedTitle.soldOut,
            artists = text?.let(::lineup).orEmpty()
        )
    }

    /** One block per paragraph with a blank line between, as the page spaces them; a `<br>` inside one stays a line break. */
    private fun paragraphs(text: Element): String? =
        text
            .children()
            .mapNotNull { htmlParagraphText(it.outerHtml()) }
            .joinToString("\n\n")
            .ifBlank { null }

    private fun clockOf(time: Element): LocalTime? = CLOCK.find(time.text())?.let { parseClock(it.groupValues[1], it.groupValues[2]) }

    /** The DJs of every line-up paragraph, in order, each once. */
    private fun lineup(text: Element): List<ScrapedArtist> =
        text
            .select("p")
            .map { it.textLines() }
            .flatMap(::lineupNames)
            .distinctBy { it.text }
            .map { ScrapedArtist(name = it.text, role = ArtistRole.DJ, b2bWithPrevious = it.b2bWithPrevious) }

    private fun lineupNames(lines: List<String>): List<SlotPart> {
        val first = lines.firstOrNull() ?: return emptyList()
        val inline = INLINE_DJS.find(first)
        val heading = lines.indexOfFirst { LINEUP_HEADING.matches(it) }
        val names =
            when {
                inline != null -> listOf(inline.groupValues[1])
                first.startsWith(LINEUP_EMOJI) -> lines.drop(1).filterNot { it.endsWith(":") }
                heading >= 0 -> lines.drop(heading + 1).filterNot { it.endsWith(":") }.let(::djLines)
                else -> return emptyList()
            }.map { it.removePrefix(HEADPHONES).trim() }
                .filterNot { UNNAMED_DJS.matches(it) }
                .flatMap(::lineNames)
                .flatMap { actsOf(it).filterNot { act -> isNonArtistName(act.text) }.firstUnpaired() }
        return if (names.any { isStyle(it.text) }) emptyList() else names
    }

    /** The `🎧` lines of a list that marks its DJs with them, or every line of one that does not. */
    private fun djLines(lines: List<String>): List<String> = if (lines.any { it.startsWith(HEADPHONES) }) lines.filter { it.startsWith(HEADPHONES) } else lines

    /** The names of one line, less a role label after the first (`Rokit · Resident Professor`). */
    private fun lineNames(line: String): List<String> {
        val parts = line.split(NAME_SEPARATOR)
        return listOf(parts.first()) + parts.drop(1).filterNot { ROLE_LABEL.matches(it) }
    }

    /** A crew billed with its members, `The Michelins [Phonique b2b Misha Svirid]`, bills the members. */
    private fun actsOf(name: String): List<SlotPart> {
        val members = MEMBERS.find(name)?.groupValues?.get(1) ?: name
        return backToBackParts(members.trim())
    }

    private fun isStyle(name: String): Boolean = normalizeGenre(name).any(::isGenreLabel)

    private companion object {
        /** `10:00 PM`: Squarespace puts U+202F before the meridiem, which `\s` does not match. */
        val CLOCK = Regex("""(\d{1,2}:\d{2})[\s  ]*([AP]M)?""", RegexOption.IGNORE_CASE)

        const val LINEUP_EMOJI = "🎶"

        /** `🎧 Rokit`: the mark before each name of a `Line-Up:` list. */
        const val HEADPHONES = "🎧"

        val LINEUP_HEADING = Regex("""(?:DJ\s+)?$LINE_UP_WORD:?""", RegexOption.IGNORE_CASE)

        /** `Hot DJs`: a word before `DJs` counts nobody. `2 Many DJs` opens on a digit and stays an act. */
        val UNNAMED_DJS = Regex("""\p{L}+\s+DJs""", RegexOption.IGNORE_CASE)

        val INLINE_DJS = Regex("""^DJs?:\s*(.+)$""", RegexOption.IGNORE_CASE)

        val NAME_SEPARATOR = Regex("""\s+·\s+""")

        val ROLE_LABEL = Regex("""(?:(?:resident|visiting)\s+professor|resident|host)""", RegexOption.IGNORE_CASE)

        val MEMBERS = Regex("""\[([^\[\]]+)]\s*$""")
    }
}
