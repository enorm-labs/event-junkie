package de.norm.events.scraper.ufafabrik

import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.genretag.isGenreLabel
import de.norm.events.scraper.CONCESSION_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ISO_DATE_LENGTH
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.billsMarket
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalTime

private val logger = KotlinLogging.logger {}

/**
 * Pure parser for one month of the Drupal `calendar_view` programme, `/spielplan.html` or
 * `/program/YYYYMM`. Each `td.current-month` is a day with its `time[datetime]`, and each
 * `li.calendar-view-day__row` in it one show: time, room, labelled prices, teaser image, the
 * house's genre label, title and subtitle, and a banner for "Karten kaufen", "Ausverkauft" or
 * "Fällt aus". Padding days from the months either side are skipped, since their own page lists them.
 * A market is skipped too ([billsMarket], EVENT_SCOPE.md §3.2): the title or the subtitle names it, `der Wintermarkt in der ufaFabrik`.
 * So is a morning that only Kita groups can book, whose title ends in `Für Kitas` ([KITA_GROUPS_ONLY], event 22836).
 *
 * One node serves every date of a run, so the `sourceId` is the node plus date and time.
 */
class UfaFabrikMonthPageScraper {
    fun scrape(document: Document): List<ScrapedEvent> =
        document.select("td.current-month").flatMap { day ->
            val date =
                day
                    .selectFirst("time[datetime]")
                    ?.attr("datetime")
                    ?.take(ISO_DATE_LENGTH)
                    ?.let(::parseIsoDate)
            if (date == null) return@flatMap emptyList()
            day.select("li.calendar-view-day__row").mapSkippingFailures(logger, "a ufaFabrik row on $date") { row ->
                parseRow(row, date)
            }
        }

    private fun parseRow(
        row: Element,
        date: LocalDate
    ): ScrapedEvent? {
        val link = row.selectFirst(".views-field-title a[href]")
        val title = link?.text()?.trim().orEmpty()
        val node =
            link
                ?.attr("href")
                ?.let { NODE_ID.find(it) }
                ?.groupValues
                ?.get(1)
        if (link == null || node == null || title.isEmpty()) return null
        val tiers = row.priceTiers()
        val prices = tiers.toMap()
        val admission = prices[ADMISSION_LABEL] ?: childrensAdmission(prices)
        val named = namedTiers(tiers).takeIf { admission == null && prices.labelled(PRESALE_LABEL) == null && prices.labelled(BOX_OFFICE_LABEL) == null }
        val time = parseTime(row.textAt(".views-field-field-time"))
        val subtitle = row.textAt(".views-field-field-subtitle")
        outOfScope(title, subtitle)?.let { reason ->
            logger.info { "ufaFabrik: '$title' on $date is $reason, skipping" }
            return null
        }
        val label = row.textAt(".views-field-field-genre")
        val eventType = genreType(label)
        // The label names a format ("Theater", "Mitsing-Abend") more often than a style (#3107)
        val genre = label?.takeIf(::isGenreLabel)
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            eventType = eventType,
            eventDate = date,
            startTime = time,
            room = row.textAt(".views-field-field-venue"),
            imageUrl = row.selectFirst(".views-field-field-teaser-image img")?.absUrl("src")?.ifEmpty { null },
            sourceUrl = link.absUrl("href"),
            sourceId = "${EventSource.UFA_FABRIK.sourceIdPrefix}$node-$date-${time?.toString()?.replace(":", "") ?: "0000"}",
            ticketUrl = row.selectFirst(".buy-tickets a[href]")?.absUrl("href"),
            genre = genre,
            pricePresale = prices.labelled(PRESALE_LABEL) ?: admission ?: named?.minOf { it.second },
            priceBoxOffice = prices.labelled(BOX_OFFICE_LABEL) ?: admission,
            priceNote = named?.let(::tierNote),
            soldOut = row.selectFirst(".sold-out.event-banner") != null,
            status = if (row.selectFirst(".canceled.event-banner") != null) EventStatus.CANCELLED.name else EventStatus.SCHEDULED.name,
            artists = ufaFabrikArtists(title, subtitle, eventType, label)
        ).forChildrenIf(childrensCue(prices.keys, label, time))
    }

    /**
     * The price label that marks a children's show, or else the genre label: a row can carry `Kinderpuppentheater` and no price.
     * From [EVENING] on, a `Kinder` ticket is a reduced rate and marks nothing: a Bulgarian play about marriage sells one (event 21800).
     */
    private fun childrensCue(
        priceLabels: Collection<String>,
        label: String?,
        startTime: LocalTime?
    ): String? {
        val evening = startTime != null && startTime >= EVENING
        val marking = if (evening) priceLabels.filterNot { it.trim().startsWith(CHILD_TICKET_LABEL, ignoreCase = true) } else priceLabels
        return childrensPriceLabel(marking) ?: label?.takeIf(CHILDRENS_GENRE::containsMatchIn)
    }

    private fun outOfScope(
        title: String,
        subtitle: String?
    ): String? =
        when {
            billsMarket("$title\n${subtitle.orEmpty()}") -> "a market"
            KITA_GROUPS_ONLY.containsMatchIn(title) -> "for Kita groups only"
            else -> null
        }

    /** The labelled prices of a row in page order, `Eintritt` to 20.00, `Ermäßigt` to 15.00; a label can repeat. */
    private fun Element.priceTiers(): List<Pair<String, BigDecimal?>> =
        select(".paragraph--type--event-price").map { it.textAt(".field--name-field-name").orEmpty() to it.priceValue() }

    private fun Element.priceValue(): BigDecimal? = selectFirst(".field--name-field-value[content]")?.attr("content")?.toBigDecimalOrNull()

    private fun Map<String, BigDecimal?>.labelled(label: String): BigDecimal? = entries.firstOrNull { it.key.equals(label, ignoreCase = true) }?.value

    private companion object {
        const val ADMISSION_LABEL = "Eintritt"
        const val PRESALE_LABEL = "Vorverkauf"
        const val BOX_OFFICE_LABEL = "Abendkasse"

        /** The node of `/veranstaltung/40154/elsa`, shared by every date of the run. */
        val NODE_ID = Regex("""/veranstaltung/(\d+)/""")
        val KITA_GROUPS_ONLY = Regex("""-\s*für kitas\s*$""", RegexOption.IGNORE_CASE)

        /** The house's children's shows start by 16:30, and its evening programme from 18:00 on. */
        val EVENING: LocalTime = LocalTime.of(18, 0)

        /** `Kinderpuppentheater`, `Kinderkonzert`, `Kinder`: a row can carry it and no price (event 22830). */
        val CHILDRENS_GENRE = Regex("""^\s*kinder""", RegexOption.IGNORE_CASE)
    }
}

/**
 * The tiers of a row that prices itself by names of its own, `VIP` and `General` (#5453): every amount but a concession's
 * or a children's group rate, or null when none is left. The lowest is the presale, a "from" figure (DATA_MODEL.md, #2083).
 */
internal fun namedTiers(prices: List<Pair<String, BigDecimal?>>): List<Pair<String, BigDecimal>>? =
    prices
        .mapNotNull { (label, amount) -> amount?.let { label.trim().trimEnd(':') to it } }
        .filterNot { (label, _) -> NOT_A_TIER.containsMatchIn(label) || CHILD_PRICE_LABEL.containsMatchIn(label) }
        .ifEmpty { null }

/** Every tier with its amount, a repeated label once: `VIP 44,00 € · General 38,50 €`, `Pay what you can 20,00 € / 10,00 €`. */
internal fun tierNote(tiers: List<Pair<String, BigDecimal>>): String =
    tiers.groupBy({ it.first }, { it.second }).entries.joinToString(" · ") { (label, amounts) -> tierText(label, amounts) }

private fun tierText(
    label: String,
    amounts: List<BigDecimal>
): String = listOf(label, amounts.joinToString(" / ", transform = ::euros)).filter(String::isNotEmpty).joinToString(" ")

private fun euros(amount: BigDecimal): String = "${amount.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',')} €"

/** A concession rate, the shared [CONCESSION_LABELS] and the house's `Studenten (nur im VVK)`. */
private val NOT_A_TIER = Regex("""(?<!\p{L})(?:$CONCESSION_LABELS|studenten)(?!\p{L})""", RegexOption.IGNORE_CASE)

/**
 * The price label that marks a show for children (EVENT_SCOPE.md §3.5), or null: the house prices those per child, Kita
 * child or accompanying Erzieher*in. A row without prices is read by its genre label instead.
 */
internal fun childrensPriceLabel(priceLabels: Collection<String>): String? =
    priceLabels.firstOrNull { CHILD_PRICE_LABEL.containsMatchIn(it) }?.trim()?.trimEnd(':')

private val CHILD_PRICE_LABEL = Regex("""^\s*(?:kinder|kita-kind|erzieher)""", RegexOption.IGNORE_CASE)

/**
 * The price of a children's show, which carries no `Eintritt` (#3914): the `Erwachsene` ticket, the full price as `Eintritt`
 * is beside `Ermäßigt`, else the `Kinder…` one. The Kita and school-class rates are group rates and never the price.
 */
internal fun childrensAdmission(prices: Map<String, BigDecimal?>): BigDecimal? =
    prices.entries.firstOrNull { it.key.trim().equals(ADULT_PRICE_LABEL, ignoreCase = true) }?.value
        ?: prices.entries.firstOrNull { it.key.trim().startsWith(CHILD_TICKET_LABEL, ignoreCase = true) }?.value

private const val ADULT_PRICE_LABEL = "Erwachsene"
private const val CHILD_TICKET_LABEL = "Kinder"

/**
 * The type for the house's free-text genre label. Comedy and Kabarett are matched first, so
 * "Comedy-Theater" and "Musikkabarett" are comedy (#2314), then stage formats before music, and
 * `Party` last (#3756); an unknown label, such as `Wintermarkt`, is [EventType.OTHER].
 */
internal fun genreType(genre: String?): String {
    val label = genre?.lowercase() ?: return EventType.OTHER.name
    return GENRE_TYPES.entries.firstOrNull { (keyword, _) -> keyword in label }?.value ?: EventType.OTHER.name
}

private val GENRE_TYPES: Map<String, String> =
    linkedMapOf(
        "comedy" to EventType.COMEDY.name,
        "kabarett" to EventType.COMEDY.name,
        "cabaret" to EventType.COMEDY.name,
        "theater" to EventType.SHOW.name,
        "zauber" to EventType.SHOW.name,
        "magie" to EventType.SHOW.name,
        "hörspiel" to EventType.SHOW.name,
        "puppen" to EventType.SHOW.name,
        "varieté" to EventType.SHOW.name,
        "show" to EventType.SHOW.name,
        "clown" to EventType.SHOW.name,
        "zirkus" to EventType.SHOW.name,
        "akrobatik" to EventType.SHOW.name,
        "märchen" to EventType.SHOW.name,
        // Not bare `oper`, which a substring match finds in `Kooperation`
        "kinderoper" to EventType.SHOW.name,
        "lesung" to EventType.READING.name,
        "leseshow" to EventType.READING.name,
        "poetry" to EventType.READING.name,
        "slam" to EventType.READING.name,
        "film" to EventType.SCREENING.name,
        "vortrag" to EventType.READING.name,
        "konzert" to EventType.CONCERT.name,
        // EVENT_SCOPE.md §3.2: a sing-along is in because acts on stage play
        "mitsing" to EventType.CONCERT.name,
        "musik" to EventType.CONCERT.name,
        "music" to EventType.CONCERT.name,
        "songwriter" to EventType.CONCERT.name,
        "liedermacher" to EventType.CONCERT.name,
        "jazz" to EventType.CONCERT.name,
        "a capella" to EventType.CONCERT.name,
        "a cappella" to EventType.CONCERT.name,
        "party" to EventType.PARTY.name,
        // Last, so `Kindertheater`, `Kinderkonzert` and `Kinderparty` keep their own type; the bare `Kinder` label is a show (#3914)
        "kinder" to EventType.SHOW.name
    )
