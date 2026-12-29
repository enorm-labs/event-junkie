package de.norm.events.scraper.tempodrom

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.H_MM_FORMATTER
import de.norm.events.scraper.PADDED_GERMAN_DATE
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.disclosurePanel
import de.norm.events.scraper.isNonArtistName
import org.jsoup.nodes.Document
import java.time.LocalTime

/**
 * Pure HTML parser for a Tempodrom `/event/<slug>/` page, read for what the listing's JSON-LD
 * lacks: the promoter, the comedy a fallback night's blurb names, a tribute night's band, and a move to another house.
 *
 * Every page credits it once, in a `div.copy` below the share links: `Veranstalter <a
 * href=http://www.trinitymusic.de>Trinity Music GmbH</a>`. The link is the promoter's own site.
 * The blurb's "präsentiert von Radio Eins" names a media partner, not a promoter, so it is never
 * read (#2653). A double-encoded credit ("KonzertbÃ¼ro Augsburg") is decoded once more where that yields valid UTF-8.
 *
 * A comedian billed by name alone is a fallback `CONCERT` in the listing. The page's Beschreibung
 * often says what the night is: "The iconic standup comedian Shaden …". A whole-word comedy cue
 * there, or in the title and format line, types the night [EventType.COMEDY] ([addComedyType],
 * #3380). The promoter credit is outside the Beschreibung, so "The Comedy Cornershop" is no cue:
 * that promoter also books a night whose blurb names no comedy.
 *
 * A tribute night's format line names its band after `performed by`. Without that, the listing bills the show's title
 * ("NIGHTS ON BROADWAY: Anniversary Tour '27" / "60 Jahre BEE GEES - 20 Jahre BEE GEES Tribute"). The blurb then names the band:
 * "NIGHT FEVER gilt als die erfolgreichste … BEE GEES Tribute-Band", so that band is billed instead ([addTributeBand], #3828).
 *
 * A production's tagline names its act: "… - Featuring BOB DAWN & Band - …" bills `Bob Dawn`, not "The Elvis Story" ([addFeaturedAct], #5193, #5211).
 *
 * A show moved to another house carries `<a class="btn big-btn relocated">Veranstaltung wurde verlegt</a>` where the ticket button would be.
 * Its JSON-LD says `EventCancelled` beside "verlegt ins Huxley's neue Welt", so the listing reads it `CANCELLED`. The badge is the venue's own
 * word for this page, so it outranks the JSON-LD: the row becomes `RELOCATED`, and the subtitle names where it went ([addRelocation], #3576).
 *
 * A run (Roncalli, Holiday on Ice) prints a date range and no clock in the JSON-LD, and its Beschreibung lists every show in a table,
 * `Do. | 17.12.2026 | 18:00 Uhr`. The row starts at the first show on its first day ([addScheduleStart], #4821).
 *
 * The Beschreibung stays plain on purpose (#6023): it bolds acts (`**Polyphia**`), but it is never stored, only read.
 *
 * @see TempodromOverviewPageScraper for the listing parser, which supplies every other field.
 * @see <a href="https://www.tempodrom.de/event/jill_scott_2026-10-06_20/">A Tempodrom event page</a>
 */
class TempodromDetailPageScraper {
    /**
     * [event] with every field the page adds: the promoter, the comedy type, a tribute band, a featured act, a run's start, a move,
     * then the text read for genres.
     */
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent =
        listOf(::addPromoter, ::addComedyType, ::addTributeBand, ::addFeaturedAct, ::addScheduleStart, ::addRelocation, ::addGenreText)
            .fold(event) { enriched, step -> step(enriched, document) }

    /**
     * [event] starting at the first show the Beschreibung's schedule lists on its [ScrapedEvent.eventDate], when the listing
     * gave no clock. A day with two shows, `15:00 + 19:00 Uhr`, starts at the first. [event] unchanged when it has a start,
     * or when the schedule lists no show on that day.
     */
    fun addScheduleStart(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent {
        if (event.startTime != null) return event
        val day = event.eventDate.format(PADDED_GERMAN_DATE)
        val clock =
            description(document)
                ?.let(SCHEDULE_ENTRY::findAll)
                ?.firstOrNull { it.groups["day"]?.value == day }
                ?.groups
                ?.get("clock")
                ?.value
                ?: return event
        return event.copy(startTime = LocalTime.parse(clock, H_MM_FORMATTER))
    }

    /**
     * [event] billing the band the Beschreibung names, when the format line bills a tribute or a show of another artist's
     * songs ([TRIBUTE_SHOW]) and names no band after `performed by`. [event] unchanged when the blurb names none: a show
     * that names no band keeps what the listing billed, which is no act for a [TRIBUTE_SHOW] line (#4341).
     */
    fun addTributeBand(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent {
        val subtitle = event.subtitle ?: return event
        val tribute = TRIBUTE.containsMatchIn(subtitle) || TRIBUTE_SHOW.containsMatchIn(subtitle)
        if (!tribute || PERFORMED_BY.containsMatchIn(subtitle)) return event
        val band =
            description(document)
                ?.let(TRIBUTE_BAND::find)
                ?.groupValues
                ?.get(1)
                ?.let(::deshout)
                ?.takeUnless(::isNonArtistName)
                ?: return event
        return event.copy(artists = listOf(ScrapedArtist(band, ArtistRole.HEADLINER)))
    }

    /**
     * [event] billing the act the Beschreibung names in capitals after `- Featuring`, when the listing billed the title as the act.
     * The band and the orchestra after the name are no act of their own. [event] unchanged when the listing billed anything else,
     * or the blurb names no act this way: "featuring Fouad Yammine" in running prose is no tagline. Without that tagline, a subtitle
     * that ends in `Featuring <Name>` names the act: "A Multimedia Poem Featuring Lisa Gerrard" bills `Lisa Gerrard` (#5211).
     */
    fun addFeaturedAct(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent {
        val billed = event.artists.singleOrNull() ?: return event
        if (!billed.name.equals(event.title, ignoreCase = true)) return event
        val featured =
            description(document)?.let(FEATURED_ACT::find)?.groupValues?.get(1)
                ?: event.subtitle
                    ?.let(SUBTITLE_FEATURED_ACT::find)
                    ?.groupValues
                    ?.get(1)
        val act =
            featured
                ?.let(::deshout)
                ?.takeUnless { isNonArtistName(it) || it.equals(billed.name, ignoreCase = true) || it.lowercase() in NOT_A_FEATURED_ACT }
                ?: return event
        return event.copy(artists = listOf(ScrapedArtist(act, ArtistRole.HEADLINER)))
    }

    /** [event] marked `RELOCATED` on the "verlegt" badge, `POSTPONED` on the "Termin verschoben" badge; unchanged otherwise. */
    private fun addRelocation(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent =
        when {
            document.selectFirst(RELOCATED_BADGE) != null -> {
                event.copy(status = EventStatus.RELOCATED.name)
            }

            document.selectFirst(MOVED_BADGE) != null -> {
                event.copy(
                    status = EventStatus.POSTPONED.name,
                    statusNote = newDateSentence(document) ?: event.statusNote
                )
            }

            else -> {
                event
            }
        }

    /**
     * The Beschreibung's "Neuer Termin" sentence, the status note of a show moved to another date. Only that sentence, because Culcha
     * Candela's text also names the house the show was first booked in, which is no destination.
     */
    private fun newDateSentence(document: Document): String? =
        description(document)?.let { text -> SENTENCE_END.split(text).firstOrNull(NEW_DATE_SENTENCE::containsMatchIn) }

    /**
     * [event] with the promoter the page credits, and its website when the credit links one.
     * [event] unchanged when the page credits nobody: a page that loaded is not a failed page.
     */
    fun addPromoter(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent {
        val credit = document.select(CREDIT).firstOrNull { PROMOTER_LABEL.containsMatchIn(it.text()) } ?: return event
        val link = credit.selectFirst("a")
        val name = repairDoubleEncoding((link?.text() ?: credit.text().replaceFirst(PROMOTER_LABEL, "")).trim())
        val website = link?.absUrl("href")?.takeIf { it.startsWith("http") }
        return if (name.isBlank()) {
            event
        } else {
            event.copy(promoters = listOf(name), promoterWebsites = website?.let { mapOf(name to it) }.orEmpty())
        }
    }

    /**
     * [event] typed [EventType.COMEDY] when its type is the fallback and the Beschreibung, the title
     * or the format line names comedy. The venue's word wins over the fallback (ADR-039). A comedian
     * the venue bills only in prose ("sein neues Programm", "Mix aus Humor") counts when the
     * Beschreibung names no music. Prose humour beside acrobatics or choreography bills a stage show, so that night is
     * [EventType.SHOW] (Sixx Paxx, event 16532). [event] unchanged otherwise, so a cued type is never overridden.
     */
    fun addComedyType(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent {
        if (!event.typeIsFallback) return event
        val description = description(document)
        val texts = listOfNotNull(event.title, event.subtitle, description)
        val proseComedy = description != null && COMEDY_PROSE_CUE.containsMatchIn(description) && !MUSIC_CUE.containsMatchIn(description)
        val namedComedy = texts.any { COMEDY_CUE.containsMatchIn(it) }
        return when {
            namedComedy -> event.copy(eventType = EventType.COMEDY.name, typeIsFallback = false)
            proseComedy && SHOW_CUE.containsMatchIn(description) -> event.copy(eventType = EventType.SHOW.name, typeIsFallback = false)
            proseComedy -> event.copy(eventType = EventType.COMEDY.name, typeIsFallback = false)
            else -> event
        }
    }

    /** [event] carrying the Beschreibung as [ScrapedEvent.genreText], so its style words give genres while the text stays unstored (#5790). */
    private fun addGenreText(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent = description(document)?.let { event.copy(genreText = it) } ?: event

    /** The text of the region the "Beschreibung" button opens, or `null` when the page has none. */
    private fun description(document: Document): String? = document.disclosurePanel(ACCORDION_BUTTON, DESCRIPTION_LABEL)?.text()

    /** [text] read back as UTF-8 when its characters are the Latin-1 view of UTF-8 bytes: `Ã¼` is `ü`. */
    private fun repairDoubleEncoding(text: String): String {
        if (!DOUBLE_ENCODED.containsMatchIn(text) || text.any { it.code > LATIN_1_MAX }) return text
        val decoded = String(text.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
        return if (decoded.contains(REPLACEMENT_CHARACTER)) text else decoded
    }

    private companion object {
        /** The block that holds the promoter credit. */
        const val CREDIT = "div.copy"

        /** The badge that replaces the ticket button on a show moved to another house. */
        const val RELOCATED_BADGE = "a.big-btn.relocated"

        /** The badge that replaces the ticket button on a show moved to another date. */
        const val MOVED_BADGE = "a.big-btn.moved"

        private val SENTENCE_END = Regex("""(?<=[.!?])\s+(?=\p{Lu})""")

        /** The sentence that names the new date: "Neuer Termin ist der 18.04.2027." */
        private val NEW_DATE_SENTENCE = Regex("""\bneuer?\s+Termin\b""", RegexOption.IGNORE_CASE)

        /** An accordion button: "Beschreibung", "Hinweis zur Einlasskontrolle". */
        const val ACCORDION_BUTTON = "button.acc-button[aria-controls]"

        /** The label of the button that opens the blurb. The house rules sit behind another button. */
        const val DESCRIPTION_LABEL = "Beschreibung"

        /** A word that bills a comedy night: "standup comedian", "Ein Abend voller Comedy", "Kabarettistin". */
        val COMEDY_CUE = Regex("""\b(?:comedy|comedians?|stand-?up|kabarett(?:ist(?:in|en)?)?)\b""", RegexOption.IGNORE_CASE)

        /**
         * Prose that bills a comedian without the word: a stage programme, humour, laughs, a punchline. Read only from the
         * Beschreibung and only beside no [MUSIC_CUE], because a band's blurb can joke too.
         */
        val COMEDY_PROSE_CUE =
            Regex(
                """(?<!\p{L})(?:(?:solo|bühnen)-?programm|(?:neue[ns]?|aktuelle[ns]?|zweite[ns]?|dritte[ns]?|vierte[ns]?|fünfte[ns]?)\s+(?:solo-?)?programm""" +
                    """|humor|lach(?:en|er|muskeln|t)(?!\p{L})|witzig|pointe)""",
                RegexOption.IGNORE_CASE
            )

        /** A word that bills a stage show, which makes a blurb's humour part of the show: "Akrobatik", "Choreografien". */
        val SHOW_CUE = Regex("""(?<!\p{L})(?:akrobatik|choreogra(?:f|ph)ie[n]?)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** A word that bills music, which keeps a blurb with a joke in it a concert (Passenger's "mit Humor"). */
        val MUSIC_CUE = Regex("""(?<!\p{L})(?:album|songs?|band|konzert|live-?band|single|hits?)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** A format line that bills a tribute: "20 Jahre BEE GEES Tribute", "A Tribute to the BEE GEES". */
        val TRIBUTE = Regex("""\btribute\b""", RegexOption.IGNORE_CASE)

        /**
         * A band in capitals that the blurb calls a tribute band: "NIGHT FEVER gilt als die erfolgreichste … Tribute-Band".
         * Capitals only, so a sentence's opening words are never part of the name.
         */
        val TRIBUTE_BAND = Regex("""\b(\p{Lu}[\p{Lu}\p{N}&'’-]*(?:\s+[\p{Lu}\p{N}&'’-]+)*)\s+gilt\s+als\b[^.]*?\b(?i:tribute[\s-]?band)\b""")

        /**
         * An act in capitals after a tagline's `- Featuring`: "… - Featuring BOB DAWN & Band - …" is `BOB DAWN`. Each word ends
         * where a lowercase letter would follow, so "& Band" stays out, and a word joined by `&` to another in capitals stays in.
         */
        val FEATURED_ACT = Regex("""\s[-–]\s+Featuring\s+(\p{Lu}[\p{Lu}\p{N}'’.-]*(?!\p{L})(?:\s+(?:&\s+)?\p{Lu}[\p{Lu}\p{N}'’.-]*(?!\p{L}))*)""")

        /** A name of up to four capitalised words that ends a subtitle after `Featuring`: "A Multimedia Poem Featuring Lisa Gerrard". */
        val SUBTITLE_FEATURED_ACT = Regex("""\bFeaturing\s+(\p{Lu}[\p{L}'’.-]*(?:\s+\p{Lu}[\p{L}'’.-]*){0,3})\s*$""")

        /** What a tagline features that is no act: "Featuring Special Guests". */
        val NOT_A_FEATURED_ACT = setOf("special guests", "special guest", "guests")

        /**
         * A schedule day and its first clock, as a table row reads in text: `Do. 17.12.2026 18:00 Uhr`, `Freitag 26.02.2027 16:00 Uhr + 19:30 Uhr`.
         * The clock must be followed by `Uhr` or `+`, so a date in running prose that a number follows is no show.
         */
        val SCHEDULE_ENTRY = Regex("""\b(?<day>\d{2}\.\d{2}\.\d{4})[\s\u00A0]+(?<clock>(?:[01]?\d|2[0-3]):[0-5]\d)[\s\u00A0]*(?:Uhr\b|\+)""")

        /** The label in front of the promoter's name. */
        val PROMOTER_LABEL = Regex("""^\s*Veranstalter(?:\*in)?\s*:?\s*""", RegexOption.IGNORE_CASE)

        /** A UTF-8 lead byte read as Latin-1 (`Ã`, `Â`) followed by a continuation byte. */
        val DOUBLE_ENCODED = Regex("""[\u00C2-\u00C3][\u0080-\u00BF]""")

        const val LATIN_1_MAX = 0xFF
        const val REPLACEMENT_CHARACTER = '\uFFFD'
    }
}
