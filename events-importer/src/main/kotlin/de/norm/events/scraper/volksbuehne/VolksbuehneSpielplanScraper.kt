package de.norm.events.scraper.volksbuehne

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseClockPrefix
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.textAt
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

/**
 * Pure parser for the Volksbühne Spielplan, the home page's `section#performances`, keeping the
 * rows on [house]'s stages. Each `li.activity` carries a `time[datetime]` with its offset, the
 * stage, the title and its link, and optional lines. A row with several ticket categories prints
 * their start times bare instead, so its date comes from its `li.day` and its time from the
 * performance page ([VolksbuehneEventPage]). The optional lines are a format label (`Konzert`, `Lesung und
 * Gespräch`), the writer or director, a `mit …` line and a surtitle note (`mit engl. ÜT`).
 * Workshops and theatre tours drop (EVENT_SCOPE.md §3.2). Children's shows are marked `for-children` (§3.5).
 */
class VolksbuehneSpielplanScraper(
    private val house: VolksbuehneHouse
) {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        url: String
    ): List<ScrapedEvent> = document.select("section#performances li.activity").mapSkippingFailures(logger, "Volksbühne Spielplan row") { parseRow(it, url) }

    private fun parseRow(
        row: Element,
        url: String
    ): ScrapedEvent? {
        val stage = row.textAt(".activity__stage") ?: return null
        if (stage !in house.stages) {
            if (house == VolksbuehneHouse.ROSA_LUXEMBURG_PLATZ && !VolksbuehneHouse.isKnownStage(stage)) {
                logger.info { "Volksbühne row on stage '$stage' belongs to neither house, skipping it" }
            }
            return null
        }
        val title = row.textAt("h3.activity__title")
        val label = row.textAt(".activity__production-type-label")
        val addition = row.textAt(".activity__title_addition")
        if (title == null || isOutOfScope(title, label)) return null
        val dateTime = row.attrAt(".activity__time time[datetime]", "datetime")
        val day = dateTime ?: row.closest("li.day")?.attrAt(".day__label time[datetime]", "datetime")
        val date = day?.let { parseIsoDate(it.take(ISO_DATE_LENGTH)) }
        val page =
            row
                .selectFirst("h3.activity__title a[href]")
                ?.absUrl("href")
                .blankToNull()
                ?.let(::onWwwHost)
        if (date == null || page == null) {
            logger.warn { "Volksbühne row without a date or a page on $url ($stage, $title, $dateTime), skipping it" }
            return null
        }
        val type = eventType(label)
        return ScrapedEvent(
            title = title,
            subtitle = listOfNotNull(row.textAt(".activity__writer"), addition, row.textAt(".activity__supertitle")).joinToString(" · ").blankToNull(),
            eventType = (type ?: EventType.SHOW).name,
            typeIsFallback = type == null,
            eventDate = date,
            startTime = dateTime?.let { parseClockPrefix(it.substringAfter('T')) },
            room = house.stages[stage],
            sourceUrl = page,
            sourceId = "${house.eventSource.sourceIdPrefix}${pageSlug(page)}",
            ticketUrl = row.attrAt("a.ticket-button[href]", "href"),
            soldOut = row.selectFirst(".ticket-status--sold-out") != null,
            free = hasFreeEntryPhrase(row.textAt(".ticket-note")),
            artists = artists(type, title, addition, page)
        ).forChildrenIf(childrensShowPhrase(title, addition))
    }

    /**
     * The performers of a concert or a party, from its `mit A, B und C` line; a staged work's line names a cast or a host alike.
     * A concert's addition may also name its acts bare, alone or after a `<title> ·` ([bareNames]). Then the title is
     * an act too when the page path joins the two ([titleIsAct]). A concert with no addition bills a title that lists its acts ([titleNames]).
     */
    private fun artists(
        type: EventType?,
        title: String,
        addition: String?,
        page: String
    ): List<ScrapedArtist> {
        val role =
            when (type) {
                EventType.CONCERT -> ArtistRole.HEADLINER
                EventType.PARTY -> ArtistRole.DJ
                else -> return emptyList()
            }
        val names =
            if (addition == null) {
                if (type == EventType.CONCERT) titleNames(title) else emptyList()
            } else {
                withLineNames(addition)
                    ?: bareNames(addition)
                        .takeIf { type == EventType.CONCERT }
                        ?.let { bare -> if (titleIsAct(title, bare, page)) listOf(title) + bare else bare }
                        .orEmpty()
            }
        return names.map { ScrapedArtist(name = it, role = role) }
    }

    companion object {
        private const val ISO_DATE_LENGTH = 10
        private const val MAX_NAME_WORDS = 6

        /** The bare domain, which answers every page with a 301 to `www`; the scheme stays, and the path and query after it. */
        private val APEX_HOST = Regex("""^(https?://)volksbuehne-berlin\.de(?=[/?#:]|$)""", RegexOption.IGNORE_CASE)

        /**
         * [url] on `www.volksbuehne-berlin.de` when it names the bare domain, so the importer fetches the page that answers
         * without a redirect hop through the throttle (#5458). The performance pages link their English version on the bare domain.
         */
        fun onWwwHost(url: String): String = APEX_HOST.replace(url, "$1www.volksbuehne-berlin.de")

        /** `mit A, B und C`, or `mit DJ-Sets und Performances von A, B und C`: the names after the last `von`. */
        private val WITH_LINE = Regex("""^mit\s+(?:.*\bvon\s+)?(.+)$""", RegexOption.IGNORE_CASE)

        /** A part's name of up to five words before the first `mit`, `Live Transmission Three mit A, B`; the group is the `mit` line (#6402). */
        private val LABELLED_WITH_LINE = Regex("""^(?:(?!mit\s)[^,\s]+\s+){1,5}(mit\s+.+)$""", RegexOption.IGNORE_CASE)
        private val LIVE_TAIL = Regex("""\s+[-–]\s+live$""", RegexOption.IGNORE_CASE)
        private val LIST_SEPARATOR = Regex(""",\s*|\s+(?:und|&)\s+""")

        /** A festival's name and year before the bill, `CTM 2027: `. */
        private val FESTIVAL_PREFIX = Regex("""^\p{L}+\s+\d{4}:\s*""")

        /** The work an act presents, ` presents „Opening“`. */
        private val PRESENTED_WORK = Regex("""\s+presents\s+„[^“”]*[“”]""", RegexOption.IGNORE_CASE)

        /** A word that makes a segment a sentence (`für 1 Performerin, 4 Videos …`, `Nach dem Roman von …`), or a `Regie:` credit. */
        private val SENTENCE_CUE = Regex("""\b(?:nach|von|für|between)\b|:""", RegexOption.IGNORE_CASE)

        /** The format label's first keyword types the row: `Konzert und Künstler*innengespräch` is a concert, `Screening und Gespräch` a screening. */
        private val LABEL_TYPES: List<Pair<Regex, EventType>> =
            listOf(
                Regex("""konzert|concert""") to EventType.CONCERT,
                Regex("""party""") to EventType.PARTY,
                Regex("""screening|film|cinema""") to EventType.SCREENING,
                Regex("""lesung|gespräch|diskussion|dialog|buchpremiere|podcast|lecture|conversation""") to EventType.READING
            )

        /** The type a format label names, or null for no label or one that names none (a staged work's page then decides). */
        fun eventType(label: String?): EventType? {
            val text = label?.lowercase() ?: return null
            return LABEL_TYPES
                .mapNotNull { (pattern, type) -> pattern.find(text)?.let { it.range.first to type } }
                .minByOrNull { it.first }
                ?.second
        }

        /** A workshop or a guided tour of the theatre is taken part in, not watched (EVENT_SCOPE.md §3.2). */
        fun isOutOfScope(
            title: String,
            label: String?
        ): Boolean = label?.contains("workshop", ignoreCase = true) == true || title.startsWith("Theaterführung", ignoreCase = true)

        /**
         * The page path after its section, as the row's identity: `/produktionen/mononoke/20261024-1730/` is
         * `mononoke-20261024-1730`, one performance; a series page (`/reihen-und-projekte/<series>/<evening>/`) is one evening.
         */
        fun pageSlug(page: String): String =
            URI(page)
                .path
                .split('/')
                .filter { it.isNotBlank() }
                .drop(1)
                .joinToString("-")

        /**
         * A concert titled with its headliner has a path of the title and the first guest (`daniel-blumberg-gibrana-cervantes`).
         * A programme title such as `Low Signal` has no such path. A title with an umlaut never matches, because the path writes `ae`.
         */
        private fun titleIsAct(
            title: String,
            bareNames: List<String>,
            page: String
        ): Boolean {
            val production =
                URI(page)
                    .path
                    .split('/')
                    .filter { it.isNotBlank() }
                    .getOrNull(1) ?: return false
            val first = bareNames.firstOrNull() ?: return false
            return production == "${SlugGenerator.slugify(title)}-${SlugGenerator.slugify(first)}"
        }

        /**
         * The names of a `mit …` line, or null for a line that does not open with `mit`. A line may open with a part's name
         * instead, which bills nobody; then the names must read as a list ([listNames]), or the line is no `mit` line.
         */
        private fun withLineNames(line: String): List<String>? {
            WITH_LINE.find(line)?.let { return splitNames(it.groupValues[1]) }
            val withLine = LABELLED_WITH_LINE.find(line)?.groupValues?.get(1) ?: return null
            return WITH_LINE
                .find(withLine)
                ?.groupValues
                ?.get(1)
                ?.let(::listNames)
        }

        /** The acts a concert's line names, after `mit` or bare. Also reads a concert page's second title line ([VolksbuehneEventPage]). */
        fun concertNames(line: String): List<String> = withLineNames(line) ?: bareNames(line)

        /**
         * The names of a list line, without a `- live` tail, a group credit (`Workshop-Teilnehmer*innen`) or a non-act name.
         * Also reads the page's writer line ([VolksbuehneEventPage]).
         */
        fun splitNames(line: String): List<String> =
            line
                .replace(LIVE_TAIL, "")
                .split(LIST_SEPARATOR)
                .mapNotNull { it.blankToNull() }
                .filterNot { '*' in it || isNonArtistName(it) }

        /**
         * The acts a concert's title lists when it has no addition: `Olan Monk, Nick Klein`, or `CTM 2027: Klara Lewis presents „Opening“, Radie Peat`
         * without the festival and the work. A title with no comma bills nobody, so a programme title such as `Low Signal` is no act (#5850).
         * Also reads a concert page's title ([VolksbuehneEventPage]).
         */
        fun titleNames(title: String): List<String> {
            val bill = title.replace(FESTIVAL_PREFIX, "").replace(PRESENTED_WORK, "")
            return if (',' in bill) bareNames(bill) else emptyList()
        }

        /** The acts a concert's addition names without `mit`: the segment after its last `·`, or the whole addition. */
        private fun bareNames(addition: String): List<String> = listNames(addition.substringAfterLast('·').trim()).orEmpty()

        /** The names of a list, or null for one that reads as a sentence or a credit, or holds a name of more than six words: a subtitle (#4438). */
        private fun listNames(segment: String): List<String>? {
            if (SENTENCE_CUE.containsMatchIn(segment)) return null
            val names = splitNames(segment)
            return names.takeUnless { list -> list.any { it.split(' ').size > MAX_NAME_WORDS } }
        }
    }
}
