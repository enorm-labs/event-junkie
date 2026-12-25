package de.norm.events.scraper.pas

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.decodeHtmlEntities
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseTecPage
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.tecCostAmounts
import de.norm.events.scraper.tecDateTime
import de.norm.events.scraper.tecDescription
import de.norm.events.scraper.tecFromPrice
import de.norm.events.scraper.tecImageUrl
import de.norm.events.scraper.tecOrganizerNames
import de.norm.events.scraper.tecSourceId
import de.norm.events.scraper.tecTermNames
import de.norm.events.scraper.tecText
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/**
 * Pure JSON parser for PAS's **The Events Calendar** REST API; the page shape and the field readers are [parseTecPage]'s.
 *
 * - **An event held elsewhere is skipped**: one filed under `PAS at another spaces / NOT in PAS`, one whose venue record
 *   names another place, or one whose title opens with the house and puts it `at` another place (`PAS event at Kallasch&!`).
 *   `DANCE at PAS` and `… Showcase at PAS Berlin` stay, and lose that tail.
 * - **The categories type the night**, music first. An event filed only under workshop, social or open call is out of scope.
 *   An event in no category whose description credits two or more players is a concert (event 15319), and its title bills
 *   the acts as a categorised concert's does (event 15802).
 * - **The API time is the doors** when the description prints `Doors 19:30, music a bit later`; the start is then unknown.
 * - **The title is the lineup**: sets split by `/`, players by commas and `&`. A series or label opens the title before a colon
 *   (`Music for Cosmos: RAFGAK`), and an ensemble opens a later set before its players (`RAFGAK: Bryan Eubanks & …`).
 *   A surname billed alone (`Tuerlinckx & Cusack`) takes the full name from a credit line (`Anaïs Tuerlinckx – piano`).
 *   A colon that closes the title (`Iva Nova:`) leaves the stored title, and it still marks the title as a billing, not a series night.
 * - **A `+ guests` tail names no one** (`The Electrics + guests. Day I`, events 15059 and 15060): the band is billed, and so is
 *   each player the description credits below its lone `+` line, as a guest of the band.
 * - **A title that is one name is a series night**, unless the description prints it as `Sacrifices:` above its players (event 15320),
 *   or names it as a band (`SUM* big band`) and credits two or more players (event 20790). Then it is the band.
 * - **A `Kick-off:` title names the occasion, not the acts** (`Kick-off: Jazzfest Community Week & Kiez-Session #1`), so it bills none.
 * - **The tags mix styles with formats**, so only the styles are the genre.
 * - **An event with no `cost` can print its prices in the text**, one `<amount> € — <channel>` line each under a `Tickets`
 *   line: `15 € — buy on our site`, `20 € — at the entrance` (event 19235).
 */
class PasApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrapePage(json: String): TecPage = parseTecPage(json, EventSource.PAS, ::toScrapedEvent)

    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val slug = event.stringOrNull("slug") ?: return null
        val start = event.tecDateTime("start_date") ?: return null
        val rawTitle = event.tecText("title")
        if (rawTitle == null) {
            logger.warn { "PAS event '$slug' has no title, skipping" }
            return null
        }
        val categories = event.tecTermNames("categories").map { it.lowercase() }
        heldElsewhere(rawTitle, categories, event.path("venue").tecText("venue"))?.let { reason ->
            logger.debug { "Skipping PAS event '$slug': $reason" }
            return null
        }
        if (categories.isNotEmpty() && categories.all { it in OUT_OF_SCOPE_CATEGORIES }) {
            logger.debug { "Skipping PAS event '$slug': filed only under ${categories.joinToString()}" }
            return null
        }
        val cleanedTitle = cleanEventTitle(rawTitle.replace(HOUSE_SUFFIX, ""))
        val title = cleanedTitle.text.removeSuffix(":").trimEnd()
        val categoryType = typeOf(categories)
        val descriptionHtml = event.path("description").asString("")
        val eventType = categoryType ?: inferredType(title, creditedNames(descriptionHtml).size)
        val description = event.tecDescription()
        // The flat text, as before the stored description kept its lines (#4778).
        val flat = description?.replace('\n', ' ')
        val doors = labelledClock(flat, DOORS_LABELS)
        val end = event.tecDateTime("end_date")?.takeIf { it.isAfter(start) }
        val prices = event.tecCostAmounts()
        val printed = if (prices.isEmpty()) ticketLines(description) else emptyList()
        val doorLine = printed.firstOrNull { (_, channel) -> AT_THE_DOOR.containsMatchIn(channel) }

        return ScrapedEvent(
            title = title,
            description = description,
            eventType = eventType,
            typeIsFallback = categoryType == null,
            eventDate = start.toLocalDate(),
            doorsTime = doors,
            startTime = labelledClock(flat, START_LABELS) ?: start.toLocalTime().takeUnless { it == doors },
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            imageUrl = event.tecImageUrl(),
            sourceUrl = event.stringOrNull("url") ?: return null,
            sourceId = event.tecSourceId(EventSource.PAS, slug),
            ticketUrl = event.stringOrNull("website")?.takeIf { it.isNotBlank() },
            genre =
                event
                    .tecTermNames("tags")
                    .mapNotNull { STYLE_BY_TAG[it.lowercase()] }
                    .distinct()
                    .joinToString(", ")
                    .ifEmpty { null },
            pricePresale = tecFromPrice(prices) ?: printed.firstOrNull { it != doorLine }?.first,
            priceBoxOffice = doorLine?.first,
            priceNote = event.tecText("cost")?.takeIf { prices.size > 1 },
            soldOut = cleanedTitle.soldOut,
            artists = if (eventType == EventType.CONCERT.name) billedActs(cleanedTitle.text, descriptionHtml) else emptyList(),
            // The association's own organizer entry is the venue, not a promoter.
            promoters = event.tecOrganizerNames().filterNot { HOUSE_NAME.containsMatchIn(it) }
        )
    }

    /** Why the event is held somewhere other than PAS, or null when it is held at the house. */
    private fun heldElsewhere(
        title: String,
        categories: List<String>,
        venue: String?
    ): String? =
        when {
            ELSEWHERE_CATEGORY in categories -> "filed under '$ELSEWHERE_CATEGORY'"
            venue != null && !HOUSE_NAME.containsMatchIn(venue) -> "held at '$venue'"
            ELSEWHERE_TITLE.containsMatchIn(title) -> "the title places it elsewhere"
            else -> null
        }

    /** The type the categories name, music first, or null for an event filed under none of them. */
    private fun typeOf(categories: List<String>): String? =
        TYPE_BY_CATEGORY.firstNotNullOfOrNull { (names, type) -> type.takeIf { categories.any { category -> category in names } } }

    /** The acts the title bills, or none for a series night whose title is one name; a label night bills its credited players. */
    private fun billedActs(
        title: String,
        descriptionHtml: String
    ): List<ScrapedArtist> {
        GUESTS_TAIL.find(title)?.let { tail ->
            val band = headlinersFromTitle(title.substring(0, tail.range.first))
            return band + guestsCredited(descriptionHtml).map { ScrapedArtist(name = it, role = ArtistRole.GUEST) }
        }
        // A label night names the label, and its text credits the players of the releases it presents (event 21506).
        if (KICK_OFF.containsMatchIn(title) || LABEL_NIGHT.containsMatchIn(title)) {
            return if (LABEL_NIGHT.containsMatchIn(
                    title
                )
            ) {
                creditedNames(descriptionHtml).distinct().map { ScrapedArtist(it, ArtistRole.HEADLINER) }
            } else {
                emptyList()
            }
        }
        if (!BILLING_SEPARATOR.containsMatchIn(title)) return if (billsTitleAsBand(title, descriptionHtml)) headlinersFromTitle(title) else emptyList()
        val billing =
            title
                .split(SET_SEPARATOR)
                .mapIndexed { index, set -> if (index == 0) set.substringAfter(": ") else set.substringBefore(":") }
                .joinToString(" / ") { it.replace(INSTRUMENT_NOTE, "") }
        val credited = creditedNames(descriptionHtml)
        return headlinersFromTitle(billing).map { act -> act.copy(name = fullName(act.name, credited)) }
    }

    /**
     * Whether the description bills the title as a band: `<title>:` above a credited player, or `SUM* big band` and
     * `SUM supergroup` with two or more players credited.
     */
    private fun billsTitleAsBand(
        title: String,
        descriptionHtml: String
    ): Boolean {
        val lines = descriptionLines(descriptionHtml).filter { it.isNotEmpty() }
        val heading = lines.indexOfFirst { it.equals("$title:", ignoreCase = true) }
        if (heading >= 0 && lines.getOrNull(heading + 1)?.let(::creditedName) != null) return true
        val bandName = Regex("""\b${Regex.escape(title)}(?:\*|\s+$BAND_WORD)""", RegexOption.IGNORE_CASE)
        return lines.any(bandName::containsMatchIn) && lines.count { creditedName(it) != null } >= 2
    }

    /** The players the description credits one per line, `Name – instrument` or `Name: instrument`. */
    private fun creditedNames(descriptionHtml: String): List<String> = descriptionLines(descriptionHtml).mapNotNull(::creditedName)

    /** The players credited below the description's lone `+` line: the guests of a `+ guests` title. */
    private fun guestsCredited(descriptionHtml: String): List<String> =
        descriptionLines(descriptionHtml).dropWhile { it != "+" }.drop(1).mapNotNull(::creditedName)

    private fun descriptionLines(descriptionHtml: String): List<String> =
        descriptionHtml.split(LINE_BREAK).map { decodeHtmlEntities(it.replace(TAG, "")).trim() }

    private fun creditedName(line: String): String? = CREDIT_LINE.find(line)?.groupValues?.get(1)

    /** A surname billed alone, as the one credited player of that surname; otherwise the act as billed. */
    private fun fullName(
        act: String,
        credited: List<String>
    ): String = if (' ' in act) act else credited.singleOrNull { it.substringAfterLast(' ').equals(act, ignoreCase = true) } ?: act

    private companion object {
        /** The house as its venue records and organizers name it: `PAS`, `PAS Riverside`, `PAS e.V.`. */
        val HOUSE_NAME = Regex("""^PAS\b""", RegexOption.IGNORE_CASE)

        /** The category the house files its guest appearances at other venues under. */
        const val ELSEWHERE_CATEGORY = "pas at another spaces / not in pas"

        /** A title that opens with the house and puts it `at` another venue: `PAS Berlin at ZK/U OPENHAUS event`. */
        val ELSEWHERE_TITLE = Regex("""^PAS\b.*?\bat\s+(?!PAS\b)\S""", RegexOption.IGNORE_CASE)

        /** The venue's own name closing a title: `DISSIDENTS LXV at PAS`, `Party Perfect Label Showcase at PAS Berlin`. */
        val HOUSE_SUFFIX = Regex("""\s+at\s+PAS(?:\s+Berlin)?\.?$""", RegexOption.IGNORE_CASE)

        /** A title that bills more than one act, or an act after a series or label. A bare name is a series night. */
        val BILLING_SEPARATOR = Regex("""[/,&+:]""")

        /** The word after a band's name in the description: `big band`, `supergroup`. */
        const val BAND_WORD = """(?:big\s+band|band|supergroup|ensemble)\b"""

        /** Unnamed guests after the band: `+ guests. Day I`. */
        val GUESTS_TAIL = Regex("""\s*\+\s*guests\b.*$""", RegexOption.IGNORE_CASE)

        /** A title that opens a festival or a season, `Kick-off: …`: what follows the colon is the occasion. */
        val KICK_OFF = Regex("""^kick-?off\s*:""", RegexOption.IGNORE_CASE)

        /** `Akt-Produkt label party!`, `… label night`: the label's name, not an act. */
        val LABEL_NIGHT = Regex("""\blabel\s+(?:party|night)\b""", RegexOption.IGNORE_CASE)

        val AT_THE_DOOR = Regex("""entrance|\bdoor\b|abendkasse|\bkasse\b""", RegexOption.IGNORE_CASE)

        val SET_SEPARATOR = Regex("""\s+/\s+""")

        /** A player's instrument after the name, `Beth Ellen Rosenbaum (piano)`; a country code such as `(CH)` stays. */
        val INSTRUMENT_NOTE = Regex("""\s+\(\p{Ll}[^)]*\)""")

        /** Two to four capitalised words, then a dash or a colon and the instrument. */
        val CREDIT_LINE = Regex("""^(\p{Lu}[\p{L}.'-]*(?:\s+\p{Lu}[\p{L}.'-]*){1,3})\s*[–:-]\s*\p{L}""")

        val LINE_BREAK = Regex("""<br\s*/?>|</p>|</li>|\n""")
        val TAG = Regex("""<[^>]+>""")

        val OUT_OF_SCOPE_CATEGORIES = setOf("workshop", "sprachcafe / social", "open call")

        val TYPE_BY_CATEGORY =
            listOf(
                setOf("concert", "music for the cosmos", "jam") to EventType.CONCERT.name,
                setOf("club / party") to EventType.PARTY.name,
                setOf("performance", "theatre", "dance") to EventType.SHOW.name,
                setOf("exhibition", "installation") to EventType.EXHIBITION.name,
                setOf("film screening") to EventType.SCREENING.name,
                setOf("poetry", "public talk") to EventType.READING.name
            )

        val STYLE_BY_TAG =
            mapOf(
                "experimental" to "Experimental",
                "free improvisation" to "Free Improvisation",
                "improvised" to "Free Improvisation",
                "free jazz" to "Free Jazz",
                "jazz" to "Jazz",
                "noise" to "Noise",
                "electroacoustic" to "Electroacoustic",
                "ambient" to "Ambient",
                "techno" to "Techno",
                "electronic music" to "Electronic",
                "electronica" to "Electronica",
                "electornica" to "Electronica",
                "fusion" to "Fusion",
                "pop" to "Pop",
                "rock" to "Rock"
            )
    }
}

/** The type of an event in no category: by its title, or a concert when the description credits two or more players. */
private fun inferredType(
    title: String,
    creditedPlayers: Int
): String = inferUnmarkedTitleType(title).let { if (it == EventType.OTHER.name && creditedPlayers > 1) EventType.CONCERT.name else it }

/** The amounts and channels of the `<amount> € — <channel>` lines under the text's `Tickets` line. */
private fun ticketLines(description: String?): List<Pair<BigDecimal, String>> {
    val lines = description?.lines() ?: return emptyList()
    val heading = lines.indexOfFirst { TICKETS_HEADING.matches(it) }
    if (heading < 0) return emptyList()
    return lines
        .drop(heading + 1)
        .takeWhile { it.isNotBlank() }
        .mapNotNull { line -> TICKET_LINE.find(line)?.let { BigDecimal(it.groupValues[1].replace(',', '.')) to it.groupValues[2] } }
}

/** `Tickets 🎫`: the word, then nothing but symbols. */
private val TICKETS_HEADING = Regex("""^\s*Tickets\b[^\p{L}\p{N}]*$""", RegexOption.IGNORE_CASE)
private val TICKET_LINE = Regex("""^\s*(\d+(?:[.,]\d{1,2})?)\s*€\s*[—–-]\s*(.+)$""")
