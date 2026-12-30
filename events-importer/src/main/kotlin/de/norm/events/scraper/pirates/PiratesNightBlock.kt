package de.norm.events.scraper.pirates

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.imgSrcAt
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * One night's builder container on the Pirates page: the [row] with its flyer and buttons, the text [block] under its
 * [heading], and the [anchor] that names it on the [pageUrl].
 */
internal class PiratesNightBlock(
    val row: Element,
    val block: Element,
    val heading: Element,
    val anchor: String?,
    val pageUrl: String
) {
    /** The block's text without its heading. */
    val description: String? = block.clone().also { it.child(heading.elementSiblingIndex()).remove() }.descriptionText()

    /** The night on [date], read from [text]: the whole block, or a weekend night's own section of it. */
    fun night(
        date: LocalDate,
        title: String,
        text: String
    ): ScrapedEvent =
        ScrapedEvent(
            title = title,
            description = description,
            eventType = EventType.PARTY.name,
            eventDate = date,
            doorsTime = DOORS.find(text)?.let(::hourOf),
            startTime = (PARTY_START.find(text) ?: ANY_START.find(lead()))?.let(::hourOf),
            imageUrl = row.imgSrcAt(".fusion-imageframe img"),
            sourceUrl = pageUrl.substringBefore('#') + anchor?.let { "#$it" }.orEmpty(),
            sourceId = "${EventSource.PIRATES.sourceIdPrefix}${key(date)}",
            ticketUrl = row.select("a.fusion-button").firstOrNull { it.text().contains("ticket", ignoreCase = true) }?.absUrl("href"),
            pricePresale = priceLine(text, "Vorverkauf")?.let { euroAmounts(it).firstOrNull() },
            priceBoxOffice = priceLine(text, "Abendkasse")?.let { euroAmounts(it).firstOrNull() },
            priceNote = priceNote(text),
            artists = acts(text),
            genreText =
                text
                    .lineSequence()
                    .filter { FLOOR.containsMatchIn(it) }
                    .joinToString("\n")
                    .ifBlank { null }
        )

    /** The block's first paragraph, which carries the start of a night whose text names no party start. */
    fun lead(): String = block.selectFirst("p")?.text().orEmpty()

    /** The anchor, with the night's date added unless it already ends with it, as most do: `silvester-31122026`. */
    private fun key(date: LocalDate): String {
        val day = date.format(KEY_DATE)
        return when {
            anchor == null -> day
            anchor.endsWith(day) -> anchor
            else -> "$anchor-$day"
        }
    }
}

/** Every `DD.MM.` in [line], in the last four-digit year it names: `FREITAG 05.02. & SAMSTAG 06.02.2027` is two dates. */
internal fun datesIn(line: String): List<LocalDate> {
    val year =
        YEAR
            .findAll(line)
            .lastOrNull()
            ?.value
            ?.toInt() ?: return emptyList()
    return DAY_MONTH
        .findAll(line)
        .mapNotNull { runCatching { LocalDate.of(year, it.groupValues[2].toInt(), it.groupValues[1].toInt()) }.getOrNull() }
        .toList()
}

internal fun hourOf(match: MatchResult): LocalTime? = runCatching { LocalTime.of(match.groupValues[1].toInt(), 0) }.getOrNull()

private fun priceLine(
    text: String,
    label: String
): String? = text.lineSequence().firstOrNull { it.contains(label, ignoreCase = true) && euroAmounts(it).isNotEmpty() }

private fun priceNote(text: String): String? =
    listOfNotNull(
        text.lineSequence().firstOrNull { FREE_UNTIL.containsMatchIn(it) },
        priceLine(text, "Abendkasse")
    ).map { it.replace(DRINK_LIST, "").trimSymbols() }
        .distinct()
        .joinToString("; ")
        .ifBlank { null }

private fun acts(text: String): List<ScrapedArtist> =
    LIVE_ACTS
        .findAll(text)
        .flatMap { it.groupValues[1].split(ACT_JOIN) }
        .map { deshout(it.trimSymbols()) }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase() }
        .map { ScrapedArtist(name = it, role = ArtistRole.LIVE) }
        .toList()

private fun String.trimSymbols(): String = trim { !it.isLetterOrDigit() && it != ')' }

internal val PARTY_START = Regex("""(?i)(?<!Einlass )\bab (\d{1,2}) Uhr:? Party""")
internal val ANY_START = Regex("""(?i)(?<!Einlass )\bab (\d{1,2}) Uhr""")
private val KEY_DATE = DateTimeFormatter.ofPattern("ddMMyyyy")
private val YEAR = Regex("""\b\d{4}\b""")
private val DAY_MONTH = Regex("""\b(\d{1,2})\.(\d{1,2})\.""")
private val DOORS = Regex("""(?i)\bEinlass (?:zur Party )?(?:ab )?(\d{1,2}) Uhr""")
private val FLOOR = Regex("""(?i)\b(?:1st|2nd) Floor\b""")
private val FREE_UNTIL = Regex("""(?i)freier eintritt""")
private val DRINK_LIST = Regex("""\s*\(Longdrink:[^)]*\)""")
private val LIVE_ACTS = Regex("""\bLIVE(?: ON STAGE)?:\s*([^★\n]+)""")
private val ACT_JOIN = Regex("""\s+(?:&|und|\+)\s+""")
