package de.norm.events.scraper.alteschule

import de.norm.events.event.EventType
import de.norm.events.scraper.CalendarProperty
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.calendarEvents
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.endOf
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.siteTime
import io.github.oshai.kotlinlogging.KotlinLogging

/**
 * Pure parser for the Event Organiser iCalendar feed of the Kulturhaus Alte Schule's `Veranstaltungen` category. The
 * courses and groups sit in their own category, which the feed URL leaves out. `DESCRIPTION` is an excerpt cut with `[…]`,
 * so the text comes from `X-ALT-DESC`, the full HTML. Its `Eintritt: 14 €` line is the door price: the first amount, before
 * an `ermäßigt` one. The reservation address after it is not stored. A `Konzert:` title names the act after the colon, and
 * the label is dropped.
 */
class AlteSchuleCalendarScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(calendar: String): List<ScrapedEvent> = calendarEvents(calendar).parseListing(logger, "Kulturhaus Alte Schule calendar entry") { parseEntry(it) }

    private fun parseEntry(entry: Map<String, CalendarProperty>): ScrapedEvent? {
        val summary = entry["SUMMARY"]?.text?.let(::decodeHtmlEntities).blankToNull()
        val url = entry["URL"]?.value.blankToNull()
        val start = entry["DTSTART"]?.siteTime()
        if (summary == null || url == null || start == null) {
            logger.warn { "Kulturhaus Alte Schule calendar entry '$summary' lacks a title, URL or start, skipping" }
            return null
        }
        val text = htmlParagraphText(entry["X-ALT-DESC"]?.text ?: entry["DESCRIPTION"]?.text)
        if (isOutOfScope(summary, text)) {
            logger.debug { "Kulturhaus Alte Schule entry '$summary' is a members' or participation format, skipping" }
            return null
        }
        val act = CONCERT_LABEL.find(summary)?.let { summary.substring(it.range.last + 1).trim() }
        val title = act ?: summary
        val type = if (act != null) EventType.CONCERT else typeOf(summary)
        val end = entry["DTEND"]?.siteTime()?.let { endOf(start, it) }
        val admission = text?.let { ADMISSION.find(it)?.value }
        return ScrapedEvent(
            title = title,
            description = text?.replace(RESERVATION, "")?.blankToNull(),
            eventType = (type ?: EventType.OTHER).name,
            typeIsFallback = type == null,
            eventDate = start.date,
            startTime = start.time,
            endDate = end?.date,
            endTime = end?.time,
            imageUrl = entry["ATTACH"]?.value.blankToNull(),
            sourceUrl = url,
            sourceId = "${EventSource.KULTURHAUS_ALTE_SCHULE.sourceIdPrefix}${url.trimEnd('/').substringAfterLast('/')}",
            priceBoxOffice = admission?.let(::euroAmounts)?.firstOrNull(),
            free = hasFreeEntryPhrase(admission),
            artists = act?.let(::billedActs).orEmpty()
        ).forChildrenIf(childrensShowPhrase(title, null))
    }

    companion object {
        /** The `Konzert:` label in front of a concert's act. */
        private val CONCERT_LABEL = Regex("""^\s*Konzert\s*:""", RegexOption.IGNORE_CASE)

        /** The admission line: `Eintritt: 14 €, Reservierung: …`, `Eintritt frei`. */
        private val ADMISSION = Regex("""Eintritt\b[^\n]*""", RegexOption.IGNORE_CASE)

        /** A reservation or contact address, with the clause that introduces it. */
        private val RESERVATION =
            Regex("""[,;]?\s*(?:Reservierung|Kontakt|Anmeldung)?\s*:?\s*[\w.+-]+@[\w-]+(?:\.[\w-]+)+""", RegexOption.IGNORE_CASE)

        /**
         * EVENT_SCOPE.md §3.2: the members' reception, the seed swap and the potluck table. People take part in them, and the
         * reception is for members only. The open games night stays, as a [EventType.QUIZ] (§2).
         */
        private val PARTICIPATION =
            Regex("""saatgut|tauschb(?:ö|oe)rse|wei(?:ß|ss)e\s+tafel|basteln|workshop""", RegexOption.IGNORE_CASE)
        private val MEMBERS_ONLY = Regex("""\bf(?:ü|ue)r\s+(?:die\s+)?mitglieder\b""", RegexOption.IGNORE_CASE)

        private val TYPES =
            listOf(
                EventType.READING to
                    Regex("""lesung|lyrik|vortrag|buchvorstellung|erz(?:ä|ae)hl(?:b(?:ü|ue)hne|abend|kunst|theater)""", RegexOption.IGNORE_CASE),
                EventType.COMEDY to Regex("""kabarett|comedy""", RegexOption.IGNORE_CASE),
                EventType.QUIZ to Regex("""spiele\s*(?:&|und)\s*brot|spieleabend""", RegexOption.IGNORE_CASE),
                EventType.CONCERT to Regex("""konzert|record\s+release|\bjazz\b|quartett|quintett|sextett|\bband\b""", RegexOption.IGNORE_CASE),
                EventType.SHOW to Regex("""theater|musical""", RegexOption.IGNORE_CASE)
            )

        internal fun isOutOfScope(
            title: String,
            text: String?
        ): Boolean = PARTICIPATION.containsMatchIn(title) || MEMBERS_ONLY.containsMatchIn(text.orEmpty())

        internal fun typeOf(title: String): EventType? = TYPES.firstOrNull { (_, words) -> words.containsMatchIn(title) }?.first

        /** The act before a ` – ` programme name: `Marie Séférian Quartett – Three Wishes`. */
        private fun billedActs(act: String): List<ScrapedArtist> =
            listOfNotNull(
                act
                    .substringBefore(" – ")
                    .trim()
                    .blankToNull()
                    ?.takeUnless(::isNonArtistName)
            ).map { ScrapedArtist(it) }
    }
}
