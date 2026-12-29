package de.norm.events.scraper.klubhausludwigsfelde

import de.norm.events.common.withoutInvisibleFormatChars
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.HH_MM_LENGTH
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WixEventsWarmupData
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.wixImageUrl
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode

/**
 * Parser for `/programmuebersicht`, read from the Wix Data collection `Veranstaltungen` in the
 * `wix-warmup-data` script, as DSTRKT's. A record holds the house's category (`genre`), the date,
 * the start and doors as text, the room, a price line, the organiser, a plain-text description, an
 * image and a ticket link. The record's `_id` is the date's identity: the two book-fair days share
 * one page.
 *
 * A house series (`Live in Lu`, `Willkommen im Klub`, `Klubkino`) is the record's `titel`, and the
 * night's own name is `titel2`, so the name becomes the title and the series its subtitle.
 */
class KlubhausLudwigsfeldeOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val records =
            WixEventsWarmupData.collectionRecords(document, COLLECTION, EventSource.KLUBHAUS_LUDWIGSFELDE) ?: return emptyList()
        return records.parseListing(logger, "Klubhaus Ludwigsfelde record") { parseRecord(it, baseUrl) }
    }

    private fun parseRecord(
        record: JsonNode,
        baseUrl: String
    ): ScrapedEvent? {
        val id = record.stringOrNull("_id") ?: return null.also { logger.warn { "Klubhaus Ludwigsfelde record has no _id, skipping" } }
        val category = record.text("genre")
        if (isOutOfScope(category)) {
            logger.info { "Skipping Klubhaus Ludwigsfelde record '$id': category '$category' is out of scope" }
            return null
        }
        val (raw, subtitle) = titles(record)
        val cleanedTitle = raw?.let { cleanEventTitle(it) }
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Klubhaus Ludwigsfelde record '$id' has no title, skipping" }
            return null
        }
        val date = record.text("datum")?.let { parseIsoDate(it) }
        if (date == null) {
            logger.warn { "Klubhaus Ludwigsfelde record '$id' has no parseable date, skipping" }
            return null
        }
        val clock = CLOCK_RANGE.find(record.text("uhrzeit").orEmpty())
        val start = clock?.groupValues?.get(1)?.let(::clockTime)
        val eventType = klubhausEventType(category, title, subtitle)
        val description = record.text("beschreibung")
        val path = record.text("link-programmubersicht-titel")?.takeIf { it.startsWith("/") }
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = description,
            eventType = eventType ?: EventType.OTHER.name,
            typeIsFallback = eventType == null,
            eventDate = date,
            doorsTime = record.text("einlass")?.let(::clockTime)?.takeIf { it != start },
            startTime = start,
            endTime = clock?.groupValues?.get(2)?.let(::clockTime),
            room = record.text("location")?.takeUnless { it.contains(',') },
            imageUrl = record.text("bild")?.let(::wixImageUrl),
            sourceUrl = path?.let { "$SITE_URL$it" } ?: baseUrl,
            sourceId = "${EventSource.KLUBHAUS_LUDWIGSFELDE.sourceIdPrefix}$id",
            ticketUrl = record.text("tickets")?.takeIf { it.startsWith("http") },
            soldOut = cleanedTitle.soldOut,
            free = record.text("eintrittFrei")?.let { FREE.containsMatchIn(it) } == true,
            promoters = listOfNotNull(record.text("veranstalter")?.takeUnless { HOUSE_OPERATOR.equals(it, ignoreCase = true) }),
            artists = artists(title, subtitle, record.text("untertitelTeaser"), eventType, description)
        ).withPrices(record.text("preis"), record.text("hinweise"))
            .forChildrenIf(category?.let { childrensShowPhrase(it, null) })
    }

    /** The title and subtitle: a house series moves to the subtitle, and the night's own name becomes the title. */
    private fun titles(record: JsonNode): Pair<String?, String?> {
        val name = record.text("titel")
        val second = record.text("titel2") ?: record.text("untertitelTeaser")
        val series = name?.takeIf { second != null && SERIES.any { known -> known.equals(name, ignoreCase = true) } }
        return if (series != null) second to series else name to second
    }

    /**
     * The price field's amount, its cheapest when it names several (`Early Bird 15 €, Regular 18 €, Abendkasse 22 €`).
     * The whole field goes to the note when it names several, and so does a notes field that names a price.
     */
    private fun ScrapedEvent.withPrices(
        price: String?,
        notes: String?
    ): ScrapedEvent {
        val labelled = parseLabelledPrices(price)
        val amounts = euroAmounts(price)
        return copy(
            pricePresale = labelled.presale ?: amounts.firstOrNull(),
            priceBoxOffice = labelled.boxOffice,
            priceNote = listOfNotNull(price?.takeIf { amounts.size > 1 }, notes?.takeIf { euroAmounts(it).isNotEmpty() }).joinToString("\n").blankToNull()
        )
    }

    private fun clockTime(text: String) = parseTime(text.trim().padStart(HH_MM_LENGTH, '0'))

    /**
     * A party bills its DJs after `mit` in the second title line. A concert's act stands after `mit` in the teaser
     * (`mit Bad Penny`) or the title (`Weihnachten mit Michael Hirte`), and a tribute band is its whole title
     * (`Dirk & Durstig` / `Böhse Onkelz Tribute`). Every other night goes through the shared rules.
     */
    private fun artists(
        title: String,
        subtitle: String?,
        teaser: String?,
        eventType: String?,
        description: String?
    ): List<ScrapedArtist> =
        when {
            eventType == EventType.PARTY.name -> {
                actsAfterMit(subtitle).map { ScrapedArtist(name = it, role = ArtistRole.DJ) }
            }

            eventType != EventType.CONCERT.name -> {
                buildArtistsForEventType(title, subtitle, eventType, description)
            }

            else -> {
                val acts =
                    actsAfterMit(teaser)
                        .ifEmpty { TITLE_ACT.find(title)?.let { actsAfterMit(it.value) }.orEmpty() }
                        .ifEmpty { listOf(title).filter { TRIBUTE.containsMatchIn(subtitle.orEmpty()) } }
                        .filterNot { TRIBUTE.containsMatchIn(it) && it != title }
                acts.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }.ifEmpty {
                    buildArtistsForEventType(title, subtitle, eventType, description).takeUnless { TITLE_ACT.containsMatchIn(title) }.orEmpty()
                }
            }
        }

    /** The comma-separated names after a leading `mit`, without a closing `u.v.m.`. */
    private fun actsAfterMit(line: String?): List<String> =
        MIT_LINE
            .find(line.orEmpty())
            ?.groupValues
            ?.get(1)
            ?.replace(MORE, "")
            ?.split(',')
            ?.map { it.trim() }
            ?.filterNot { it.isBlank() || isNonArtistName(it) }
            .orEmpty()

    private fun JsonNode.text(field: String): String? = stringOrNull(field)?.withoutInvisibleFormatChars()?.blankToNull()

    private companion object {
        const val COLLECTION = "Veranstaltungen"
        const val SITE_URL = "https://www.klubhaus-ludwigsfelde.de"

        /** The town runs the house, so its name on a record credits no outside promoter. */
        const val HOUSE_OPERATOR = "Stadt Ludwigsfelde"

        /** The house's own series, whose name stands where another record has the night's. */
        val SERIES = listOf("Live in Lu", "Willkommen im Klub", "Klubkino")

        /** `20:00` or a span, `10:00-17:00`. */
        val CLOCK_RANGE = Regex("""(\d{1,2}:\d{2})(?:\s*[-–]\s*(\d{1,2}:\d{2}))?""")
        val MIT_LINE = Regex("""^mit\s+(.+)$""", RegexOption.IGNORE_CASE)

        /** `mit` and what follows it in a title, which names the night before it. */
        val TITLE_ACT = Regex("""(?<=\s)mit\s+.+$""", RegexOption.IGNORE_CASE)
        val TRIBUTE = Regex("""\btribute\b""", RegexOption.IGNORE_CASE)
        val MORE = Regex("""\s*\bu\.\s*v\.\s*m\.?\s*$""", RegexOption.IGNORE_CASE)
        val FREE = Regex("""\bfrei\b""", RegexOption.IGNORE_CASE)
    }
}

/**
 * A category the house lists but EVENT_SCOPE.md leaves out: the `Buchmesse` (§3.3), the `Klassik`
 * concerts (§3.4) and the `Kino` screenings of the Klubkino in the basement.
 */
internal fun isOutOfScope(category: String?): Boolean = category?.trim()?.lowercase() in OUT_OF_SCOPE

/**
 * The type the house's category names, or null for none it uses, so the row takes `OTHER` as a fallback. A musical
 * that the house files under `Familienkonzert` is a show.
 */
internal fun klubhausEventType(
    category: String?,
    title: String,
    subtitle: String?
): String? {
    if (MUSICAL.containsMatchIn("$title ${subtitle.orEmpty()}")) return EventType.SHOW.name
    return CATEGORY_TYPES[category?.trim()?.lowercase()]
}

private val OUT_OF_SCOPE = setOf("buchmesse", "klassik", "kino")

private val MUSICAL = Regex("""\bmusical\b""", RegexOption.IGNORE_CASE)

private val CATEGORY_TYPES =
    mapOf(
        "konzert" to EventType.CONCERT.name,
        "livemusik" to EventType.CONCERT.name,
        "familienkonzert" to EventType.CONCERT.name,
        "party" to EventType.PARTY.name,
        "show" to EventType.SHOW.name,
        "familienshow" to EventType.SHOW.name,
        "sandtheater" to EventType.SHOW.name,
        "wrestling" to EventType.SHOW.name,
        "comedyshow" to EventType.COMEDY.name,
        "musikalische lesung" to EventType.READING.name,
        "talk" to EventType.READING.name,
        "multivisionsshow" to EventType.READING.name
    )
