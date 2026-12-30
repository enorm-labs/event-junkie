package de.norm.events.scraper.schokoladen

import de.norm.events.common.stripMarkup
import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.genretag.isGenreLabel
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.hasSoldOutMarker
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitSegmentOnConjunctions
import de.norm.events.scraper.stripTitleStatusMarker
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Pure HTML parser for Schokoladen Mitte's Laravel-based event overview page.
 *
 * Each listing page (`/`, `?page=N`) holds ten events with details inline. Each is a `div.event`
 * split across two `div.container` children: a collapsible header (category, date, promoter, title,
 * subtitle) and a `div.event-info` body (times, ticket link, description, image carousel).
 * Events are addressed only by page fragment (`#e20260711`), not a URL — no detail fetch, a
 * single-page importer.
 *
 * `div.event-info` carries a machine-readable `data-event-date` (ISO 8601, `2026-07-11`) and a
 * matching `id` (`e<yyyymmdd>`) — the most stable targets: no year inference, and the fragment
 * id is a stable `sourceId`.
 *
 * The description keeps its bold and italic (#6023): the venue bolds each band where the text introduces it (`Seit 2006 bringen
 * **THE MAGIC TOUCH** …`). The act reading and the footer cut read the plain copy, [stripMarkup] of it.
 *
 * @see SchokoladenWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.schokoladen-mitte.de/">Schokoladen Mitte</a>
 */
class SchokoladenOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events from one listing page.
     *
     * @param baseUrl the URL the document was fetched from, for resolving relative links.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val eventBlocks = document.select("div.event")
        return eventBlocks.parseListing(logger, "Schokoladen event block") { block ->
            parseEvent(block, baseUrl)
        }
    }

    /**
     * Parses one `div.event` into a [ScrapedEvent], or `null` when title, date or fragment id is missing.
     */
    private fun parseEvent(
        block: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val title = block.textAt("h2.fw-bold")
        if (title.isNullOrBlank()) {
            logger.warn { "Schokoladen event block has no title, skipping" }
            return null
        }

        val info = block.selectFirst(".event-info")
        val eventId = info?.id()?.takeIf { it.isNotBlank() }
        if (eventId == null) {
            logger.warn { "Event '$title' has no fragment id, skipping" }
            return null
        }

        val eventDate = info.attr("data-event-date").takeIf { it.isNotBlank() }?.let { parseIsoDate(it) }
        if (eventDate == null) {
            logger.warn { "Could not parse event date for '$title', skipping" }
            return null
        }

        // The site addresses each event by page fragment; that fragment is its canonical, stable identity.
        val sourceUrl = resolveUrl(baseUrl, "#$eventId")

        val eventType = mapEventType(block.textAt("h6.category"), CATEGORY_SYNONYMS)
        val subtitle = block.textAt("h6.subtitle")
        val (doorsTime, startTime) = parseTimes(info, block)
        val soldOut = isSoldOut(title, subtitle, info)
        val (promoters, ticketNotice) = parsePromoters(block)

        val description = parseDescription(info)
        // The act reading sees each paragraph as one line, as it did before the description kept its line breaks.
        val plainDescription = stripMarkupOrNull(description)?.replace(LINE_BREAK_IN_PARAGRAPH, " ")

        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            eventType = eventType,
            extraEventTypes = extraTypes(eventType, subtitle, description),
            eventDate = eventDate,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl = parseImageUrl(info, baseUrl),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.SCHOKOLADEN.sourceIdPrefix}$eventId",
            // The page keeps the shop button on a sold-out show; its own words are "Tickets on the Doors".
            ticketUrl = block.hrefAt("a.ticket-btn").takeUnless { soldOut },
            genre = parseGenre(title, subtitle),
            priceNote = ticketNotice,
            soldOut = soldOut,
            artists = parseArtists(title, subtitle, eventType, plainDescription, descriptionDjs(stripMarkupOrNull(description))),
            promoters = promoters
        )
    }

    /**
     * Whether the venue marked the entry sold out — "---> Ausverkauft / Sold Out / 10 Tickets on
     * the Doors at 19:00 <---" as the subtitle, repeated as a description paragraph (#1495), or a
     * bracketed title note, `[ausverkauft]` / `[pre-sale sold out, 10 tix on the doors]`. The banner
     * is matched at its own start, so a bio mentioning a record that "sold out in a record 3 months"
     * does not mark the night sold out.
     */
    private fun isSoldOut(
        title: String,
        subtitle: String?,
        info: Element?
    ): Boolean =
        hasSoldOutMarker(title) ||
            SOLD_OUT_BANNER.containsMatchIn(subtitle.orEmpty()) ||
            info?.select(".event-description p")?.any { SOLD_OUT_BANNER.containsMatchIn(it.text()) } == true

    /**
     * The genres the title's per-act "(genre, origin)" annotations name, joined for the shared
     * normalizer — "1000 Rabbits (art-pop, uk) + Lande Hekt (indie-pop/songwriter, uk)" →
     * "art-pop, indie-pop/songwriter" (#1495). The origin is not a genre (#314): an annotation with
     * more than one comma-separated part loses its last, or its first when that is the country or
     * city code ("(Bln, punk)"), and a code or a spelled-out place is dropped wherever it stands.
     * A last part made only of known genres stays ("(Rocksteady, Reggae & Jamaican Jazz)").
     * A one-part annotation is a genre unless it is a code ("(SWE)") or names none ([genresFromAnnotation]). A DJ's note that names no
     * known genre credits the DJ's label or crew instead: "+ DJ Pivnoy Cowboy (Crunch Tapes / LVFT)".
     * The aftershow DJ's note in the subtitle adds its genres ([aftershowGenres]).
     */
    private fun parseGenre(
        title: String,
        subtitle: String?
    ): String? =
        GENRE_PARENTHETICAL
            .findAll(title)
            .filterNot { LEADING_BRACKETED_ACT.containsMatchIn(stripTitleStatusMarker(title)) }
            .filterNot { isDjCreditNote(title, it) }
            .flatMap { genresFromAnnotation(it.groupValues[1]) }
            .plus(aftershowGenres(subtitle))
            .distinct()
            .joinToString(", ")
            .takeIf { it.isNotBlank() }

    /**
     * Doors and show times from the event-facts "Time" line: free text under a
     * `<strong>Time</strong>` label, varying — `"doors 19:00 - show 20:00"`, `"Doors 19h / Show
     * 20h"`, `"Einlass 19h Beginn 20h"`, `"Einlass: 18:30 Uhr"`, `"19:00 Einlass - 20:00 Konzert -
     * 22:00 DJ-Set"`. [timeBesideLabel] picks the two labelled times; the header's `span.d-none`
     * (`"19:00 Uhr"`) is a doors fallback when the line has no parseable time. A line that opens
     * with a clock writes every time before its label, and without the dashes (`"19:00 Einlass
     * 20:00 Konzert 22:00 Dj-Set"`) label-first would read doors 20:00 and start 22:00 (#3157).
     */
    private fun parseTimes(
        info: Element?,
        block: Element
    ): Pair<LocalTime?, LocalTime?> {
        val timeText = info?.textAt(".event-facts p:has(strong:contains(Time)) span").orEmpty()
        val timeFirst = LEADING_CLOCK.containsMatchIn(timeText)
        val doors =
            timeBesideLabel(timeText, DOORS_LABEL_FIRST, DOORS_TIME_FIRST, timeFirst)
                ?: flexTime(H_MM_CLOCK.find(block.textAt("span.d-none").orEmpty()))
        val start = timeBesideLabel(timeText, SHOW_LABEL_FIRST, SHOW_TIME_FIRST, timeFirst)
        return doors to start
    }

    /**
     * The event image from the media column: a Bootstrap carousel (first `.carousel-item` is
     * `active`) or a single `.imageWrapper`; either way the first `<img>` is the primary image.
     * Sources are site-relative (`/media/images/…`), resolved against [baseUrl].
     */
    private fun parseImageUrl(
        info: Element?,
        baseUrl: String
    ): String? {
        val src = info?.attrAt(".col-md-9.offset-md-3 img", "src") ?: return null
        return resolveUrl(baseUrl, src)
    }

    /**
     * The paragraphs of `.event-description` with their bold and italic, a blank line between each, or `null`, without the
     * [withoutLinkFooter] the venue closes most nights with. A `<br>` stays a line break and a `<br><br>` a blank line: the
     * venue often writes the whole text as one `<p>` (event 17090).
     */
    internal fun parseDescription(info: Element?): String? {
        val description = info?.selectFirst(".event-description") ?: return null
        return description
            .select("p")
            .mapNotNull { paragraph -> paragraph.descriptionText(keepMarkup = true) }
            .joinToString("\n\n")
            .ifBlank { null }
            ?.let(::withoutLinkFooter)
    }

    /**
     * The promoters from the header's `span.promoter`. The span is cut at its "presents" word (or "laden ein") or at a
     * ": " tagline, because the night's own billing may follow (`"m:soundtrack prsnts: Falling into
     * Autumn: Dreamy Indie"`). Co-promoters are joined by ",", "&", "+" and a spaced " / " (`"beav boloney, wild wax &
     * little league shows prsnt:"`, `"Ready Steady Go / Pleasure Seekers Club"`), each its own promoter row (#328, #5556).
     * A bare "/" stays inside the name. [JOINED_PROMOTERS] carry an
     * "&" in their name and stay whole. A [TICKET_NOTICE] in the span is no promoter: it comes back second, as the night's price
     * note (#4886).
     */
    private fun parsePromoters(block: Element): Pair<List<String>, String?> {
        val credit =
            block
                .textAt("span.promoter")
                ?.replace(PRESENTS_TAIL, "")
                ?.replace(TAGLINE_TAIL, "")
                ?.trim()
                ?: return emptyList<String>() to null
        if (TICKET_NOTICE.containsMatchIn(credit)) return emptyList<String>() to credit
        return PROMOTER_TOKEN
            .findAll(credit)
            .map { it.value.trim() }
            .filter { it.isNotBlank() }
            .map { PROMOTER_ABBREVIATIONS[it.lowercase()] ?: it }
            .toList() to null
    }

    /**
     * Artist entries from the title (headliner) plus any support acts. A "(genre, origin)"
     * annotation follows each act (`"MOLOCH (punk, bln) + PINK WONDER (scumpunk, bln)"`), stripped
     * before the shared [buildArtistsForEventType][de.norm.events.scraper.buildArtistsForEventType]
     * co-bill splitter runs, so headliners come out clean (`MOLOCH`, `PINK WONDER`). A bracketed
     * note (`[ausverkauft]`) is the venue's, not the act's, and goes the same way, as does a
     * trailing "& more" or "& more live acts", or an after-show tail (`-> ab 22uhr …`). A `"<night> mit <acts>"` / `"<night> mit: <acts>"` /
     * `"<night> w/ <acts>"` title bills the acts only (`15 Jahre Gut Drauf – … mit mOck & Petula`,
     * `Weihnachtstrinken mit: Klinge Komplex`, #4183). The title is stored verbatim — only the derived
     * names are cleaned. Non-concert events (readings, specials) yield no artists unless a
     * "Support:" line is present, or DJs are named: by a description's `DJs:` block ([descriptionDjs]), or else by the title's
     * `+ DJ` act or `w/ DJs` list ([titleDjs]). A reading also bills
     * its title's name when the [description] repeats it, as `LSD - liebe statt drogen` does (#5722),
     * and the author after the title's last dash ([readingAuthor]); the description reaches no other type. The subtitle's
     * aftershow DJs follow, from [aftershowDjs], and those of a
     * description line that opens `Aftershow DJ's,` (event 16741). A conjunction straight after an act's `(genre)` note
     * parts two acts: `Spy (60s Power Pop) & The Groovy Cellar (Mod Pop)` is no `& The …` band name.
     */
    private fun parseArtists(
        title: String,
        subtitle: String?,
        eventType: String?,
        description: String?,
        blockDjs: List<ScrapedArtist>
    ): List<ScrapedArtist> {
        LEADING_BRACKETED_ACT.find(stripTitleStatusMarker(title))?.let { return buildArtistsForEventType(it.groupValues[1], subtitle, eventType) }
        val artistTitle =
            title
                .replace(AFTERSHOW_TITLE_TAIL, "")
                .replace(QUOTED_SHOW_AFTER_ANNOTATION, " ")
                .replace(CONJUNCTION_AFTER_NOTE, ") + ")
                .replace(GENRE_PARENTHETICAL, " ")
                .replace(TITLE_NOTE, " ")
                .replace(WHITESPACE, " ")
                .replace(MORE_ACTS_TAIL, "")
                .replace(MIT_COLON, " mit ")
                .replace(MEMBERS_OF, "")
                .replace(RELEASE_SHOW_OF, "")
                .replace(QUOTED_WORK, "")
                .replace(QUOTED_TOUR, "")
                .trim()
        val readingDescription = description.takeIf { eventType == EventType.READING.name }
        return (
            buildArtistsForEventType(artistTitle, subtitle, eventType, readingDescription, unpackWithFrame = true) +
                readingAuthor(title, readingDescription) + blockDjs.ifEmpty { titleDjs(title, eventType) } + aftershowDjs(subtitle) +
                aftershowDjs(subtitle, LATE_LEAD_IN) + description.orEmpty().lines().flatMap(::aftershowDjs)
        ).distinct()
    }

    /**
     * The time beside a label, whichever side the venue wrote it: "Einlass 19h" and "19:00
     * Einlass" both name the doors (#1141). Label-first is tried first, unless [preferTimeFirst].
     */
    private fun timeBesideLabel(
        text: String,
        labelFirst: Regex,
        timeFirst: Regex,
        preferTimeFirst: Boolean
    ): LocalTime? {
        val (first, second) = if (preferTimeFirst) timeFirst to labelFirst else labelFirst to timeFirst
        return flexTime(first.find(text)) ?: flexTime(second.find(text))
    }

    /** A [LocalTime] from a doors/show regex match whose groups are (hour, optional minute), or `null`. */
    private fun flexTime(match: MatchResult?): LocalTime? {
        val hour = match?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val minute = match.groupValues.getOrNull(2)?.toIntOrNull() ?: 0
        return runCatching { LocalTime.of(hour, minute) }.getOrNull()
    }

    companion object {
        /**
         * [text] without its closing link lines: a ticket shortlink and the Facebook event, behind a rule
         * (`---` / `vvk.link/4qvl66o / fb.com/events/…`, event 13788), or a labelled `Tickets hier: https://vvk.link/…`.
         * The ticket link is the night's ticket URL already. A closing line that holds any other text or
         * link (a band's Bandcamp page) ends the footer, and a text with no such line comes back unchanged. A line is read without
         * its bold and italic, `**vvk.link/…**`.
         */
        internal fun withoutLinkFooter(text: String): String? {
            val lines = text.lines()
            var end = lines.size
            var footer = false
            while (end > 0) {
                val line = stripMarkup(lines[end - 1])
                val isLink = FOOTER_LINK.containsMatchIn(line) && FOOTER_REST.matches(line.replace(FOOTER_LINK, ""))
                if (!isLink && !FOOTER_REST.matches(line)) break
                footer = footer || isLink
                end--
            }
            if (!footer) return text
            return lines.subList(0, end).joinToString("\n").ifBlank { null }
        }

        /** A single line break, not the blank line between two paragraphs. */
        private val LINE_BREAK_IN_PARAGRAPH = Regex("""(?<!\n)[ \t]*\n[ \t]*(?!\n)""")

        /** A ticket shortlink or a Facebook event, with or without its scheme. */
        private val FOOTER_LINK =
            Regex("""(?:https?://)?(?:www\.)?(?:vvk\.link|(?:fb|facebook)\.com/events)/\S*""", RegexOption.IGNORE_CASE)

        /** What else a footer line holds: rules, slashes, arrows and a `Tickets (hier):` label. */
        private val FOOTER_REST = Regex("""[\s/|:>\-–—]*(?:tickets?(?:\s+s)?(?:\s+hier)?[\s/|:>\-–—]*)?""", RegexOption.IGNORE_CASE)

        /** Venue category labels the shared [mapEventType] table doesn't cover. "Musik" is live music → CONCERT. */
        private val CATEGORY_SYNONYMS = mapOf("musik" to "CONCERT")

        /**
         * A conjunction right after an act's closing note, which ends that act: `Spy (60s Power Pop) & The Groovy Cellar` (event 16741).
         * The venue can type the `&` twice (#6048). Only the `&` repeats: a second word is the next act's, `… & And Also The Trees`.
         */
        private val CONJUNCTION_AFTER_NOTE = Regex("""\)\s+(?:&|and|und)\s+(?:&\s+)*""", RegexOption.IGNORE_CASE)

        /** A "(genre, origin)" annotation appended to each act in a title, stripped before artist derivation and read for [parseGenre]. */
        private val GENRE_PARENTHETICAL = Regex("""\s*\(([^)]*)\)""")

        /**
         * An act the venue brackets ahead of the night's note, which is the act and not its genre:
         * `CANCELLED (Melanie Baker) - Kneipenabend ab 20:00`.
         */
        private val LEADING_BRACKETED_ACT = Regex("""^\(([^()]+)\)\s*[-–—]\s+\S""")

        /** A bracketed venue note in a title — `[ausverkauft]`, `[pre-sale sold out, 10 tix on the doors]`. */
        private val TITLE_NOTE = Regex("""\s*\[([^\]]*)]""")

        /**
         * A trailing "& more" / "+ more" / "& more live acts": the co-bill split takes the joiner and would bill "more", which is
         * also a band's name, or "more live acts" (#4183).
         */
        private val MORE_ACTS_TAIL = Regex("""\s*[&+]\s*more(?:\s+(?:live\s+)?acts?)?\s*$""", RegexOption.IGNORE_CASE)

        /**
         * A title's after-show tail, `Sudden Infant + Eure Wunden -> ab 22uhr Contravolta DJ Chaos` (#6210): an arrow or a spaced dash, `ab` or
         * `after`, a clock, and the rest. It bills nobody, because the name after the clock does not say which part is the DJ.
         */
        private val AFTERSHOW_TITLE_TAIL =
            Regex(
                """(?:\s*(?:-+>|→)|\s+[-–—])\s*(?:ab|after)\s*\d{1,2}(?:[:.]\d{2}\s*(?:uhr|h)?|\s*(?:uhr|h))(?!\w).*$""",
                RegexOption.IGNORE_CASE
            )

        /** The colon after a night's `mit`, which the shared with-frame reads only bare: `Weihnachtstrinken mit: Klinge Komplex` (#4183). */
        private val MIT_COLON = Regex("""\s+mit:\s+""", RegexOption.IGNORE_CASE)

        /** `w/ members of Big Eater`: the band's members play, so the band is the act. */
        private val MEMBERS_OF = Regex("""\b(?:members|mitglieder)\s+(?:of|von)\s+""", RegexOption.IGNORE_CASE)

        /** The night's name before its act: "Berlin Release Show von Angela Aux" bills Angela Aux (#2099). */
        private val RELEASE_SHOW_OF =
            Regex("""^.*?\brelease(?:[\s-]*(?:show|party|konzert))?\s+(?:von|of|by)\s+""", RegexOption.IGNORE_CASE)

        /** A quoted album after `w/`: `Angela Aux w/ "Das Nichts macht Kopien von sich selbst"` names a work, not an act. */
        private val QUOTED_WORK = Regex("""\s+w/\s*["„“][^"„“”]*["“”]""", RegexOption.IGNORE_CASE)

        /** A quoted show name right after an act's annotation: `ASTORE (P38 GANG, IT) "Non è un live rap"` bills ASTORE (event 13880). */
        private val QUOTED_SHOW_AFTER_ANNOTATION = Regex("""(?<=[)\]])\s*["„“][^"„“”]+["“”]""")

        /** A quoted album's tour after the act: `GLUT 'BURN' Tour 2027 + special guest` bills GLUT (event 12195). */
        private val QUOTED_TOUR = Regex("""\s+['‘’"„“][^'‘’"„“”]+['‘’"“”]\s+tour(?:\s+\d{4})?\b""", RegexOption.IGNORE_CASE)

        /** The sold-out banner, at the start of the subtitle or of a description paragraph: "---> Ausverkauft / Sold Out / …". */
        private val SOLD_OUT_BANNER = Regex("""^\W*(?:ausverkauft|sold\s*out)\b""", RegexOption.IGNORE_CASE)

        /** A door-ticket notice the venue writes where the promoter goes, `Nur 10 Tickets an der Abendkasse!`: the night's price note (#4886). */
        private val TICKET_NOTICE = Regex("""\b(?:tickets?|abendkasse|vorverkauf|ausverkauft)\b""", RegexOption.IGNORE_CASE)

        /** Promoters whose own name carries an "&", which would otherwise split them. */
        private val JOINED_PROMOTERS = listOf("""thirsty\s*&\s*miserable""", """old\s*&\s*fast\b""")

        /** One promoter inside a span: a [JOINED_PROMOTERS] name, or a run between ",", "&", "+" and a spaced " / ". */
        private val PROMOTER_TOKEN =
            Regex("""\s*(?:${JOINED_PROMOTERS.joinToString("|")})|(?:[^,&+/]|(?<!\s)/|/(?!\s))+""", RegexOption.IGNORE_CASE)

        /** The venue's short forms for a promoter it credits in full elsewhere. */
        private val PROMOTER_ABBREVIATIONS = mapOf("lls" to "little league shows")

        /**
         * The "presents" word and anything after it — "prsnts:", "present:", "pres.:", "prsnts a … festival:" — or its German
         * invitation, "Beatz aus der Kurve & Else Jahn Kurve laden ein zum" (#4183).
         */
        private val PRESENTS_TAIL =
            Regex("""\s*\b(?:presents?|prsnts?|prstns|pres\.?|laden\s+ein|lädt\s+ein)(?!\w).*$""", RegexOption.IGNORE_CASE)

        /** A tagline after the name, "m:soundtrack: bridging the psychedelic traditions …"; a colon inside a name has no space after it. */
        private val TAGLINE_TAIL = Regex(""":(?:[\s\u00A0].*)?$""")

        /** The words the venue labels its doors time with. */
        private const val DOORS_WORDS = """(?:doors|einlass)"""

        /** The words the venue labels its start time with; "Konzert" and "Lesung" are the house format's own ("19:00 Einlass - 20:00 Konzert"). */
        private const val SHOW_WORDS = """(?:show|beginn|konzert|lesung|start)"""

        /** An hour with an optional `:mm`, the two capture groups [flexTime] reads. */
        private const val CLOCK = """(\d{1,2})(?:[:.](\d{2}))?"""

        /** Doors time after its label — "Einlass: 18:30 Uhr", "Einlass 19h". */
        private val DOORS_LABEL_FIRST = Regex("""$DOORS_WORDS\s*:?\s*$CLOCK""", RegexOption.IGNORE_CASE)

        /** Doors time before its label — "19:00 Einlass", "19h Einlass". */
        private val DOORS_TIME_FIRST = Regex("""$CLOCK\s*(?:h|uhr)?\s+$DOORS_WORDS""", RegexOption.IGNORE_CASE)

        /** Show time after its label — "Beginn 20h", "Konzert: 20:00". */
        private val SHOW_LABEL_FIRST = Regex("""$SHOW_WORDS\s*:?\s*$CLOCK""", RegexOption.IGNORE_CASE)

        /** Show time before its label — "20:00 Konzert", "20h Beginn". */
        private val SHOW_TIME_FIRST = Regex("""$CLOCK\s*(?:h|uhr)?\s+$SHOW_WORDS""", RegexOption.IGNORE_CASE)

        /** A Time line that opens with a clock, "19:00 Einlass …", and so writes each time before its label. */
        private val LEADING_CLOCK = Regex("""^\s*\d{1,2}[:.]\d{2}\s*(?:h|uhr)?\s+\p{L}""", RegexOption.IGNORE_CASE)
    }
}

/**
 * The genres one "(genre, origin)" annotation names, with the origin left out — see [SchokoladenOverviewPageScraper.parseGenre].
 * A one-part annotation stays only when the normalizer reads a genre in it and it is no sold-out note: `CAVA (Record Release
 * Day 1)` and `(ausverkauft)` are not genres (events 4482, 10888), while the coined `(ghost-pop)` is.
 */
private fun genresFromAnnotation(annotation: String): List<String> {
    val parts = annotation.split(',').map { it.trim() }.filter { it.isNotBlank() }
    val genres =
        when {
            parts.size < 2 -> parts.filter { normalizeGenre(it).isNotEmpty() && !hasSoldOutMarker("($it)") }
            isOrigin(parts.last()) -> parts.dropLast(1)
            isOrigin(parts.first()) -> parts.drop(1)
            namesOnlyGenres(parts.last()) -> parts
            else -> parts.dropLast(1)
        }
    return genres
        .map { part ->
            part
                .split('/')
                .map { it.trim() }
                .filterNot { it.isBlank() || isOrigin(it) }
                .joinToString("/")
        }.filter { it.isNotBlank() }
}

/**
 * Whether [note] follows a `DJ <name>` act and names no genre the vocabulary knows, so it credits the DJ's label or crew
 * (event 14987). A DJ's genre note stays a genre: `DJ Mietze Fiebels (post-punk / new wave)`. An act that is no DJ keeps
 * even an unknown word, because the venue coins genres there: `(ghost-pop)`.
 */
private fun isDjCreditNote(
    title: String,
    note: MatchResult
): Boolean =
    DJ_ACT_BEFORE_NOTE.containsMatchIn(title.substring(0, note.range.first)) &&
        note.groupValues[1]
            .split(',')
            .flatMap { it.split(ANNOTATION_PIECE_SEPARATOR) }
            .none { isGenreLabel(it.trim()) }

/** Two or three capitalised words after a spaced dash at the end of the title. */
private val READING_AUTHOR_TAIL = Regex("""\s[-–—]\s+(\p{Lu}\p{Ll}+(?:[\s-]\p{Lu}\p{Ll}+){1,2})\s*$""")

/**
 * A reading's author after the title's last dash, `Lesung: Punktraditionen … - Joachim Hiller` (event 20279).
 * Billed only when the description gives the name a paragraph of its own: a book's subtitle after a dash is capitalised too.
 */
private fun readingAuthor(
    title: String,
    description: String?
): List<ScrapedArtist> {
    val name = READING_AUTHOR_TAIL.find(title)?.groupValues?.get(1) ?: return emptyList()
    if (description == null || description.lines().none { it.trim() == name } || isNonArtistName(name)) return emptyList()
    return listOf(ScrapedArtist(name = name, role = ArtistRole.HEADLINER, titleDerived = true))
}

/** A `DJ <name>` act that ends where the note starts, opening the title or after a `+`, `&` or `,`. */
private val DJ_ACT_BEFORE_NOTE = Regex("""(?:^|[+&,])\s*(?:gast[\s-]?)?djs?\s+[^+&,()\[\]]+$""", RegexOption.IGNORE_CASE)

/**
 * The DJs a non-concert night bills in its title with a `+ DJ` act, `Kneipenabend / Bar Night + DJ Pivnoy Cowboy (…)`
 * (event 14987), or with a `w/ DJs` list, `in between days special w/ DJs future sailor & monophonic & jim avignon` (event 11908).
 * Each is read as [aftershowDjs] reads a subtitle. A concert title bills its acts through the shared splitter.
 */
private fun titleDjs(
    title: String,
    eventType: String?
): List<ScrapedArtist> {
    if (eventType == EventType.CONCERT.name) return emptyList()
    val leadIn = TITLE_DJ_LEAD_IN.find(title) ?: return aftershowDjs(title, TITLE_WITH_DJS)
    return aftershowDjs(title.substring(leadIn.range.first))
}

/** The `+` in front of a `DJ` act in a title. */
private val TITLE_DJ_LEAD_IN = Regex("""\+\s*(?=(?:gast[\s-]?)?djs?\s)""", RegexOption.IGNORE_CASE)

/** A night's name and the `w/` before its `DJs`, capturing the list from its label: `in between days special w/ DJs future sailor & …`. */
private val TITLE_WITH_DJS = Regex("""^.*?\bw/\s*((?:gast[\s-]?)?djs?\s.+)$""", RegexOption.IGNORE_CASE)

/**
 * A two- or three-letter country or city code, possibly two of them ("bln/aus"), or a place the
 * venue spells out. A [SHORT_GENRES] word has the shape of a code and is not one: `Beat/Mod` lost
 * its `Mod` (#2327).
 */
private fun isOrigin(part: String): Boolean = (ORIGIN_CODE.matches(part) && part.lowercase() !in SHORT_GENRES) || part.lowercase() in ORIGIN_PLACES

/**
 * Whether every piece of an annotation's last part is a genre the vocabulary knows, so the part is
 * not the origin: `(Rocksteady, Reggae & Jamaican Jazz)` lost its reggae (events 14178, 14179).
 * A place in any piece keeps the whole part out: `punk - Athen`, `Norwich/UK`.
 */
private fun namesOnlyGenres(part: String): Boolean = part.split(ANNOTATION_PIECE_SEPARATOR).all { it.isNotBlank() && isGenreLabel(it.trim()) }

/** What joins the pieces of one annotation part: `&`, `/` or a spaced dash. */
private val ANNOTATION_PIECE_SEPARATOR = Regex("""\s+&\s+|/|\s+-\s+""")

/** A country or city code inside an annotation — "uk", "bln", "aus", "bln/tlv". */
private val ORIGIN_CODE = Regex("""[a-z]{2,3}(?:\s*/\s*[a-z]{2,3})*""", RegexOption.IGNORE_CASE)

/** Genres of two or three letters, which [ORIGIN_CODE] would take for a code: `(Beat/Mod)`, `(Ska)`, `(HC/ Potsdam)`. */
private val SHORT_GENRES = setOf("mod", "ska", "emo", "pop", "dub", "rap", "hc")

/** The places the venue spells out instead of coding, as met in its titles. */
private val ORIGIN_PLACES =
    setOf(
        "berlin",
        "potsdam",
        "hamburg",
        "bernau",
        "aachen",
        "leipzig",
        "dresden",
        "neuruppin",
        "oberbillig",
        "warsaw",
        "basque country",
        "ho chi minh city"
    )

/**
 * The DJs a subtitle bills after the show (#2327): `& after 22h: DJ Mietze Fiebels (post-punk /
 * …)`, `& after 22h: Under the Wires w/ DJs Mr Cigarette Butt & Moppi Galoppi`, `+ DJ
 * Calamidades Lola`. The `(genre)` notes go, and so does a night's name before `w/`. Each name
 * loses its `DJ`/`DJs` label or its `DJ-Set`/`DJ night`/`DJ-Team`/`DJs` suffix
 * (`Everything Crash DJ-Set`), and an `aka` alias. A `/` without spaces stays inside a name:
 * `fragil/stabil` is one night. A subtitle without the lead-in, or with no DJ after it, is not read.
 */
private fun aftershowDjs(
    subtitle: String?,
    leadIn: Regex = AFTERSHOW_LEAD_IN
): List<ScrapedArtist> {
    val lineup =
        leadIn
            .find(subtitle.orEmpty())
            ?.takeIf { DJ_WORD.containsMatchIn(it.value) }
            ?.groupValues
            ?.get(1) ?: return emptyList()
    val names =
        lineup
            .replace(DJ_NOTE, "")
            .replace(GUEST_TAIL, "")
            .replace(PLUS_ONE, "")
            .let { it.substringAfter(NIGHT_WITH, it) }
    return names
        .split(DJ_HARD_SEPARATOR)
        .flatMap { splitSegmentOnConjunctions(it) }
        .map { name ->
            name
                .split(ALIAS)
                .first()
                .replace(DJ_LABEL, "")
                .replace(DJ_SUFFIX, "")
                .trim()
        }.filterNot { it.isBlank() || isNonArtistName(it) || it.split(WHITESPACE).size > MAX_DJ_NAME_WORDS }
        .distinct()
        .map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
}

/**
 * `PARTY` for a concert whose [subtitle] or [description] names a DJ after the show (#6982). The venue writes it on one line,
 * `& after 22h: DJ Mietze Fiebels`, or in the description as `and after the concert:` with the DJs on the next line. The
 * same words without a DJ say nothing about a party.
 */
private fun extraTypes(
    eventType: String?,
    subtitle: String?,
    description: String?
): Set<EventType> {
    val goesOn = eventType == EventType.CONCERT.name && (namesAftershowDj(subtitle) || namesAftershowDj(stripMarkupOrNull(description)))
    return if (goesOn) setOf(EventType.PARTY) else emptySet()
}

/** Whether a line of [text] opens with an after-show lead-in and has a DJ, on that line or, after a bare lead-in, on the next one. */
private fun namesAftershowDj(text: String?): Boolean {
    val lines =
        text
            .orEmpty()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    return lines.withIndex().any { (index, line) ->
        val leadIn = AFTER_THE_SHOW.find(line)
        val isBare = leadIn?.value == line
        val lineup = if (isBare) lines.getOrNull(index + 1).orEmpty() else line
        (leadIn != null || AFTERSHOW_LEAD_IN.containsMatchIn(line)) && DJ_WORD.containsMatchIn(lineup)
    }
}

/**
 * The genres of the aftershow DJ's notes, `& after 22h: DJ Sol Tight (Psycho Keller) (glam-punk, soul, indie-rock, disco)`
 * (event 15460). A DJ's note also names a crew or a promise (`Nur Hits - von ikkimel zu Vicky Leandros`), so only
 * [knownGenreLabels] stay.
 */
private fun aftershowGenres(subtitle: String?): List<String> {
    val lineup = listOf(AFTERSHOW_LEAD_IN, LATE_LEAD_IN).firstNotNullOfOrNull { it.find(subtitle.orEmpty()) }?.groupValues?.get(1) ?: return emptyList()
    return DJ_NOTE
        .findAll(lineup)
        .flatMap { note ->
            knownGenreLabels(
                note.value
                    .trim()
                    .removePrefix("(")
                    .removeSuffix(")")
                    .split(NOTE_GENRE_SEPARATOR)
            )
        }.toList()
}

/** The pieces that name a genre the vocabulary knows ([isGenreLabel]), trimmed; any other piece is dropped. */
private fun knownGenreLabels(pieces: List<String>): List<String> = pieces.map { it.trim() }.filter { it.isNotEmpty() && isGenreLabel(it) }

/** What parts the genres of a DJ's note: `,`, `/`, `&` or an ellipsis, `(gay / glam / punk / … / house ... vinyl)` (event 15461). */
private val NOTE_GENRE_SEPARATOR = Regex("""\s*(?:[,/&]|\.{2,}|…)\s*""")

/**
 * The aftershow lead-in, capturing the lineup after it: `& after 22h:`, a `+` straight before a `DJ` or `Gast DJ` label,
 * `+ bar dj-set w/` (event 21207), or a description line's `Aftershow DJ's,` (event 16741).
 */
private val AFTERSHOW_LEAD_IN =
    Regex(
        """^\W*(?:after\s+\d{1,2}(?::\d{2})?\s*h?\s*:|\+\s*(?=(?:gast[\s-]?)?djs?\s)|\+\s*bar[\s-]?dj[\s-]?set\s+w/|aftershow\s+dj'?s?\s*[,:])\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

/**
 * Two more lead-ins, before a `DJ` label and in a subtitle only: `& nach 22 uhr: DJs …` (event 11907), `& after midnight DJs …`
 * (13219). A description repeats the latter in a paragraph that goes on with the styles, and those would read as DJs.
 */
private val LATE_LEAD_IN =
    Regex(
        """^\W*(?:nach\s+\d{1,2}(?:[:.]\d{2})?\s*(?:h|uhr)?\s*:|(?:after\s+midnight|nach\s+mitternacht)\s*:?)\s*(?=(?:gast[\s-]?)?djs?\s)(.+)$""",
        RegexOption.IGNORE_CASE
    )

/**
 * The words that open a line about the time after the show: `& after 22h:`, `& nach 22 uhr:`, `& after midnight DJs …`, `and after the concert:`,
 * `+ aftershow bar-dj-set`. Wider than [AFTERSHOW_LEAD_IN], which bills names: this one only says that the night goes on. A clock
 * needs its colon, so a bio's `After 10 years as a DJ` is none.
 */
private val AFTER_THE_SHOW =
    Regex(
        """^\W*(?:(?:and|und)\s+)?(?:(?:after|nach)\s+\d{1,2}(?:[:.]\d{2})?\s*(?:h|uhr)?\s*:|(?:after\s+midnight|nach\s+mitternacht)\s*:?(?=\s*djs?\b)|""" +
            """(?:after\s+the|nach\s+(?:dem|der))\s+(?:concert|show|konzert)\s*:|after[\s-]?show\b:?)""",
        RegexOption.IGNORE_CASE
    )

/** A DJ in any spelling, `DJs`, `DJ-Set`, `DJ's`; `DJ TBA` names none. */
private val DJ_WORD = Regex("""\bdjs?\b(?!:?\s*tb[ac]\b)""", RegexOption.IGNORE_CASE)

/** A `(genre)` note after a DJ, closed or cut off by the subtitle's end. */
private val DJ_NOTE = Regex("""\s*\([^)]*(?:\)|$)""")

/** An unnamed guest slot at the end of the lineup, `& Guests`; a collective rule would keep it on the name before. */
private val GUEST_TAIL = Regex("""\s*[&+]\s*guests?\s*$""", RegexOption.IGNORE_CASE)

/** An unnamed extra DJ at the end of the lineup: `& Deejay Sassi +1`. */
private val PLUS_ONE = Regex("""\s*\+\s*\d+\s*$""")

/** The most words a DJ's name runs to; a longer one is the night's name: `No Tears For The Creatures Of The Night DJs`. */
internal const val MAX_DJ_NAME_WORDS = 4

/** A night's name before its DJs: `Under the Wires w/ DJs …`. */
private const val NIGHT_WITH = " w/ "

/** Comma, plus and a spaced slash part two DJs: `Emily Jones / Natalie Stardust`. A bare slash does not, because `fragil/stabil` is one name. */
private val DJ_HARD_SEPARATOR = Regex("""\s*[,+]\s*|\s+/\s+""")

/** The `DJ` / `DJs` / `Gast DJ` label in front of a name, with or without a colon: `Gast DJ Christian Krach` (#4886), `DJ: Kingston Headroll`. */
internal val DJ_LABEL = Regex("""^(?:gast[\s-]?)?djs?:?\s+""", RegexOption.IGNORE_CASE)

/** A format word after a name: `Everything Crash DJ-Set`, `fragil/stabil DJ night`, `Fish'n'Candy DJ-Team`, `Kreuzgut.Disko DJs`. */
private val DJ_SUFFIX = Regex("""\s+dj(?:s|[\s-]?(?:set|team|night))?$""", RegexOption.IGNORE_CASE)

/** A second name for the same DJ, `DJ Don Kamisi aka Schapur`; the first one is kept. */
private val ALIAS = Regex("""\s+a\.k\.a\.?\s*|\s+aka\s+""", RegexOption.IGNORE_CASE)
