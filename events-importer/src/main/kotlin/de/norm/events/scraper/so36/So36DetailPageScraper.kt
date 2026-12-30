package de.norm.events.scraper.so36

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.PRESENTED_BY_WORDS
import de.norm.events.scraper.ROLE_LABEL_PREFIX
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.SUPPORT_ROLE_PREFIX
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.billsMarket
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.hasLanguageMarker
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isBoxOfficeLabel
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.jsonLdEvents
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.ogImageUrl
import de.norm.events.scraper.performersBilledWith
import de.norm.events.scraper.promoterFromCredit
import de.norm.events.scraper.refineConcertVenueType
import de.norm.events.scraper.schemaDate
import de.norm.events.scraper.schemaStatus
import de.norm.events.scraper.splitBilingualDescription
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.textAt
import de.norm.events.scraper.withoutLegalForm
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import org.jsoup.nodes.Document
import java.math.BigDecimal
import java.time.LocalTime
import java.util.Locale

/**
 * Pure HTML parser for SO36 event detail (`/produkte/…`) pages — the **primary data source**.
 *
 * Most fields come straight from the server-rendered HTML and schema.org microdata:
 * - title (`h1 [itemprop=name]`), category (`.supertitle`), subtitle (`.subtitle`)
 * - doors / start times (the "Einlass … Beginn …" clock line)
 * - description (`.product_description`), poster image (`og:image`)
 * - ticket price (`[itemprop=price]` content) and the external ticket-shop link
 * - free admission (the ticket tab's `Eintritt frei / Admission free!` notice)
 * - promoter (the `Anbieter/Veranstalter` field, `.product_merchant`; on a night it credits to SO36,
 *   the credit on the page itself, see [houseNightCredits]). A band that sells its own tickets is
 *   its own merchant, and that credit is dropped: it only repeats the line-up (#4043). Its company too: `Paves 16 GmbH` (#6212).
 *
 * Only two fields come from the schema.org `Event` JSON-LD block, having no reliable HTML
 * rendering: the ISO `startDate` (four-digit, time-zoned) and the `eventStatus` (scheduled /
 * cancelled / postponed). The JSON-LD *offer* `availability` is deliberately **ignored** for
 * sold-out detection: SO36 sells most events through external shops, which report on-platform
 * availability as `SoldOut` even when tickets are freely available elsewhere.
 *
 * **A ticket SO36 sells for another house is not an SO36 night** (#5702, the rule #4042 sets at Gretchen). The shop sells
 * nights at Gleis9 in Bochum or at Hole44 with SO36 as the merchant, so the JSON-LD `location` decides, and [isOutOfScope]
 * drops the event. The other house is not imported here: a source imports for one venue only, and Hole 44 has its own.
 * A market is dropped the same way ([billsMarket], EVENT_SCOPE.md §3.2): the `NACHTFLOHMARKT` the house holds every few months.
 *
 * The description stays plain on purpose (#6023): its bold and italic is mostly layout, headlines and warnings
 * (`**ROLLER DISCO!**`), FAQ questions in bold and answers in italic and price lines (`**Abendkasse: 9€**`).
 *
 * @see So36OverviewPageScraper for overview parsing (discovery, date/title fallback).
 * @see So36WebsiteImporter for the HTTP fetch orchestrator.
 */
class So36DetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * True when the title bills a market ([billsMarket]), or when the JSON-LD `location` names a place that is not SO36,
     * case and whitespace ignored. The merchant cannot decide the place: SO36 is the merchant for the other houses too. A
     * page without a `location` stays in scope, so a page the shop renders without JSON-LD is not lost.
     */
    fun isOutOfScope(document: Document): Boolean {
        val title = document.textAt("h1 [itemprop=name]")
        val location =
            document
                .jsonLdEvents()
                .firstOrNull()
                ?.path("location")
                ?.stringOrNull("name")
                ?.collapseWhitespace()
        val reason =
            when {
                title != null && billsMarket(title) -> "it is a market"
                location == null || location.filterNot(Char::isWhitespace).equals(VENUE_NAME, ignoreCase = true) -> return false
                else -> "it is held at $location"
            }
        logger.at(Level.INFO) {
            message = "Skipping SO36 event '$title': $reason"
            payload = mapOf(LogFields.EVENT_SOURCE_ID to so36SourceId(document.location()))
        }
        return true
    }

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without an event title, so the
     * importer can fall back to the overview data.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val title = document.textAt("h1 [itemprop=name]")
        if (title.isNullOrBlank()) {
            logger.warn { "Detail page has no event title, skipping" }
            return null
        }

        val merchant = document.textAt(".product_merchant b")
        val houseNight = merchant == null || merchant.equals(VENUE_NAME, ignoreCase = true)
        val shownSubtitle = document.textAt("small.subtitle")
        val subtitleCredit = shownSubtitle?.takeIf { houseNight }?.let(::subtitleCredit)
        val subtitle = shownSubtitle.takeIf { subtitleCredit == null }
        val eventType =
            refineBySubtitle(refineConcertVenueType(mapEventType(document.textAt("small.supertitle:not(.ticketsfor)")), title), title, subtitle)
        val jsonLd = document.jsonLdEvents().firstOrNull()
        val (doorsTime, startTime) = parseTimes(document)
        val (presale, boxOffice, priceNote) = parsePrices(document)
        val description = parseDescription(document)
        val bilingual = splitBilingualDescription(description?.takeIf(::hasLanguageMarker))
        val eventDate = jsonLd?.schemaDate("startDate")
        val artists =
            if (eventType == EventType.FESTIVAL.name) {
                dayLineup(subtitle)
                    .ifEmpty { descriptionRoster(document, festivalDay(document, title, subtitle, eventDate)) }
                    .ifEmpty { labelledBandList(document) }
                    .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
            } else {
                parseArtists(document, showNamedAct(title, description) ?: title, subtitle, eventType, description)
            }
        val merchantPromoter = merchant?.takeUnless { billsAct(artists, it) }
        if (!houseNight && merchantPromoter == null) logger.debug { "Dropping merchant '$merchant' of '$sourceUrl': it is a billed act" }

        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = bilingual?.original ?: description,
            descriptionAlt = bilingual?.alt,
            eventType = eventType,
            // The detail JSON-LD carries the authoritative date; sentinel when absent, so the overview's
            // date is used via So36WebsiteImporter.fillGapsFromOverview.
            eventDate = eventDate ?: UNRESOLVED_EVENT_DATE,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl = parseImageUrl(document),
            sourceUrl = sourceUrl,
            sourceId = so36SourceId(sourceUrl),
            ticketUrl = parseTicketUrl(document, sourceUrl),
            pricePresale = presale,
            priceBoxOffice = boxOffice,
            priceNote = priceNote,
            free = document.isFreeAdmission(),
            status = jsonLd?.schemaStatus() ?: EventStatus.SCHEDULED.name,
            artists = artists,
            promoters =
                if (houseNight) {
                    subtitleCredit?.let(::listOf) ?: houseNightCredits(document.descriptionLines())
                } else {
                    listOfNotNull(merchantPromoter)
                }
        )
    }

    /**
     * The "Einlass: HH:mm … Beginn: HH:mm" clock line as a (doors, start) pair. Scoped to the block
     * carrying the clock icon so a stray time elsewhere cannot be mistaken for it.
     */
    private fun parseTimes(document: Document): Pair<LocalTime?, LocalTime?> {
        val clockText =
            document
                .select(".inside")
                .firstOrNull { it.selectFirst("i.fa-clock-o") != null }
                ?.text()
                .orEmpty()
        val doorsTime = labelledClock(clockText, DOORS_LABELS)
        val startTime = labelledClock(clockText, START_LABELS)
        return doorsTime to startTime
    }

    /** The poster image from the Open Graph `og:image` meta tag. */
    private fun parseImageUrl(document: Document): String? = document.ogImageUrl()

    /**
     * The paragraphs of `.product_description`, each `<br>` kept. A `<br><br>` inside one `<p>` is a paragraph of its own
     * (event 11759), and a text in both languages is one `<p>`, broken where the halves meet (#330). A list the venue
     * writes one name to a paragraph under a label stays one paragraph, a name to a line ([listUnderLabel], event 22299).
     */
    private fun parseDescription(document: Document): String? =
        listUnderLabel(document.select(".product_description p").map { htmlParagraphText(it.html()) })
            .joinToString("\n\n")
            .ifEmpty { null }

    /**
     * The ticket link: an outside shop's, or this page itself when it sells through the venue's own
     * cart (`/cart/add/<id>`), since the page is then the place to buy (#2274).
     */
    private fun parseTicketUrl(
        document: Document,
        sourceUrl: String
    ): String? =
        document.hrefAt(".variants-listing a.btn-buyme")
            ?: sourceUrl.takeIf { document.selectFirst(".variants-listing a.btn-buyme[href^=/cart/add/]") != null }

    /**
     * The presale and box-office prices from the schema.org offers, one table row per category, named
     * `<night> | <category>` (`| regulär`, `| ermäßigt`, `| Abendkasse`). An `Abendkasse` row is the
     * box-office price and a concession row is skipped; the presale is the cheapest of the rest.
     * Without offer rows, the lowest `[itemprop=price]` on the page is the presale. Presale tiers at
     * different prices (`Ticket social` / `regular` / `support`) keep the cheapest and name every
     * tier in the note, so the dearer ones stay visible (docs/DATA_MODEL.md, #2274).
     */
    private fun parsePrices(document: Document): Triple<BigDecimal?, BigDecimal?, String?> {
        val offers =
            document.select("[itemprop=offers]").mapNotNull { offer ->
                val price = offer.selectFirst("[itemprop=price][content]")?.attr("content")?.toBigDecimalOrNull()
                price?.let {
                    offer
                        .textAt("[itemprop=name]")
                        .orEmpty()
                        .substringAfterLast("|")
                        .trim() to it
                }
            }
        if (offers.isEmpty()) {
            val lowest = document.select("[itemprop=price][content]").mapNotNull { it.attr("content").toBigDecimalOrNull() }.minOrNull()
            return Triple(lowest, null, null)
        }
        val (door, online) = offers.partition { (category, _) -> isBoxOfficeLabel(category) }
        val tiers = online.filterNot { (category, _) -> CONCESSION_CATEGORY.containsMatchIn(category) }
        val note =
            tiers
                .takeIf { t ->
                    t.map { it.second.stripTrailingZeros() }.distinct().size > 1
                }?.joinToString(" / ") { (category, price) -> "$category ${euros(price)}" }
        return Triple(tiers.minOfOrNull { it.second }, door.minOfOrNull { it.second }, note)
    }

    /** A price as the venue prints it: `24,50 €`. */
    private fun euros(price: BigDecimal): String = "%.2f €".format(Locale.GERMANY, price)

    /**
     * The artist list for concerts: the title is the headliner (unless a placeholder like "TBA"),
     * then support acts from the subtitle ([parseSupportActs]), else from a bold `Support:` line in the
     * description ([descriptionSupport]). A festival bills the acts of its
     * description ([descriptionRoster]); a show or comedy night bills the performers its subtitle
     * names after `mit` (`Qualitätspodcast mit Till Reiners und Moritz Neumeier`,
     * [performersBilledWith]). A party bills the DJs of a `Line up:` line in its description
     * ([labelledLineup], ROLLER DISCO's `Line up: Rollers HiFi`, event 13792), else the acts of its
     * `LIVE ON STAGE:` and `BEHIND THE DECKS:` labels ([stageAndDecksActs]). Any other night
     * (readings, talks) carries no roster.
     *
     * The venue names a night and its acts as `"<night> mit <acts>"` ("SADTEMBER mit TAHA, JOHNBOY
     * M.IKARUS"), so the shared billing frame is switched on: the acts after the marker are the
     * headliners and the night's name is never one (#1132).
     *
     * A ` | ` splits the billing from a tag the venue adds (`SADSVIT | HYPHEN DASH`, whose ticket
     * line is `SADSVIT | Ticket`), so only the part before it is read.
     *
     * The [description] decides a title's single comma, as at every venue that passes one (#1832):
     * `DENIZ TEKIN, SOFT ANALOG` is two acts because the blurb names both (#5371).
     *
     * A title that bills nobody gives way to a `+`-joined subtitle ([subtitleCoBill]).
     *
     * A bracket that names the festival the show belongs to is not part of the act: `24/7 DIVA HEAVEN (DIVA FEST)` bills
     * `24/7 DIVA HEAVEN` ([BRACKETED_FESTIVAL], event 20058).
     */
    private fun parseArtists(
        document: Document,
        title: String,
        subtitle: String?,
        eventType: String?,
        description: String?
    ): List<ScrapedArtist> {
        if (eventType == EventType.COMEDY.name && SOLO_PROGRAMME.matches(subtitle?.trim().orEmpty())) return headlinersFromTitle(title)
        if (eventType == EventType.SHOW.name || eventType == EventType.COMEDY.name) return performersBilledWith(subtitle)
        if (eventType == EventType.PARTY.name) {
            val lines = document.descriptionLines()
            return labelledLineup(lines).map { ScrapedArtist(name = it, role = ArtistRole.DJ) }.ifEmpty { stageAndDecksActs(lines) }
        }
        if (eventType != EventType.CONCERT.name) return emptyList()

        val supportActs =
            parseSupportActs(subtitle).ifEmpty { descriptionSupport(document).map { ScrapedArtist(name = it, role = ArtistRole.SUPPORT) } }
        val billing = QuotedWork.withoutTail(title.substringBefore(" | ").replace(BRACKETED_FESTIVAL, ""), description)
        return labelledActs(document).ifEmpty {
            headlinersFromTitle(billing, unpackWithFrame = true, description = description).ifEmpty { subtitleCoBill(subtitle) } + supportActs
        }
    }

    /**
     * Splits a support subtitle into act names. SO36 writes the line in two shapes: opening with a
     * joiner, "+" or "&" ("+ GUM + CLAVV", "+ Support: cosmic joke & bad beat", "& CRAWLSPACE &
     * PINTGLASS & GHETTO JUSTICE"), or with a support label ("Support: DEMOB HAPPY", "Special Guest:
     * The Flatliners"). Any other subtitle is a tagline ("Die Indie-Pop Party") and yields nothing —
     * `feat.` included, because "feat. Birte Volta mit Special-Guests" bills the headliner's guest,
     * not a support act (#1903).
     *
     * An "&" line is support, not a co-bill: SO36 puts co-headliners in the title ("MASTER BOOT
     * RECORD & FULCI"), and the NASTY page names only NASTY on its ticket and the "&" acts as "mit
     * dabei" (#1928). A band with "&" in its name ("PÖBEL & GESOCKS") is a `KNOWN_SINGLE_ACTS` pin.
     *
     * [splitSupportActs] cuts on commas, `+` and `/` and handles `&` / `and` /
     * `und` per boundary — "Earth Tongue und Scott Hepple & The Sun Band" yields "Earth Tongue"
     * and "Scott Hepple & The Sun Band" without mangling either. Each act's leading role label
     * ("Support:", "Special Guest(s):", "div. Supports", …) is stripped, and any chunk that is not
     * an act — a bare label, "TBA", an event-segment label like "ACID AFTERSHOW"
     * ([isNonArtistName]) — is dropped. An `Aftershow mit <DJ>` chunk bills the DJ who plays it ([AFTERSHOW_LEAD_IN], event 16531).
     * A `<act> mit <act>` chunk is a joint set: the second act joins the first as its guest ([JOINT_SET], event 20057).
     */
    private fun parseSupportActs(subtitle: String?): List<ScrapedArtist> {
        val line = subtitle?.trimStart().orEmpty()
        if (!isSupportLine(line)) return emptyList()
        return splitSupportActs(if (line.first() in SUPPORT_JOINERS) line.drop(1) else line)
            .map { it.replaceFirst(ROLE_LABEL_PREFIX, "").trim() }
            .flatMap { chunk ->
                AFTERSHOW_LEAD_IN.matchEntire(chunk)?.let { listOf(ScrapedArtist(name = it.groupValues[1].trim(), role = ArtistRole.DJ)) }
                    ?: jointSet(chunk)
                    ?: listOf(ScrapedArtist(name = chunk, role = ArtistRole.SUPPORT))
            }.filter { it.name.isNotBlank() && !isNonArtistName(it.name) }
    }

    /** `Gina D'Orio mit Chris Imler`: the first act, then the second on its row as a guest. Null for any other chunk. */
    private fun jointSet(chunk: String): List<ScrapedArtist>? {
        val (act, guest) = JOINT_SET.matchEntire(chunk)?.destructured ?: return null
        if (isNonArtistName(act) || isNonArtistName(guest)) return null
        return listOf(
            ScrapedArtist(name = act.trim(), role = ArtistRole.SUPPORT),
            ScrapedArtist(name = guest.trim(), role = ArtistRole.GUEST, featuredWithPrevious = true)
        )
    }
}

/** The numeric product id from a `/produkte/<id>-…` path. */
private val PRODUCT_ID_PATTERN = Regex("""/produkte/(\d+)""")

/** The [ScrapedEvent.sourceId] of a `/produkte/<id>-…` detail URL. */
private fun so36SourceId(url: String): String =
    EventSource.SO36.sourceIdPrefix +
        PRODUCT_ID_PATTERN
            .find(url)
            ?.groupValues
            ?.get(1)
            .orEmpty()

/**
 * Whether the ticket tab shows the free-admission notice where a price category would be. A free
 * night has no `€` figure at all, so the price microdata cannot say it.
 */
private fun Document.isFreeAdmission(): Boolean =
    select(".tabs .panel-body .alert")
        .any { hasFreeEntryPhrase(it.text()) }

/** The `Anbieter/Veranstalter` name on the house's own nights, and on nights the shop files under the venue. */
private const val VENUE_NAME = "SO36"

/**
 * The promoter a credit subtitle names (`Präsentiert von Subculture Fight Stories`), read on a night
 * filed under the venue. The subtitle is then a credit, not a subtitle, and is not stored.
 */
private fun subtitleCredit(subtitle: String): String? =
    promoterFromCredit(subtitle.takeIf { SUBTITLE_CREDIT.containsMatchIn(it) })
        ?.takeUnless { it.equals(VENUE_NAME, ignoreCase = true) }

/**
 * The act of a `<show> - <act>` title, when the description names the act on its own and never
 * the show: `HERE WE ARE - BRIGADE LOCO` celebrates "10 years of Brigade Loco" (event 12027). A tour name is never the act,
 * so `DOMINIUM - NIGHT IS CALLING TOUR 2026` keeps Dominium. Also the act of a `<n> JAHRE <act>` title, when the description
 * names it outside the title: `30 JAHRE TIEFENRAUSCH` tells how "Tiefenrausch" was founded (event 17646). The shared rule
 * leaves such a title unbilled, because the name can be a club's own birthday, so SO36's own stays unbilled here too.
 * Null for any other title.
 */
private fun showNamedAct(
    title: String,
    description: String?
): String? {
    if (description == null) return null
    val prose = description.replace(title, "", ignoreCase = true)
    ANNIVERSARY_TITLE.matchEntire(title.trim())?.let { match ->
        val act = match.groupValues[1].trim()
        return act.takeIf { !it.equals(VENUE_NAME, ignoreCase = true) && !isNonArtistName(it) && standsAlone(it, prose) }
    }
    val parts = title.split(SPACED_DASH).map { it.trim() }
    if (parts.size != 2 || parts.any { it.isBlank() }) return null
    val (show, act) = parts
    val namesAnAct = stripArtistSuffix(act) == act && !isNonArtistName(act)
    return act.takeIf { namesAnAct && standsAlone(act, prose) && !standsAlone(show, prose) && !QuotedWork.quotes(act, description) }
}

/** A title that is only an anniversary and a name: `30 JAHRE TIEFENRAUSCH`, `25 Years of Skeptic`. */
private val ANNIVERSARY_TITLE = Regex("""\d+\.?\s+(?:jahre|years)(?:\s+of)?\s+(\p{L}[\p{L}\d'’ .&-]*)""", RegexOption.IGNORE_CASE)

/** Whether [name] occurs in [text] as a whole phrase, ignoring case. */
private fun standsAlone(
    name: String,
    text: String
): Boolean = Regex("""(?<![\p{L}\d])${Regex.escape(name)}(?![\p{L}\d])""", RegexOption.IGNORE_CASE).containsMatchIn(text)

/** The one space-padded dash between a show's name and its act. */
private val SPACED_DASH = Regex("""\s+[-–—]\s+""")

/** A record the description quotes, `„Love and Energy"`, which a title may name after its act (event 16835). */
private object QuotedWork {
    /** A title split at its first spaced dash, into the act and the tail after it. */
    private val DASHED_TAIL = Regex("""^(.+?)\s+[-–—]\s+(.+)$""")

    /** A span in straight, German or curly quotes. */
    private val QUOTED = Regex("""["„“”]([^"„“”]+)["“”]""")

    /** Whether [description] quotes [name] as a work. */
    fun quotes(
        name: String,
        description: String?
    ): Boolean = QUOTED.findAll(description.orEmpty()).any { it.groupValues[1].trim().equals(name.trim(), ignoreCase = true) }

    /**
     * The title less a dashed tail the [description] quotes: `KY-MANI MARLEY – LOVE AND ENERGY` names the album, so the
     * conjunction inside it is no co-bill.
     */
    fun withoutTail(
        title: String,
        description: String?
    ): String {
        val (head, tail) = DASHED_TAIL.matchEntire(title)?.destructured ?: return title
        return if (quotes(tail, description)) head else title
    }
}

/** A festival named in a bracket after the act: `(DIVA FEST)`, `(Ska Festival)`. */
private val BRACKETED_FESTIVAL = Regex("""\s*\([^()]*\bfest(?:ival)?\)\s*$""", RegexOption.IGNORE_CASE)

/**
 * Two acts joined by `mit` in a support chunk, each opening with a capital. A backing (`mit Band`, `mit Orchester`) is the act's
 * own and not a second act.
 */
private val JOINT_SET =
    Regex("""^(\p{Lu}.*?)\s+(?i:mit)\s+(?!(?i:band|orchester|orchestra|ensemble|chor|streichern?|special|gästen|gaesten|freunden)\b)(\p{Lu}.*)$""")

/** The after-show lead-in before the DJ who plays it: `Aftershow mit DJ Teenage Depression`. */
private val AFTERSHOW_LEAD_IN = Regex("""^after[ -]?(?:show|party)(?:[ -]party)?\s+(?:mit|with)\s*:?\s+(.+)$""", RegexOption.IGNORE_CASE)

/** Whether [name], less its legal form, is one of [artists], ignoring case and runs of whitespace. */
private fun billsAct(
    artists: List<ScrapedArtist>,
    name: String
): Boolean {
    val act = withoutLegalForm(name).collapseWhitespace()
    return artists.any { it.name.collapseWhitespace().equals(act, ignoreCase = true) }
}

/** A subtitle that opens with a [PRESENTED_BY_WORDS] intro. */
private val SUBTITLE_CREDIT = Regex("""^\s*(?:$PRESENTED_BY_WORDS)\b""", RegexOption.IGNORE_CASE)

/**
 * The lines of the description block, a leading `<div>` included: CODEFENDANTS opens with
 * `<div>Destiny Tourbooking presents</div>` above its paragraphs.
 */
private fun Document.descriptionLines(): List<String> =
    select(".product_description > p, .product_description > div")
        .flatMap { htmlParagraphText(it.html())?.lines().orEmpty().filter(String::isNotEmpty) }

/**
 * The promoters a night filed under the venue credits in its description (#3319): the first line
 * when it is a credit (`Destiny Tourbooking presents`, `Subculture Fight Stories präsentieren:`), else
 * a `Presented by …` line, else a `Tourveranstalter: …` line. The venue itself is dropped.
 *
 * A German `präsentiert von …` line in the body lists media partners (`präsentiert von OX, VISIONS,
 * DIFFUS & livegigs.de`) and is not read, nor is `Präsentatoren:`, which names sponsors. A credit
 * naming more than [MAX_CREDITED_PARTIES] is a sponsor roll (`SO36, CORETEX, IRIEDAILY, … präsentieren`).
 */
private fun houseNightCredits(lines: List<String>): List<String> {
    val credit =
        lines.firstOrNull()?.let { PRESENTS_LINE.find(it) }
            ?: lines.firstNotNullOfOrNull { PRESENTED_BY_LINE.find(it) }
            ?: lines.firstNotNullOfOrNull { TOUR_PROMOTER_LINE.find(it) }
    val names =
        credit
            ?.groupValues
            ?.get(1)
            ?.split(',', '&')
            ?.map { it.trim().trimEnd('.').trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
    return if (names.size > MAX_CREDITED_PARTIES) emptyList() else names.filterNot { it.equals(VENUE_NAME, ignoreCase = true) }
}

/** The most parties a promoter credit names; a longer list is a sponsor roll. */
private const val MAX_CREDITED_PARTIES = 3

/** A whole line that credits its presenters: `<names> presents`, `<names> präsentiert:`, `<names> präsentieren:`. */
private val PRESENTS_LINE = Regex("""^(.+?)\s+(?:presents\s*:?|pr(?:ä|ae)sentier(?:t|en)\s*:)\s*$""", RegexOption.IGNORE_CASE)

/** An English credit line: `Presented by Sonido Muchacho, Entre Trópicos & SO36.` */
private val PRESENTED_BY_LINE = Regex("""^presented\s+by\s*:?\s+(.+)$""", RegexOption.IGNORE_CASE)

/** The tour promoter's labelled line: `Tourveranstalter: Headline Concerts`. */
private val TOUR_PROMOTER_LINE = Regex("""^tourveranstalter\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

/**
 * The venue files every ticketed night under `Konzert`, and the subtitle or a title prefix names
 * the real format: a `Punk- und Hardcore-Festival`, a `Tattoo Convention`, a `PANEL:`, a live
 * `Qualitätspodcast`. A support line is never read this way, so `+ Festival Band` stays a concert.
 * A title that names a festival ([isFestivalTitle]) is one here already, so its roster is read (#2829).
 * A subtitle that bills one night of a run (`TAG 1 MIT …`, [dayLineup]) makes the night a festival too.
 * A bingo night (`KIEZBINGO`, [BINGO_WORD]) is a hosted show, and its title is no act. A `Soloprogramm` subtitle is a comedian's.
 * A neighbourhood assembly or a plenum ([ASSEMBLY_WORD]) is a meeting, filed under `Event`, and no act is on stage (#6230).
 */
private fun refineBySubtitle(
    eventType: String,
    title: String,
    subtitle: String?
): String {
    val line = subtitle?.trimStart().orEmpty()
    return when {
        eventType != EventType.CONCERT.name -> eventType
        isFestivalTitle(title) -> EventType.FESTIVAL.name
        isSupportLine(line) -> eventType
        FESTIVAL_WORD.containsMatchIn(line) || DAY_LINEUP.containsMatchIn(line) -> EventType.FESTIVAL.name
        PODCAST_WORD.containsMatchIn(line) || BINGO_WORD.containsMatchIn(title) -> EventType.SHOW.name
        SOLO_PROGRAMME.matches(line.trim()) -> EventType.COMEDY.name
        CONVENTION_WORD.containsMatchIn(line) || PANEL_PREFIX.containsMatchIn(title) || ASSEMBLY_WORD.containsMatchIn(title) -> EventType.OTHER.name
        else -> eventType
    }
}

/** Whether a subtitle is a support line: it opens with a joiner or a support label. */
internal fun isSupportLine(line: String): Boolean = line.firstOrNull() in SUPPORT_JOINERS || SUPPORT_ROLE_PREFIX.containsMatchIn(line)

/** A comedian's evening, billed with the bare subtitle `Soloprogramm`: the title is the comedian. */
private val SOLO_PROGRAMME = Regex("""soloprogramm""", RegexOption.IGNORE_CASE)

/** A festival named in the subtitle: `Punk- und Hardcore-Festival - Tag 1`. */
private val FESTIVAL_WORD = Regex("""festival\b""", RegexOption.IGNORE_CASE)

/**
 * The acts a festival night bills in its subtitle: `TAG 1 MIT SOIFASS / NONCHALANT / BIERTOIFEL`. The title is
 * then only the festival's name (`GROSSSTADTWAHNSINN 2026 | TAG 1`). A name the venue cut short (`MIKE AND THE…`)
 * is dropped, because the full name is unknown.
 */
private fun dayLineup(subtitle: String?): List<String> {
    val line = subtitle.orEmpty()
    val frame = DAY_LINEUP.find(line) ?: return emptyList()
    return line
        .substring(frame.range.last + 1)
        .split('/')
        .map { it.replace(Typography.nbsp, ' ').trim() }
        .filter { it.isNotBlank() && !it.endsWith("…") && !it.endsWith("...") && !isNonArtistName(it) }
}

/** One night of a run and its acts: `TAG 1 MIT …`, `Day 2 with …`. */
private val DAY_LINEUP = Regex("""^\s*(?:tag|day)\s*\d+\s+(?:mit|with)\s+""", RegexOption.IGNORE_CASE)

/** A live podcast recording: `Qualitätspodcast mit Till Reiners und Moritz Neumeier`. */
private val PODCAST_WORD = Regex("""podcast\b""", RegexOption.IGNORE_CASE)

/** A bingo night, alone or as a compound's head: `KIEZBINGO`, `Bingo Night`. Not `Bingobongo`. */
private val BINGO_WORD = Regex("""bingo\b""", RegexOption.IGNORE_CASE)

/** A convention: `queere antifaschistische Tattoo Convention`. */
private val CONVENTION_WORD = Regex("""\bconvention\b""", RegexOption.IGNORE_CASE)

/** A panel named as the title's prefix: `PANEL: ¡MASH-IT-UP! WE WERE ALWAYS THERE!`. */
private val PANEL_PREFIX = Regex("""^\s*panel\s*:""", RegexOption.IGNORE_CASE)

/** An assembly, alone or as a compound's head: `KIEZVERSAMMLUNG KREUZBERG 2027`, `Mieterversammlung`, `Plenum`. */
private val ASSEMBLY_WORD = Regex("""versammlung|plenum\b""", RegexOption.IGNORE_CASE)

/** The characters that join a subtitle's acts to the headliner when they open it. */
private val SUPPORT_JOINERS = setOf('+', '&')

/** A concession category: `ermäßigt`, `erm.`, `reduced`, `Schüler`, `Student`. */
private val CONCESSION_CATEGORY = Regex("""erm(?:äßigt|aessigt|\.)|\breduced\b|\bconcession|sch(?:ü|ue)ler|\bstudent""", RegexOption.IGNORE_CASE)
