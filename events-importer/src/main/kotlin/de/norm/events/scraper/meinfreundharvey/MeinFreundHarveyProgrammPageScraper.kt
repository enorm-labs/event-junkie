package de.norm.events.scraper.meinfreundharvey

import de.norm.events.event.EventType
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * Parses Mein Freund Harvey's `/programm/` page: one `section.day` per weekday, its `h2` naming the
 * day in English and German (`fridays · freitags`), and one `div.slot` per show. A slot's first
 * line holds the times twice (`7pm – 8.30pm · 19–20:30 Uhr`); the 24-hour half is read.
 */
class MeinFreundHarveyProgrammPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<MeinFreundHarveyWeeklyShow> =
        document
            .select("section.day")
            .flatMap { day ->
                val dayOfWeek = weekday(day.selectFirst("h2")?.text().orEmpty())
                if (dayOfWeek == null) {
                    logger.warn { "Mein Freund Harvey day heading names no weekday, skipping: ${day.selectFirst("h2")?.text()}" }
                    emptyList()
                } else {
                    day.select("div.slot").map { dayOfWeek to it }
                }
            }.parseListing(logger, "Mein Freund Harvey weekly show", url = baseUrl) { (dayOfWeek, slot) ->
                show(dayOfWeek, slot, baseUrl)
            }

    private fun show(
        dayOfWeek: DayOfWeek,
        slot: Element,
        baseUrl: String
    ): MeinFreundHarveyWeeklyShow? {
        val title =
            slot
                .selectFirst("h3")
                ?.text()
                ?.trim()
                .orEmpty()
        val times = slot.select("p").firstNotNullOfOrNull { TIMES.find(it.text().substringAfter('·')) }
        if (title.isBlank() || times == null) {
            logger.warn { "Mein Freund Harvey slot without a title or times, skipping: ${slot.text()}" }
            return null
        }
        val (startHour, startMinute, endHour, endMinute) = times.destructured
        val subtitle =
            slot
                .selectFirst("p.de")
                ?.text()
                ?.trim()
                ?.ifBlank { null }
        val format = "$title $subtitle"
        val isComedy = COMEDY.containsMatchIn(format)
        return MeinFreundHarveyWeeklyShow(
            dayOfWeek = dayOfWeek,
            title = title,
            subtitle = subtitle,
            startTime = time(startHour, startMinute),
            endTime = time(endHour, endMinute),
            host =
                slot
                    .select("p")
                    .firstNotNullOfOrNull { HOST.find(it.text()) }
                    ?.groupValues
                    ?.get(1)
                    ?.trim(),
            ticketUrl = slot.selectFirst("a.btn[href]")?.attr("href")?.let { resolveUrl(baseUrl, it) },
            eventType = if (isComedy) EventType.COMEDY else EventType.CONCERT,
            genre = if (!isComedy && JAZZ.containsMatchIn(format)) "Jazz" else null,
            free = detectFree(priceNote = subtitle),
            sourceUrl = baseUrl
        )
    }

    private fun weekday(heading: String): DayOfWeek? {
        val english =
            heading
                .substringBefore('·')
                .trim()
                .lowercase()
                .removeSuffix("s")
        return DayOfWeek.entries.firstOrNull { it.name.lowercase() == english }
    }

    private fun time(
        hour: String,
        minute: String
    ): LocalTime = LocalTime.of(hour.toInt(), minute.ifEmpty { "0" }.toInt())

    private companion object {
        /** `20–21:30`, the 24-hour half of the times line. */
        val TIMES = Regex("""(\d{1,2})(?::(\d{2}))?\s*[–-]\s*(\d{1,2})(?::(\d{2}))?\s*Uhr""")

        /** `Host: Anna Beros I @afberos`: the name, without the Instagram handle the page appends. */
        val HOST = Regex("""^Host:\s*(.+?)(?:\s+[I|]\s+@\S+)?$""")

        val COMEDY = Regex("""comedy|stand-?up""", RegexOption.IGNORE_CASE)
        val JAZZ = Regex("""\bjazz\b""", RegexOption.IGNORE_CASE)
    }
}
