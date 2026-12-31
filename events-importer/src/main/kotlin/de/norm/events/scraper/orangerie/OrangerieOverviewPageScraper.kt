package de.norm.events.scraper.orangerie

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.commaListActs
import de.norm.events.scraper.cssUrlValue
import de.norm.events.scraper.dateTitleId
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaName
import de.norm.events.scraper.schemaOfferPrices
import de.norm.events.scraper.schemaTime
import de.norm.events.scraper.splitCrossBilled
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.stripFriendsTail
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import tools.jackson.databind.JsonNode

/**
 * Pure parser for the Orangerie Neukölln one-pager, whose `#programm` section lists every announced night.
 *
 * A schema.org `ItemList` of `Event`s carries the name, the dated start and the price, so it decides the rows.
 * Each `div.card` with the same `h3.card-title` adds the cover, the style tags and the Rausgegangen ticket link.
 * A `tag-food` tag names a food pop-up and a `Musikbingo` tag a game night, not a style, so neither reaches the genre.
 * A bingo the title names is a game night too (event 21864). It bills the host after `w/`, who is also its promoter
 * where the text says so.
 * An `Exhibition Presentation` tag types the night an exhibition and is no style either, and so does a `Vernissage` or a
 * `Finissage` in the name, which the venue also spells `Finnisage` (event 17795).
 */
class OrangerieOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val nights = document.jsonLdEvents()
        val cards = document.select("div.card").associateBy { it.textAt("h3.card-title") }
        return nights.parseListing(logger, "Orangerie night") { parseNight(it, cards, baseUrl) }
    }

    private fun parseNight(
        node: JsonNode,
        cards: Map<String?, Element>,
        baseUrl: String
    ): ScrapedEvent? {
        val name = node.schemaName() ?: return null
        val date = node.schemaDate("startDate")
        if (date == null) {
            logger.warn { "Orangerie night '$name' has no startDate, skipping" }
            return null
        }
        val card = cards[name]
        val (foodTags, tags) =
            card
                ?.select(".og-genres .event-tag")
                .orEmpty()
                .partition { it.hasClass(FOOD_TAG) }
                .let { (food, style) -> food to style.map(::tagText).filter { it.isNotBlank() } }
        val eventType = eventTypeOf(name, tags, hasFoodTag = foodTags.isNotEmpty())
        val price = node.schemaOfferPrices().firstOrNull()
        return ScrapedEvent(
            title = name,
            description = node.stringOrNull("description"),
            eventType = eventType.name,
            eventDate = date,
            startTime = node.schemaTime("startDate"),
            imageUrl =
                card
                    ?.selectFirst(".card-img[style]")
                    ?.attr("style")
                    ?.let { cssUrlValue(it, "background-image") }
                    ?.let { resolveUrl(baseUrl, it) },
            sourceUrl = baseUrl,
            sourceId = EventSource.ORANGERIE_NEUKOELLN.dateTitleId(date, name),
            ticketUrl = card?.selectFirst("a.og-act-link[title=Rausgegangen]")?.attr("abs:href")?.ifBlank { null },
            genre = tags.filterNot(::namesAFormat).joinToString(", ").ifBlank { null },
            priceBoxOffice = price?.takeIf { it.signum() > 0 },
            free = price?.signum() == 0,
            artists = artists(name, eventType, node.stringOrNull("description")),
            promoters = listOfNotNull(hostOf(name, eventType).takeIf { presentsTheNight(it, node.stringOrNull("description")) })
        )
    }

    /**
     * The acts after `w/` in `Naked Grapes w/ zodya`, one per comma (`Hang Jack w/ CRIES, Kallaloo, Vio PRG`), and a list's
     * last two split at their conjunction ([commaListActs]), and each at a ` x ` co-bill ([splitCrossBilled]:
     * `Aloo from Rome x Skyline Sun`). A lone `juan and only` keeps its `and`. An `& Friends` tail is the guests, not a band
     * ([stripFriendsTail]): `Bijon, Saulo & Friends` bills `Saulo`. A night without `w/`
     * names its crew or its series (`Gardens of Disco by Duma, The Collective`, `Nice Tries & Friends Vol. 6`), so nobody.
     * One exception is `babxi & Unmarried Woman: All Night Long`, two DJs who play the whole night back to back ([allNightActs], event 22515).
     * The venue also writes `/w` (event 16776). A `<host> invites <guest>` night bills each side the description introduces as
     * a DJ or a musician ([invitedActs]). A label after `w/` is no act, so its night bills the acts the description names on a
     * line of their own, `Frinda di Lanco & Hendrik Stein` under `Naked Grapes w/ Avec Plaisir Records` ([labelNightActs], event 20051).
     */
    private fun artists(
        name: String,
        eventType: EventType,
        description: String?
    ): List<ScrapedArtist> {
        val role = if (eventType == EventType.CONCERT || eventType == EventType.QUIZ) ArtistRole.HEADLINER else ArtistRole.DJ
        val acts =
            WITH.split(name, limit = 2).getOrNull(1)
                ?: return invitedActs(name, description).map { ScrapedArtist(name = it, role = role) }.ifEmpty { allNightActs(name, role) }
        val billed =
            (commaListActs(acts) ?: acts.split(','))
                .flatMap { splitCrossBilled(it.trim()) }
                .map(::stripFriendsTail)
                .filter { it.isNotBlank() && !isNonArtistName(it) }
        return billed.ifEmpty { labelNightActs(description) }.map { ScrapedArtist(name = it, role = role) }
    }

    /** The DJs before `: All Night Long`, who share the one set back to back. */
    private fun allNightActs(
        name: String,
        role: ArtistRole
    ): List<ScrapedArtist> =
        ORANGERIE_ALL_NIGHT_TITLE
            .find(name)
            ?.let { name.take(it.range.first) }
            ?.split(NAME_JOINER)
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && !isNonArtistName(it) }
            ?.mapIndexed { index, act -> ScrapedArtist(name = act, role = role, b2bWithPrevious = index > 0) }
            .orEmpty()

    /**
     * The acts of a night named after a label: a description line that holds only names joined by `&`, `and` or `und`, in a
     * description that calls them performers. Prose never stands alone on such a line.
     */
    private fun labelNightActs(description: String?): List<String> {
        if (description == null || !PERFORMER_WORD.containsMatchIn(description)) return emptyList()
        val line = description.lines().map { it.trim() }.firstOrNull { NAMES_LINE.matches(it) } ?: return emptyList()
        return line.split(NAME_JOINER).map { it.trim() }.filter { it.isNotBlank() && !isNonArtistName(it) }
    }

    /**
     * Each side of `Evan Tail invites Robin Flux` that the description opens a paragraph on as a performer: `Evan Tail is a
     * French DJ` (event 16947). A label or a collective is no act, so `La Casita Recordings invites Pulso:` bills nobody (event 16946).
     */
    private fun invitedActs(
        name: String,
        description: String?
    ): List<String> {
        val sides = INVITES.split(name, limit = 2).map { it.trim().trimEnd(':').trim() }
        if (sides.size != 2 || description == null) return emptyList()
        return sides.filter { side ->
            side.isNotEmpty() &&
                !isNonArtistName(side) &&
                Regex("""(?m)^\s*${Regex.escape(side)}\s+is\s+an?\s+[^.\n]{0,40}?\b$PERFORMER_NOUNS\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(description)
        }
    }

    /** A bingo, then an exhibition, then a concert, by tag or name; a food pop-up alone is `OTHER`, and the rest are parties. */
    private fun eventTypeOf(
        name: String,
        tags: List<String>,
        hasFoodTag: Boolean
    ): EventType =
        when {
            tags.any(BINGO_TAG::containsMatchIn) || BINGO_TAG.containsMatchIn(name) -> EventType.QUIZ
            tags.any(EXHIBITION_TAG::containsMatchIn) || EXHIBITION_TITLE.containsMatchIn(name) -> EventType.EXHIBITION
            tags.any { it.equals(CONCERT_TAG, ignoreCase = true) } || name.startsWith(LIVE_SERIES) -> EventType.CONCERT
            tags.isEmpty() && hasFoodTag -> EventType.OTHER
            else -> EventType.PARTY
        }

    /** Who may present the night: the crew it is named after, or for a game night the crew after `w/` (`Musikbingo w/ DUCT TAPE`). */
    private fun hostOf(
        name: String,
        eventType: EventType
    ): String =
        WITH
            .split(name, limit = 2)
            .getOrNull(1)
            ?.trim()
            ?.takeIf { eventType == EventType.QUIZ } ?: name

    /** Whether the description says `präsentiert von` the crew the night is named after: `DUCT TAPE` (event 15288). */
    private fun presentsTheNight(
        name: String,
        description: String?
    ): Boolean = description != null && Regex("""präsentiert\s+von\s+${Regex.escape(name)}(?![\p{L}\d])""").containsMatchIn(description)

    /** Whether [tag] names the night's format rather than its style. */
    private fun namesAFormat(tag: String): Boolean =
        tag.equals(CONCERT_TAG, ignoreCase = true) || BINGO_TAG.containsMatchIn(tag) || EXHIBITION_TAG.containsMatchIn(tag)

    /** A bilingual tag holds a `lang="de"` and a `lang="en"` span, which `text()` would run together. */
    private fun tagText(tag: Element): String = (tag.selectFirst("[lang=en]") ?: tag).text().trim()

    private companion object {
        const val CONCERT_TAG = "Concert"

        /** `Musikbingo mit verschiedenen Musikgenres`: a game night (EVENT_SCOPE.md §2). */
        val BINGO_TAG = Regex("""bingo\b""", RegexOption.IGNORE_CASE)
        val EXHIBITION_TAG = Regex("""\bexhibition\b""", RegexOption.IGNORE_CASE)
        val EXHIBITION_TITLE = Regex("""\b(?:Vernissage|Finn?iss?age)\b""", RegexOption.IGNORE_CASE)
        const val FOOD_TAG = "tag-food"
        const val LIVE_SERIES = "Parkside Sessions"
        val WITH = Regex("""\s+(?:w/|/w)\s+""", RegexOption.IGNORE_CASE)
        val ORANGERIE_ALL_NIGHT_TITLE = Regex("""\s*:\s*all\s+night\s+long\s*$""", RegexOption.IGNORE_CASE)
        val INVITES = Regex("""\s+invites\s+""", RegexOption.IGNORE_CASE)

        /** One name of up to four words, the first capitalised: `Frinda di Lanco`. */
        private const val NAME = """\p{Lu}[\p{L}'’.-]*(?:\s+[\p{L}'’.-]+){0,3}"""

        /** A line of two or three [NAME]s and nothing else. */
        val NAMES_LINE = Regex("""$NAME(?:\s*(?:&|,|\band\b|\bund\b)\s*$NAME){1,2}""")
        val NAME_JOINER = Regex("""\s*(?:&|,|\band\b|\bund\b)\s*""")
        val PERFORMER_WORD = Regex("""\b(?:dj|djs|duo|band|musicians?|producers?)\b""", RegexOption.IGNORE_CASE)

        /** What a paragraph that introduces a performer calls the act. */
        const val PERFORMER_NOUNS = """(?:dj|producer|musician|singer|band|duo|trio|artist)"""
    }
}
