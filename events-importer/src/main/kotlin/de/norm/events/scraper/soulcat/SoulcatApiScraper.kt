package de.norm.events.scraper.soulcat

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.isClosureNotice
import de.norm.events.scraper.parseTecPage
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.tecDateTime
import de.norm.events.scraper.tecTermNames
import de.norm.events.scraper.tecText
import tools.jackson.databind.JsonNode

/**
 * Pure JSON parser for Soulcat's **The Events Calendar** REST API (`/wp-json/tribe/events/v1/events`).
 *
 * Every event carries a title, a start and an end, and nothing else: no description, image, price,
 * website, venue or organizer. So the title is read for everything:
 *
 * - **`DJ Krawallisch – 60s RnB, Soul & Blues`**: the part before the first dash names the DJs, split
 * on `&`, and the parts after it give the genre. The `DJ` is a role, except for a DJ whose alias
 * carries it ([DJ_IN_ALIAS]).
 * - **The genre is the tags of that tail**, from [normalizeGenre], not the tail itself: the tail is a
 * phrase as often as a list (`Rocksteady Got Soul 60s`, #5055). A night's name or a pick ([NIGHT_NAMES]) is no style.
 * - **`60s RnB & Soul & Blues & RocknRoll – Bartenders Choice`**: a head without `DJ` names no act, and
 * is itself the genre, unless it is the whole title (`60s RnB & Soul`). The house genre `Soul` covers that.
 * - **The tail markers** `VINYL ONLY!`, `FREE ENTRY!` and `Dancers Welcome :)` are cut from the title, and so is a run of
 * asterisks (`**60s **`). `FREE ENTRY` marks the night free. A `VINYL-SESSION` segment stays in the title and is no genre.
 * - **The bar also shows Werder Bremen matches**, filed under the `Fussball` category. Those are skipped.
 * - **A closed day is an event of its own**, titled `closed` or `closed for Christmas` ([isClosureNotice]). It is skipped too.
 *
 * The bar recycles its posts: once a night is past, it moves that post to a later night (post `…-vinyl-only-13` went
 * from 23 November to 7 December, event 12193). So the `sourceId` is the start date and the `slug`
 * (`soulcat:2026-12-07-<slug>`), and a recycled post is a new night, not a moved one. Every night is a DJ night, so a [EventType.PARTY].
 *
 * @see SoulcatWebsiteImporter for the HTTP fetch orchestrator.
 * @see de.norm.events.scraper.parseTecPage for the page shape and the field readers.
 */
class SoulcatApiScraper {
    /** Parses one page of the events endpoint; [parseTecPage] says how a malformed page or event degrades. */
    fun scrapePage(json: String): TecPage = parseTecPage(json, EventSource.SOULCAT, ::toScrapedEvent)

    /** Maps one API event, or `null` for a football match, a closed day or an event without the slug, start or title that identify it. */
    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val football = event.tecTermNames("categories").any { it.equals(FOOTBALL_CATEGORY, ignoreCase = true) }
        val slug = event.stringOrNull("slug")?.takeUnless { football }
        val start = event.tecDateTime("start_date")
        val rawTitle = event.tecText("title")?.takeUnless(::isClosureNotice)
        if (slug == null || start == null || rawTitle == null) return null
        val title = withoutMarkers(rawTitle)
        val parts = title.split(SEGMENT_DASH)
        val djs = DJ_HEAD.matchEntire(parts.first())?.groupValues?.get(1)
        val end = event.tecDateTime("end_date")?.takeIf { it.isAfter(start) }

        return ScrapedEvent(
            title = title,
            eventType = EventType.PARTY.name,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            sourceUrl = event.path("url").asString(""),
            sourceId = "${EventSource.SOULCAT.sourceIdPrefix}${start.toLocalDate()}-$slug",
            genre = genreOf(title, parts, djs != null),
            free = FREE_ENTRY.containsMatchIn(rawTitle),
            artists = djs?.split(NAME_SEPARATOR)?.map { ScrapedArtist(name = withAliasPrefix(it.trim()), role = ArtistRole.DJ) }.orEmpty()
        )
    }

    /**
     * The tags of the segments after the DJs, or of the head of a night with none. A head that is the
     * whole title gives none, and the house genre fills it.
     */
    private fun genreOf(
        title: String,
        parts: List<String>,
        namesDjs: Boolean
    ): String? {
        val tail =
            (if (namesDjs) parts.drop(1) else parts.take(1))
                .map { it.replace(VINYL_SESSION, "").replace(NIGHT_NAMES, "").trim() }
                .filter { it.isNotBlank() }
                .joinToString(", ")
        if (tail.isBlank() || tail == title) return null
        return normalizeGenre(tail).joinToString(", ").ifBlank { null }
    }

    /** [title] without the tail markers, and without the dashes and dots they leave at its end. */
    private fun withoutMarkers(title: String): String =
        MARKER
            .replace(title, " ")
            .replace(ASTERISKS, " ")
            .replace(SPACES, " ")
            .trimEnd { it.isWhitespace() || it in TRAILING_LEFTOVERS }
}

/** The category the bar files its Werder Bremen screenings under. */
private const val FOOTBALL_CATEGORY = "Fussball"

/** The notes a title ends on, none of which belongs in it: `VINYL ONLY!`, `FREE ENTRY!`, `Dancers Welcome :)`. */
private val MARKER = Regex("""(?i)(?:vinyl only|free entry|dancers welcome)\s*[!.]*\s*(?:[:;]\))?""")

/** A run of asterisks the venue decorates a title with: `**60s **`, `*** ***`. */
private val ASTERISKS = Regex("""\*+""")

/** `VINYL-SESSION` names the format of the night, not a style. */
private val VINYL_SESSION = Regex("""(?i)\bvinyl[\s-]?session\b""")

/**
 * The words a tail carries beside its styles that name no style: the night `50’s Heartbreakers` (event 13266), and the DJ's
 * `Frantic Intros` (event 18839), records picked for their opening bars.
 */
private val NIGHT_NAMES = Regex("""(?i)\b50['’]?s\s+heartbreakers\b|\bfrantic\s+intros\b""")

private val FREE_ENTRY = Regex("""(?i)free entry""")

private val SPACES = Regex("""\s{2,}""")

/** What a cut marker leaves behind: the dash before it, the `–>` arrow, the `….` ellipsis. */
private const val TRAILING_LEFTOVERS = "–—->….!"

/** The dash between the DJs and the genre, or the arrow (`–>`) one title uses. */
private val SEGMENT_DASH = Regex("""\s+[–—]>?\s+""")

/** A head that names DJs: `DJ Krawallisch`, `DJs KALULUWA & ICKX`. */
private val DJ_HEAD = Regex("""DJs?\s+(.+)""")

private val NAME_SEPARATOR = Regex("""\s+&\s+""")

/** DJs whose alias is `DJ <name>`, confirmed by the operator: `DJ Kassettendeck` (event 7255), and `DJ Blow-Up`, whom Konrad Tönz bills too. */
private val DJ_IN_ALIAS: Set<String> = setOf("kassettendeck", "blow-up")

private fun withAliasPrefix(name: String): String = if (name.lowercase() in DJ_IN_ALIAS) "DJ $name" else name
