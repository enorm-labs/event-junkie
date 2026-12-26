package de.norm.events.scraper.modus

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.dashHeadNamedIn
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.knownBillingActs
import de.norm.events.scraper.textLines
import org.jsoup.nodes.Element

/**
 * The event type of a Modus title. The venue states no category, so a title is a concert unless
 * it names another format. Its weekly `Modus Comedy` series is COMEDY: the shared comedy pattern
 * leaves a bare "comedy" alone, because a band can be called that (#2398). A detail page whose
 * [description] says `sounds by` is a DJ night (`Off-Season`, event 14869). A bare `DJ` is no cue:
 * a band's blurb mentions one too. A `… - Aufzeichnung` is the recording of a show: COMEDY when its
 * description names comedy, as event 15566's YouTube show does, else SHOW. A `(Try-Out)` whose description names jokes or
 * comedy is a comedian testing a new programme: COMEDY (event 18564). Any other title whose description names a comedian's
 * trade ([COMEDIAN_CUE]) is a solo programme: COMEDY, as `Yorick Thiede - Polygon` is (#7402).
 */
internal fun modusEventType(
    title: String,
    description: String? = null
): String =
    when {
        isModusComedySeries(title) -> {
            EventType.COMEDY.name
        }

        isShowRecording(title) -> {
            if (description != null && COMEDY_WORD.containsMatchIn(description)) EventType.COMEDY.name else EventType.SHOW.name
        }

        isTryOut(title) && description != null && JOKES.containsMatchIn(description) -> {
            EventType.COMEDY.name
        }

        else -> {
            concertOrDescribedType(inferConcertVenueType(title), description)
        }
    }

/** A concert the description shows to be a DJ night ([SOUNDS_BY]) or a comedian's programme ([COMEDIAN_CUE]); any other type as given. */
private fun concertOrDescribedType(
    type: String,
    description: String?
): String =
    when {
        type != EventType.CONCERT.name || description == null -> type
        SOUNDS_BY.containsMatchIn(description) -> EventType.PARTY.name
        COMEDIAN_CUE.containsMatchIn(description) -> EventType.COMEDY.name
        else -> type
    }

/**
 * The acts a Modus page bills. The comedy series bills its lineup in [description] only, so a
 * listing tile passes `null` and bills nobody. A numbered `… Session 004` keeps its line-up secret
 * and bills nobody (#3751), and so does a show recording, whose title names the show. A comedy or spoken-word night bills the
 * [rosterLineup] of its description. Any other title is read with the `<night> mit <acts>` frame unpacked:
 * `Just Signed! | mit Yasola, Victoria West & PARA` bills the three acts, not the night.
 */
internal fun modusLineup(
    title: String,
    eventType: String,
    description: Element?
): List<ScrapedArtist> =
    when {
        isModusComedySeries(title) -> comedySeriesLineup(description)
        NUMBERED_SESSION.containsMatchIn(title) -> emptyList()
        isShowRecording(title) -> emptyList()
        isTryOut(title) && eventType == EventType.COMEDY.name -> tryOutLineup(title, description)
        else -> rosterLineup(description).takeIf { eventType in ROSTER_TYPES && it.isNotEmpty() } ?: titleLineup(title, eventType, description?.text())
    }

/**
 * The description backs a dashed title's head: `Yorick Thiede - Polygon` bills Yorick Thiede (#7377). A comedy title
 * reads its act from the description too (`Ludwig Benecke`, #7402). A concert's does not, because it would change how
 * a comma bill splits.
 */
private fun titleLineup(
    title: String,
    eventType: String,
    description: String?
): List<ScrapedArtist> =
    buildArtistsForEventType(
        withoutSeriesName(title, eventType),
        subtitle = null,
        eventType = eventType,
        description = description.takeUnless { eventType == EventType.CONCERT.name },
        unpackWithFrame = true
    ).map { it.copy(name = dashHeadNamedIn(it.name, description)) }

/**
 * A comedian's try-out, `Fred Costea – ZWEI (Try-Out)`: the act before the dash, the programme after it, and the
 * description's `Support:` line as the support act (event 18564).
 */
private fun tryOutLineup(
    title: String,
    description: Element?
): List<ScrapedArtist> {
    val act =
        title
            .split(PROGRAMME_DASH, limit = 2)
            .first()
            .replace(TRY_OUT, "")
            .trim()
    val support =
        description
            ?.descriptionText()
            ?.lines()
            .orEmpty()
            .firstNotNullOfOrNull { SUPPORT_LINE.matchEntire(it.trim())?.groupValues?.get(1) }
            ?.trim()
    return listOfNotNull(
        ScrapedArtist(name = act, role = ArtistRole.HEADLINER).takeUnless { act.isEmpty() || isNonArtistName(act) },
        support?.takeUnless(::isNonArtistName)?.let { ScrapedArtist(name = it, role = ArtistRole.SUPPORT) }
    )
}

/**
 * A concert title without its `<series> - ` prefix when the rest is a list of acts:
 * `With a Twist - Goldie333, JnnrHndrxx & ORANYA` bills the three acts (#3751). A rest with no list
 * separator is the act's tour or record (`Yorick Thiede - Polygon`), so that title stays whole.
 * A known duo loses its tour before the split, which would otherwise cut it: `viko & penglord Aquarium on tour 2026`.
 */
private fun withoutSeriesName(
    title: String,
    eventType: String
): String {
    if (eventType != EventType.CONCERT.name) return title
    val withoutTour = title.replace(RECORD_ON_TOUR, "")
    if (knownBillingActs(withoutTour) != null) return withoutTour
    val acts = title.substringAfter(SERIES_SEPARATOR, "")
    return if (ACT_LIST_SEPARATOR.containsMatchIn(acts)) acts else title
}

/** Whether [title] is the venue's own comedy series, whose name is never an act. */
private fun isModusComedySeries(title: String): Boolean = COMEDY_SERIES.containsMatchIn(title)

/**
 * The comedians a `Modus Comedy` page bills: its description is the lineup, one name per line,
 * the host first behind a `Host :` label (`Host :Till Reiners<br>Rebecca Pap<br>…`). A blurb
 * follows the names, so reading stops at the first prose line; a name inside the blurb
 * ("präsentiert von Till Reiners") is never billed (#3217).
 */
internal fun comedySeriesLineup(description: Element?): List<ScrapedArtist> =
    description
        ?.select("p")
        .orEmpty()
        .flatMap { it.textLines() }
        .map { it.replaceFirst(HOST_LABEL, "").trim() }
        .filter { it.isNotEmpty() }
        .takeWhile { !isProse(it) }
        .filterNot { isNonArtistName(it) }
        .distinct()
        .mapIndexed { index, name -> ScrapedArtist(name = name, role = if (index == 0) ArtistRole.HEADLINER else ArtistRole.SUPPORT) }

private const val SERIES_SEPARATOR = " - "

/** A one-word record before `on tour`. Only a known duo may lose it, because the word can also be part of an act's name. */
private val RECORD_ON_TOUR = Regex("""\s+\S+\s+on\s+tour\b.*$""", RegexOption.IGNORE_CASE)

private val ACT_LIST_SEPARATOR = Regex(""",\s|\s&\s""")

private val NUMBERED_SESSION = Regex("""\bsession\s+\d+\s*$""", RegexOption.IGNORE_CASE)

/** `WITH SOUNDS BY`: the venue's words for the DJs of a club night. */
private val SOUNDS_BY = Regex("""\bsounds\s+by\b""", RegexOption.IGNORE_CASE)

/** Whether [title] is the recording of a show before an audience: `falsch, aber lustig - Aufzeichnung`. */
private fun isShowRecording(title: String): Boolean = SHOW_RECORDING.containsMatchIn(title)

private val SHOW_RECORDING = Regex("""\s[-–]\s*Aufzeichnung\s*$""", RegexOption.IGNORE_CASE)

/** A comedian's trade in a description: `der Internet-Nischen-Comedian`, `Ist es Comedy? Ist es Kabarett?`. */
private val COMEDIAN_CUE = Regex("""\b(?:comedy|comedian(?:in)?|kabarett\w*|stand[\s-]?up)\b""", RegexOption.IGNORE_CASE)

private val COMEDY_WORD = Regex("""\bcomedy\b""", RegexOption.IGNORE_CASE)

private fun isTryOut(title: String): Boolean = TRY_OUT.containsMatchIn(title)

private val TRY_OUT = Regex("""\s*\(?\btry-?out\b\)?\s*$""", RegexOption.IGNORE_CASE)

private val JOKES = Regex("""\b(?:comedy|jokes?|witze?)\b""", RegexOption.IGNORE_CASE)

private val PROGRAMME_DASH = Regex("""\s+[-–—]\s+""")

private val SUPPORT_LINE = Regex("""support\s*:\s*(.+)""", RegexOption.IGNORE_CASE)

private val COMEDY_SERIES = Regex("""^modus\s+comedy\b""", RegexOption.IGNORE_CASE)

/** A sentence, a `label: text` line or more than five words: comedian names are one to four words. */
private fun isProse(line: String): Boolean = line.last() in SENTENCE_END || LABEL_COLON.containsMatchIn(line) || line.split(WHITESPACE).size > MAX_NAME_WORDS

private const val SENTENCE_END = ".!?"

private const val MAX_NAME_WORDS = 5

private val LABEL_COLON = Regex("""\w: """)

private val HOST_LABEL = Regex("""^\s*host\s*:\s*""", RegexOption.IGNORE_CASE)
