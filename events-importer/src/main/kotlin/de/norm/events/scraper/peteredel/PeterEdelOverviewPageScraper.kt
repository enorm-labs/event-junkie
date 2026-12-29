package de.norm.events.scraper.peteredel

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistList
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dashedQuotedShowActs
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.extractSupportFromSubtitle
import de.norm.events.scraper.forChildren
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.inferVenueFormatType
import de.norm.events.scraper.isClosedToPublic
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.knownGenresInStyleTail
import de.norm.events.scraper.knownSoloPerformer
import de.norm.events.scraper.lastPathSegment
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.parseTitleStatus
import de.norm.events.scraper.peteredel.PeterEdelOverviewPageScraper.Companion.DESCRIPTION_CUES
import de.norm.events.scraper.peteredel.PeterEdelOverviewPageScraper.Companion.VENUE_FORMAT_KEYWORDS
import de.norm.events.scraper.peteredel.PeterEdelOverviewPageScraper.Companion.VENUE_TAG_TYPES
import de.norm.events.scraper.peteredel.PeterEdelOverviewPageScraper.Companion.bookingNoteAndSubtitle
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stripAcademicTitle
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Pure HTML parser for Kulturhaus Peter Edel's `/events/` page.
 *
 * The whole programme, half a year out, is one list of `li.card-event` cards. A card carries its date as
 * an ISO `data-start-date`, the venue's own categories as `data-types="konzert,kinder"`, the ticket state as
 * `data-status`, and the start in its date badge. The title links to the event's own page, which
 * [PeterEdelDetailPageScraper] reads for doors, the ticket shop and the description. That page's last path segment
 * (`flower-face-00004`) is the `sourceId`: up to four children's concerts on one day share one title.
 *
 * - **Type**: a screening the title names ([SCREENING_TITLE]), else the first category in [VENUE_TAG_TYPES]. A card with
 * none falls back to [VENUE_FORMAT_KEYWORDS], [inferUnmarkedTitleType], a support billing and the blurb ([DESCRIPTION_CUES],
 * #2992), else `OTHER`: a default `CONCERT` would mint the name as a headliner. `kinder` marks a children's show (#3796).
 * - **Prices** come from the desktop blocks: presale (`VVK (inkl. Geb.) ab`) and box office (`Abendkasse`). The page
 * renders an unannounced price as `0.00 €` (the event page says `TBA` there), so a zero is no price, never free. A
 * free event has no price blocks but a `card-event__free` line, `Eintritt frei`.
 * - **Promoter** is the card's `Veranstalter:`, unless it is the house itself.
 * - **Artists**: the card names no performer, so [buildArtistList] takes an act only where a support billing confirms
 * one. A quoted show after a dash confirms one too ([dashedQuotedShowActs]), and a concert has three more
 * confirmations ([concertActNames]): a `- mit <name>` tail, a tour, and a quoted work in the subtitle. A talk or a
 * screening names its guest and host in words, `<host> trifft <guest>` among them ([talkActs]).
 * - A booking note in the subtitle (`ZUSATZSHOW!`, `Terminverschiebung …`, a leading `+++ … +++`) goes to
 * [ScrapedEvent.statusNote] ([bookingNoteAndSubtitle]). An `[Abgesagt!]` or `[Achtung: Terminverschiebung!]` title
 * marker sets the status and is stripped from the stored title.
 *
 * @see PETER_EDEL_LIMITATIONS for what the venue does not publish.
 * @see PeterEdelWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.peteredel.de/events/">Kulturhaus Peter Edel</a>
 */
class PeterEdelOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every card from the programme page, in listing order.
     *
     * @param baseUrl the URL the document was fetched from, against which the event pages and flyers resolve.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val cards = document.select("li.card-event")
        logger.info { "Found ${cards.size} event card(s) on the Peter Edel programme" }
        return cards.mapNotNull { parseCardSafely(it, baseUrl) }
    }

    @Suppress("TooGenericExceptionCaught") // Intentional: skip individual malformed cards without aborting the whole import
    private fun parseCardSafely(
        card: Element,
        baseUrl: String
    ): ScrapedEvent? =
        try {
            parseCard(card, baseUrl)
        } catch (e: Exception) {
            logger.warn(e) { "Failed to parse Peter Edel event card, skipping" }
            null
        }

    /** Parses one card, or `null` when it has no title, no usable date or no event page. */
    private fun parseCard(
        card: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val link = card.selectFirst("a.card-event__title-link")
        val rawTitle = link?.text()?.trim().orEmpty()
        val cleanedTitle = cleanEventTitle(rawTitle.replace(CANCELLED_TITLE_MARKER, "").replace(POSTPONED_TITLE_MARKER, ""))
        val title = cleanedTitle.text
        val eventDate = runCatching { LocalDate.parse(card.attr("data-start-date")) }.getOrNull()
        val eventUrl = link?.absUrl("href")?.blankToNull()
        if (title.isBlank() || eventDate == null || eventUrl == null) {
            logger.warn { "Peter Edel card '$rawTitle' lacks a title, a date (${card.attr("data-start-date")}) or an event page, skipping" }
            return null
        }

        val (bookingNote, subtitle) =
            bookingNoteAndSubtitle(
                card
                    .selectFirst(".card-event__subtitle")
                    ?.descriptionText()
                    ?.lines()
                    .orEmpty()
            )
        val statusText = card.textAt(".card-event__status")
        if (isClosedToPublic(subtitle) || isClosedToPublic(statusText)) {
            logger.info { "Skipping Peter Edel event '$title': closed to the public" }
            return null
        }
        val tags = card.attr("data-types").split(',').mapNotNull { it.trim().lowercase().blankToNull() }
        val support = extractSupportFromSubtitle(subtitle)
        val description = card.selectFirst(".card-event__description")?.descriptionText()?.blankToNull()
        val tagType = EventType.SCREENING.name.takeIf { SCREENING_TITLE.containsMatchIn(title) } ?: tags.firstNotNullOfOrNull { VENUE_TAG_TYPES[it] }
        val eventType = tagType ?: typeOf(title, subtitle, hasSupport = support.isNotEmpty(), description = description)
        val event =
            ScrapedEvent(
                title = title,
                subtitle = subtitle,
                genre = danceCafeGenre(subtitle) ?: decadeGenre(subtitle),
                description = description,
                eventType = eventType,
                // A comedian headliner can still type an untyped night: FIL (#4007).
                typeIsFallback = eventType == EventType.OTHER.name,
                eventDate = eventDate,
                startTime = card.textAt(".card-event__badge-time")?.let(::parseTime),
                imageUrl = card.attrAt("img.card-event__image", "src")?.let { runCatching { resolveUrl(baseUrl, it) }.getOrNull() },
                sourceUrl = eventUrl,
                sourceId = sourceIdOf(eventUrl),
                pricePresale = price(card, "vvk-desktop"),
                priceBoxOffice = price(card, "boxoffice-desktop"),
                free = card.selectFirst(".card-event__free") != null,
                soldOut = card.attr("data-status") == SOLD_OUT_STATUS || cleanedTitle.soldOut,
                status = resolveStatus(rawTitle, statusText),
                statusNote = bookingNote,
                promoters = card.select(".card-event__organizer").mapNotNull { organizer(it.text()) },
                artists = actsOf(title, subtitle, support, eventType)
            )
        return event
            .forChildrenIf(childrensShowPhrase(title, subtitle))
            .let { if (CHILDREN_TAG in tags) it.forChildren(CHILDREN_TAG) else it }
    }

    /** The amount in the `card-event__price-block--<[block]>`, `null` for the `0.00 €` of a price not yet announced. */
    private fun price(
        card: Element,
        block: String
    ): BigDecimal? = parsePriceValue(card.textAt(".card-event__price-block--$block .card-event__price-value"))?.takeIf { it.signum() > 0 }

    /** `POSTPONED` for a [POSTPONED_TITLE_MARKER], else the status the title or the card's ticket line states ([parseTitleStatus]), else `SCHEDULED`. */
    private fun resolveStatus(
        rawTitle: String,
        statusText: String?
    ): String =
        EventStatus.POSTPONED.name.takeIf { POSTPONED_TITLE_MARKER.containsMatchIn(rawTitle) }
            ?: parseTitleStatus(rawTitle)
            ?: statusText?.let(::parseTitleStatus)
            ?: EventStatus.SCHEDULED.name

    companion object {
        /** The event page's last path segment, `flower-face-00004`: the venue's own id for the night. */
        fun sourceIdOf(eventUrl: String): String = EventSource.PETER_EDEL.sourceIdPrefix + lastPathSegment(eventUrl)

        /** The organiser, or `null` when it is the house itself: the venue presents its own nights. */
        private fun organizer(name: String): String? = name.trim().blankToNull()?.takeUnless { it.equals(HOUSE_NAME, ignoreCase = true) }

        private const val HOUSE_NAME = "PETER EDEL"

        /** The `data-status` of a sold-out card; an available one reads `tickets-verfuegbar`. */
        private const val SOLD_OUT_STATUS = "ausverkauft"

        /** The `data-types` category of a children's show. */
        private const val CHILDREN_TAG = "kinder"

        /**
         * The venue's `data-types` categories, first match wins: a swing ball (`tanz,konzert`) is a party, a reading with
         * a party after (`lesung,party`) a reading. A talk, a lecture and a live podcast (spelt both ways) are readings. `kinder` types nothing.
         */
        val VENUE_TAG_TYPES: Map<String, String> =
            mapOf(
                "konzert" to EventType.CONCERT.name,
                "party" to EventType.PARTY.name,
                "tanz" to EventType.PARTY.name,
                "comedy" to EventType.COMEDY.name,
                "show" to EventType.SHOW.name,
                "lesung" to EventType.READING.name,
                "gespräch" to EventType.READING.name,
                "vortrag" to EventType.READING.name,
                "livepodcast" to EventType.READING.name,
                "live-podcast" to EventType.READING.name
            )

        /** The `[Abgesagt!]` marker on a cancelled event's title, stripped from the stored title. */
        private val CANCELLED_TITLE_MARKER = Regex("""\s*\[\s*Abgesagt!?\s*]""", RegexOption.IGNORE_CASE)

        /**
         * The `[Achtung: Terminverschiebung!]` marker on the date a show left (event 13421). The new date is a card of its own, so
         * this row is `POSTPONED`; the marker is stripped from the stored title like the cancelled one.
         */
        private val POSTPONED_TITLE_MARKER = Regex("""\s*\[\s*(?:Achtung\s*:\s*)?Terminverschiebung!?\s*]""", RegexOption.IGNORE_CASE)

        /** The styles a dance café names before the word: `Indie & Wave Tanzcafé - mit DJ Iron Henning` (events 13421, 13422). */
        private val TANZCAFE_STYLE = Regex("""([\p{L}&/,\s-]+?)\s+Tanzcaf(?:é|e)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /**
         * A subtitle line that is a note about the booking, not a subtitle: an extra date (`ZUSATZSHOW!`, `Zusatzshow am
         * 20.02.2027 - Tickets jetzt erhältlich!`), a move (`Terminverschiebung auf 29.11.2026!`, `Verschoben vom 08.12.2026
         * auf 24.02.2027`) or a notice (`Hinweis: Veranstaltung verschoben auf 24.02.2027!`). Leading `+` and `*` are decoration.
         */
        private val BOOKING_NOTE =
            Regex(
                """^[+*\s]*(?:zusatz(?:show|konzert|termin)\b|terminverschiebung|hinweis\s*:)|\b(?:verschoben|verlegt)""",
                RegexOption.IGNORE_CASE
            )

        /** A line that opens with a `+++ … +++` note, the subtitle after it: `+++ Zusatztermin … +++ Moderiert von Kai Suttner` (event 14768). */
        private val LEADING_NOTE_SPAN = Regex("""^(\+{3}.+?\+{3})\s*(.*)$""")

        /**
         * Formats this house names in its own words that the shared classifier misses: a talk show
         * is a staged show, silent-film nights are screenings, tea dance and after-work night are
         * parties. A talk (`Klubgespräch`) is a reading, and a sing-along (`Rudelsingen`) or a piano
         * recital is a concert. New jokes (`Rohe neue Scherze`) are comedy. Checked before
         * [inferUnmarkedTitleType], lowercase, first match wins.
         */
        private val VENUE_FORMAT_KEYWORDS: Map<String, String> =
            linkedMapOf(
                "talkshow" to EventType.SHOW.name,
                "stummfilm" to EventType.SCREENING.name,
                "tanztee" to EventType.PARTY.name,
                "tanzcafé" to EventType.PARTY.name,
                "after work" to EventType.PARTY.name,
                "gespräch" to EventType.READING.name,
                "singen" to EventType.CONCERT.name,
                "klavier" to EventType.CONCERT.name,
                "scherze" to EventType.COMEDY.name
            )

        /**
         * The blurb's words for a night the title leaves untyped, first match wins: jokes or a comedian, then a
         * book or a podcast on stage, then a dancefloor, then a Varieté or musical revue, then albums,
         * concerts or an orchestra. The revue goes before the concert because its blurb may name a
         * concert too. `show` is no cue: comedians and singers alike play "live shows" (#3324).
         */
        private val DESCRIPTION_CUES: Map<Regex, String> =
            linkedMapOf(
                Regex("""witze|komiker|comedy|kabarett|stand-?up""", RegexOption.IGNORE_CASE) to EventType.COMEDY.name,
                Regex("""lesung|(?<!\p{L})buch(?:es|s)?(?!\p{L})|podcast""", RegexOption.IGNORE_CASE) to EventType.READING.name,
                Regex("""party|dancefloor|tanzfläche""", RegexOption.IGNORE_CASE) to EventType.PARTY.name,
                Regex("""varieté|variete|musical""", RegexOption.IGNORE_CASE) to EventType.SHOW.name,
                Regex("""album|alben|konzert|concerts?|orchest(?:er|ra)|duett(?:e|s)?""", RegexOption.IGNORE_CASE) to EventType.CONCERT.name
            )

        /** `Secret Screening mit Beau Miles` (event 22229): the venue files it as a live podcast. */
        private val SCREENING_TITLE = Regex("""\bscreening\b""", RegexOption.IGNORE_CASE)

        /** A party's decade: `Party mit DJ's - 90'ziger Jahre` (event 22226), `80er`. */
        private val DECADE = Regex("""(?<![\d\p{L}])([5-9]0)['’]?(?:ziger|er)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** The guest of an evening in the subtitle: `Ein Abend mit Michael Curse Kurth` (event 22216). */
        private val EVENING_WITH = Regex("""^Ein Abend mit\s+(\S.*)$""", RegexOption.IGNORE_CASE)

        /** The guest of a talk series in the title: `Woher Wohin - Veronika Fischer persönlich` (event 22217). */
        private val IN_PERSON = Regex("""\s[-–—]\s+(\S.*?)\s+persönlich$""", RegexOption.IGNORE_CASE)

        /** A format and its guest in the title: `Secret Screening mit Beau Miles` (event 22229). */
        private val FORMAT_WITH_GUEST = Regex("""\smit\s+(\p{Lu}[\p{L}'.-]*(?:\s+\p{Lu}[\p{L}'.-]*){1,3})$""")

        /** A host meeting a guest in the subtitle: `Sören Benn trifft Arne Semsrott` (event 22238). */
        private val MEETS = Regex("""^(\S.*?)\s+trifft\s+(\S.*)$""")

        /** The host in the subtitle: `Moderiert von Kai Suttner` (event 22217). */
        private val HOSTED_BY = Regex("""^Moderiert von\s+(\S.*)$""", RegexOption.IGNORE_CASE)

        /** A concert title's closing `- mit <names>`: `Klassische Adventsmatinée - mit Yannick Rafalimanana` (event 10095). */
        private val BILLED_WITH_TAIL = Regex("""\s[-–—]\s+[Mm]it\s+(\S.*)$""")

        /** A concert title's dash tail that ends in a tour: `Veljanov - Shanderilan Tour` (event 2010). */
        private val TOUR_TAIL = Regex("""\s[-–—]\s+\S.*tour$""", RegexOption.IGNORE_CASE)

        /** `tour` alone or inside a word, as in the subtitle `Die Aufnahmetour - Live in Berlin` (event 2013). */
        private val TOUR_WORD = Regex("tour", RegexOption.IGNORE_CASE)

        /** A quoted work in straight or German quotes: the subtitle `20 Jahre "Apologies to the Queen Mary"` (event 13807). */
        private val QUOTED_WORK = Regex(""""[^"]+"|„[^„“”"]+[“”"]""")

        /** The first dash with spaces around it, which separates the act from the rest of the title. */
        private val TITLE_DASH = Regex("""\s[-–—]\s""")

        /** A title head longer than this names a programme, not an act. */
        private const val MAX_ACT_WORDS = 5

        /**
         * The (booking note, subtitle) pair from the subtitle paragraph's [lines]: a [LEADING_NOTE_SPAN] or a [BOOKING_NOTE] line
         * goes to the note, the rest to the subtitle. Several of either are joined with a space; `null` for none.
         */
        fun bookingNoteAndSubtitle(lines: List<String>): Pair<String?, String?> {
            val notes = mutableListOf<String>()
            val rest = mutableListOf<String>()
            for (line in lines) {
                val span = LEADING_NOTE_SPAN.find(line)
                when {
                    span != null -> {
                        notes += span.groupValues[1]
                        rest += span.groupValues[2]
                    }

                    BOOKING_NOTE.containsMatchIn(line) -> {
                        notes += line
                    }

                    else -> {
                        rest += line
                    }
                }
            }
            return notes.joined() to rest.joined()
        }

        private fun List<String>.joined(): String? = mapNotNull { it.trim().blankToNull() }.joinToString(" ").blankToNull()

        /** The decade a subtitle names ([DECADE]) as its genre tag, `90s`; `null` for none. */
        fun decadeGenre(subtitle: String?): String? = subtitle?.let { DECADE.find(it) }?.let { "${it.groupValues[1]}s" }

        /** The known genres among the styles before `Tanzcafé` ([TANZCAFE_STYLE]), or `null`. */
        fun danceCafeGenre(subtitle: String?): String? = knownGenresInStyleTail(subtitle?.let { TANZCAFE_STYLE.find(it) }?.groupValues?.get(1))

        /** The type from the title and subtitle, else a support billing, else the blurb; `OTHER` without any. */
        fun typeOf(
            title: String,
            subtitle: String?,
            hasSupport: Boolean,
            description: String?
        ): String =
            inferVenueFormatType(title, subtitle, VENUE_FORMAT_KEYWORDS).takeUnless { it == EventType.OTHER.name }
                ?: EventType.CONCERT.name.takeIf { hasSupport }
                ?: description?.let { text -> DESCRIPTION_CUES.entries.firstOrNull { (cue, _) -> cue.containsMatchIn(text) }?.value }
                ?: EventType.OTHER.name

        /**
         * The acts a support billing confirms, else the act before a quoted show (`FIL - "Lieder of the world"`),
         * else a [knownSoloPerformer] (`FIL - MIT NEUER SHOW`), else for a concert the [concertActNames].
         * A party's title names the night, so nothing confirms an act there.
         */
        fun actsOf(
            title: String,
            subtitle: String?,
            support: List<String>,
            eventType: String
        ): List<ScrapedArtist> =
            buildArtistList(title, support).ifEmpty {
                if (eventType == EventType.PARTY.name) {
                    emptyList()
                } else {
                    dashedQuotedShowActs(title).ifEmpty { knownSoloPerformer(title) }.ifEmpty {
                        if (eventType == EventType.CONCERT.name) concertActs(title, subtitle) else talkActs(title, subtitle)
                    }
                }
            }

        /**
         * The guest of a talk, a reading or a screening ([EVENING_WITH], [IN_PERSON], [FORMAT_WITH_GUEST]), then its host
         * ([HOSTED_BY]) as support, as Quatsch bills a host. A host with no guest is the headliner. Without those, a
         * [MEETS] subtitle gives both, each without its academic title; a side left with one word, `Dr. Neu`, bills nobody (#7644).
         */
        fun talkActs(
            title: String,
            subtitle: String?
        ): List<ScrapedArtist> {
            fun talkNames(list: String) = splitSupportActs(list).filterNot(::isNonArtistName)

            fun meetingSide(side: String) = listOf(stripAcademicTitle(side)).filter { it.contains(WHITESPACE) && !isNonArtistName(it) }

            val billedGuest =
                (
                    subtitle?.let { EVENING_WITH.find(it) }
                        ?: IN_PERSON.find(title)
                        ?: FORMAT_WITH_GUEST.find(title)
                )?.groupValues?.get(1)
            val meeting = subtitle?.let { MEETS.find(it) }?.takeIf { billedGuest == null }
            val guests = billedGuest?.let(::talkNames) ?: meeting?.let { meetingSide(it.groupValues[2]) }.orEmpty()
            val hosts =
                subtitle
                    ?.let { HOSTED_BY.find(it) }
                    ?.groupValues
                    ?.get(1)
                    ?.let(::talkNames)
                    ?: meeting?.let { meetingSide(it.groupValues[1]) }.orEmpty()
            val hostRole = if (guests.isEmpty()) ArtistRole.HEADLINER else ArtistRole.SUPPORT
            return guests.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) } +
                hosts.map { ScrapedArtist(name = it, role = hostRole, titleDerived = true) }
        }

        private fun concertActs(
            title: String,
            subtitle: String?
        ): List<ScrapedArtist> =
            concertActNames(title, subtitle)
                .map { stripArtistSuffix(it, fromTitle = true) }
                .filterNot(::isNonArtistName)
                .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }

        /**
         * The names a concert bills without a support act: the names after a `- mit` tail, else the head before the dash
         * when the title or the subtitle names a tour, else the whole title when the subtitle quotes a work.
         * A head longer than [MAX_ACT_WORDS] words gives nothing.
         */
        private fun concertActNames(
            title: String,
            subtitle: String?
        ): List<String> {
            BILLED_WITH_TAIL.find(title)?.let { return splitSupportActs(it.groupValues[1]) }
            val head =
                when {
                    TOUR_TAIL.containsMatchIn(title) || subtitle.orEmpty().contains(TOUR_WORD) -> title.split(TITLE_DASH, limit = 2).first()
                    subtitle.orEmpty().contains(QUOTED_WORK) -> title
                    else -> return emptyList()
                }.trim()
            return listOf(head).filter { it.split(WHITESPACE).size <= MAX_ACT_WORDS }
        }
    }
}
