package de.norm.events.scraper.ufafabrik

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.genretag.isGenreLabel
import de.norm.events.scraper.CONCESSION_LABELS
import de.norm.events.scraper.CONJUNCTION_TAIL_MARKERS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ISO_DATE_LENGTH
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.billsMarket
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapSkippingFailures
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

private val logger = KotlinLogging.logger {}

/**
 * Pure parser for one month of the Drupal `calendar_view` programme, `/spielplan.html` or
 * `/program/YYYYMM`. Each `td.current-month` is a day with its `time[datetime]`, and each
 * `li.calendar-view-day__row` in it one show: time, room, labelled prices, teaser image, the
 * house's genre label, title and subtitle, and a banner for "Karten kaufen", "Ausverkauft" or
 * "Fällt aus". Padding days from the months either side are skipped, since their own page lists them.
 * A market is skipped too ([billsMarket], EVENT_SCOPE.md §3.2): the title or the subtitle names it, `der Wintermarkt in der ufaFabrik`.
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
        if (billsMarket("$title\n${subtitle.orEmpty()}")) {
            logger.info { "ufaFabrik: '$title' on $date is a market, skipping" }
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
        ).forChildrenIf(childrensPriceLabel(prices.keys))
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
    }
}

/**
 * The acts of a row. A concert title bills people with the German `mit` and a mid-title `Special Guest`
 * (#3106): `Ulla Meinecke mit Reinmar Henschke` is two acts, the one after `mit` her accompanist and so
 * support, and the guest of `… – special guest: Dotschy Reinhardt` is support too. Local, because at most
 * venues `mit` opens a night's guests, which is why the shared `WITH_FRAME_PATTERN` is opt-in. `Lacrimosa mit Orchester` and `X mit seiner Band` stay one act.
 * A subtitle that bills `<Act> & Special Guest <Guest>` names the acts of a night the title only names
 * (`Balkan Christmas Night`), and a sing-along bills nobody (#3731): a `Karaoke` or `Mitsing-Abend` label, or a title
 * that names the format (`Schalala - Das Mitsingding`, event 10730), whose hosts are named only in the blurb. The title
 * counts too, because the show page's second read has no label. Nor does a show about someone, whose subtitle
 * reads `Ein musikalischer Abend über …` (events 12457, 12458): its title names the subject, and the house names the
 * performers only in the blurb. A title act ending in `Party`, `Show`, `Revue` or `Gala` is the show's name, not an act
 * (`Gretchens Christmas Party`, #4419); a subtitle's acts and a special guest still count. The show page's
 * [description] can confirm that a show's title is its performer's name.
 */
internal fun ufaFabrikArtists(
    title: String,
    subtitle: String?,
    eventType: String,
    label: String? = null,
    description: String? = null
): List<ScrapedArtist> {
    if (listOfNotNull(label, title).any { SING_ALONG.containsMatchIn(it) }) return emptyList()
    if (subtitle != null && SHOW_ABOUT.containsMatchIn(subtitle)) return emptyList()
    if (eventType != EventType.CONCERT.name) return buildArtistsForEventType(title, subtitle, eventType, description)
    if (subtitle != null && SPECIAL_GUEST.find(title) == null && (SPECIAL_GUEST.find(subtitle)?.range?.first ?: 0) > 0) {
        return ufaFabrikArtists(subtitle, null, eventType)
    }
    val cut = SPECIAL_GUEST.find(title)?.takeIf { it.range.first > 0 }
    val billing = cut?.let { title.substring(0, it.range.first) } ?: title
    val guests =
        cut
            ?.let { headlinersFromTitle(title.substring(it.range.last + 1)) }
            .orEmpty()
            .map { it.copy(role = ArtistRole.SUPPORT) }
    val (fromTitle, fromSubtitle) = buildArtistsForEventType(billing, subtitle, eventType).partition { it.titleDerived }
    val headliners = fromTitle.filterNot { SHOW_TITLE.containsMatchIn(it.name) }.flatMap(::splitAtMit)
    return headliners + guests.flatMap(::splitAtMit) + fromSubtitle
}

private fun splitAtMit(artist: ScrapedArtist): List<ScrapedArtist> {
    val cuts = MIT.findAll(artist.name).filterNot { it.groupValues[1].lowercase() in MIT_TAIL_MARKERS }.toList()
    if (cuts.isEmpty()) return listOf(artist)
    val bounds = listOf(0) + cuts.flatMap { listOf(it.range.first, it.range.last + 1 - it.groupValues[1].length) } + artist.name.length
    return bounds
        .chunked(2)
        .map { (from, to) -> stripArtistSuffix(artist.name.substring(from, to)) }
        .filterNot { it.isBlank() || isNonArtistName(it) }
        .mapIndexed { index, name -> artist.copy(name = name, role = if (index == 0) artist.role else ArtistRole.SUPPORT) }
}

/** A mid-title guest credit, after a dash, `&`, `+`, a comma or `mit`; the guests follow. */
private val SPECIAL_GUEST =
    Regex("""\s*(?:(?:[-–—&+,]|\bmit\b)\s*)?\bspecial\s+guests?\b\s*:?\s*""", RegexOption.IGNORE_CASE)

/** A night where the audience sings: `Karaoke`, `Mitsing-Abend`, `Das Mitsingding`. */
private val SING_ALONG = Regex("karaoke|mitsing", RegexOption.IGNORE_CASE)

/** `Ein Abend über …`, `Ein musikalischer Abend für …`: a show about a person, not a billing. */
private val SHOW_ABOUT = Regex("""^\s*ein(?:\s+\p{L}+)?\s+abend\s+(?:über|für)\b""", RegexOption.IGNORE_CASE)

/** The last word of a show's name, not an act's. `Night` is not one: `Balkan Christmas Night` bills its acts in the subtitle. */
private val SHOW_TITLE = Regex("""\b(?:party|show|revue|gala)\s*$""", RegexOption.IGNORE_CASE)

/** A ` mit ` between two acts; the group is the next word, which can keep the name whole. */
private val MIT = Regex("""\s+mit\s+(\S+)""", RegexOption.IGNORE_CASE)

/** The shared band-tail words plus German possessives: `X mit seiner Band` is one act. */
private val MIT_TAIL_MARKERS: Set<String> = CONJUNCTION_TAIL_MARKERS + setOf("seiner", "seinem", "ihrer", "ihrem", "seinen", "ihren")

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
 * child or accompanying Erzieher*in, and no evening show carries such a label.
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
        "mitsing" to EventType.SHOW.name,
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
        "konzert" to EventType.CONCERT.name,
        "musik" to EventType.CONCERT.name,
        "songwriter" to EventType.CONCERT.name,
        "liedermacher" to EventType.CONCERT.name,
        "jazz" to EventType.CONCERT.name,
        "a capella" to EventType.CONCERT.name,
        "a cappella" to EventType.CONCERT.name,
        "party" to EventType.PARTY.name,
        // Last, so `Kindertheater`, `Kinderkonzert` and `Kinderparty` keep their own type; the bare `Kinder` label is a show (#3914)
        "kinder" to EventType.SHOW.name
    )
