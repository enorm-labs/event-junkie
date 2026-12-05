package de.norm.events.scraper.mikropol

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ISO_DATE_LENGTH
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.extractSupportFromSubtitle
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.ogImageUrl
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.promoterFromCredit
import de.norm.events.scraper.splitPromoterCredit
import de.norm.events.scraper.stripFriendsTail
import de.norm.events.scraper.stripRelocationPrefix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parser for Mikropol Berlin event detail pages (`/event/<date-slug>/`).
 *
 * One `.single-event` block: an `h1.entry-title`, an optional `h2.support` line, an inline
 * `.event-details` box (`DD.MM.YYYY` date, `Beginn` / `Einlass` times and an `Abendkasse` door price), a `.ticket-links`
 * Eventim button, an `a.event-image` poster, an `.eventnotes` description, and a `.promoter`
 * credit ("Trinity Music presents:") above the title. A sold-out / cancelled show carries a
 * `.canceledsoldout` badge (`Ausverkauft` / `Abgesagt`); a relocated show opens its title with
 * a "verlegt in den … –" note. No JSON-LD.
 *
 * A run over several days renders its `.eventdates` as a range (`8.01.2027 - 10.01.2027`), whose
 * second date is the end. A title with `Fest` is a festival (`Berlin Bowie Fest 2027`, event 14865). A festival's notes
 * can list its acts under a `The festival programme includes:` heading, one per line, and its DJs under `DJs`
 * ([programmeActs], event 16865).
 *
 * The `Abendkasse` slot is empty on most pages, which stores no price. A free night prints
 * `<b>Abendkasse:</b> 0,00 €` there, and its notes say "Eintritt: Frei".
 *
 * The notes keep their bold and italic (#5983): the venue bolds act names and a festival's programme. The free-entry
 * rule reads the plain copy, [stripMarkupOrNull] of them; [programmeActs] reads the notes' elements, not the text.
 *
 * Source for what the overview lacks — description, image, ticket URL, door price — and carries the shared
 * fields (date, times, status) too, so a successful fetch is a complete event; the overview
 * fills gaps (or stands in entirely when the fetch fails) via
 * [MikropolWebsiteImporter.fillGapsFromOverview].
 *
 * @see MikropolOverviewPageScraper for overview parsing (discovery, date, fallback).
 * @see MikropolWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://mikropol-berlin.de/event/2026-07-14-house-of-protection/">Example detail page</a>
 */
class MikropolDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without an event title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val content = document.body()

        val rawTitle = content.textAt("h1.entry-title")
        if (rawTitle == null) {
            logger.warn { "Detail page has no event title, skipping" }
            return null
        }
        val title = cleanEventTitle(stripRelocationPrefix(rawTitle)).text

        val slug = extractEventSlug(sourceUrl, "/event/")
        val support = content.textAt("h2.support")
        val details = content.textAt("div.event-details").orEmpty()
        val statusBadge = content.textAt("div.canceledsoldout").orEmpty()
        val notes = content.selectFirst("div.eventnotes")
        val description = notes?.descriptionText(keepMarkup = true)
        val plainDescription = stripMarkupOrNull(description)
        val boxOffice = parseLabelledPrices(details).boxOffice

        val eventType = mikropolEventType(title)
        val dates = content.textAt("span.eventdates")?.split(DATE_RANGE_SEPARATOR).orEmpty()
        return ScrapedEvent(
            title = title,
            subtitle = support,
            description = description,
            eventType = eventType,
            // Prefer the slug's ISO date prefix, then the German `.eventdates` rendering.
            eventDate =
                parseIsoDate(slug.take(ISO_DATE_LENGTH))
                    ?: parseGermanDate(dates.firstOrNull())
                    ?: UNRESOLVED_EVENT_DATE,
            endDate = dates.getOrNull(1)?.let(::parseGermanDate),
            doorsTime = labelledClock(details, DOORS_LABELS),
            startTime = labelledClock(details, START_LABELS),
            imageUrl =
                content.hrefAt("a.event-image")
                    ?: document.ogImageUrl(),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.MIKROPOL.sourceIdPrefix}$slug",
            ticketUrl = content.hrefAt("div.ticket-links a.ticket"),
            priceBoxOffice = boxOffice,
            free = detectFree(priceBoxOffice = boxOffice) || hasFreeEntryPhrase(plainDescription),
            // Sold-out and cancelled render in the `.canceledsoldout` badge; a relocation lives in the title.
            soldOut = statusBadge.contains(SOLD_OUT_TEXT, ignoreCase = true) || cleanEventTitle(rawTitle).soldOut,
            status = parseEventStatus("$statusBadge $rawTitle"),
            statusNote = rawTitle,
            artists =
                notes?.let(::programmeActs).orEmpty().ifEmpty {
                    buildArtistsForEventType(withoutTrailingSupport(title, support), support, eventType)
                },
            promoters = parsePromoters(content)
        )
    }

    /**
     * The promoter credit above the title — `<div class="promoter">Trinity Music presents:</div>` —
     * with its `presents:` / `präsentiert:` frame stripped (#1532), and split by [splitPromoterCredit]
     * (`DRIFT & Puschen presents:`).
     */
    private fun parsePromoters(content: Element): List<String> =
        content
            .textAt("div.single-event div.promoter")
            .let(::promoterFromCredit)
            ?.let(::splitPromoterCredit)
            .orEmpty()

    private companion object {
        /** The Events-Manager sold-out badge text (`Ausverkauft`). */
        private const val SOLD_OUT_TEXT = "ausverkauft"

        /** The dash between the two dates of a run: `8.01.2027 - 10.01.2027`. */
        private val DATE_RANGE_SEPARATOR = Regex("""\s+[-–]\s+""")
    }
}

/**
 * The title with a support act the support line names cut from its end. Mikropol repeats the
 * support act in the title — `tomas tulpe DJANE SHEENA` over `support: djane sheena` — which
 * would bill the whole title as one headliner (#3750). Only the artists read this; the stored
 * title stays as the venue writes it.
 */
internal fun withoutTrailingSupport(
    title: String,
    support: String?
): String =
    extractSupportFromSubtitle(support).fold(title.trim()) { headliners, act ->
        val cut = headliners.dropLast(act.length)
        if (headliners.endsWith(act, ignoreCase = true) && cut.endsWith(' ') && cut.isNotBlank()) cut.trimEnd() else headliners
    }

/** The type a title names, a concert by default; `Fest` is a festival (`Berlin Bowie Fest 2027`, event 14865). */
internal fun mikropolEventType(title: String): String = inferConcertVenueType(title, subtitle = null, venueKeywords = FESTIVAL_KEYWORDS)

/** `Festival` is a shared cue already. */
private val FESTIVAL_KEYWORDS = mapOf("fest" to EventType.FESTIVAL.name)

/**
 * The acts a festival's notes list after a `The festival programme includes:` paragraph, one per line, and the DJs of a
 * paragraph that opens on `DJs`, up to the first paragraph that does not open bold. A `feat` line or tail bills a guest of
 * the act before it (`Dub Brut feat Eddie Argos`).
 * Nothing without the heading.
 */
internal fun programmeActs(notes: Element): List<ScrapedArtist> {
    val paragraphs = notes.select("p")
    val heading = paragraphs.indexOfFirst { PROGRAMME_HEADING.matches(it.text().trim()) }
    if (heading < 0) return emptyList()
    return paragraphs
        .drop(heading + 1)
        .takeWhile { it.firstElementChild()?.normalName() in BOLD_TAGS }
        .flatMap { paragraph ->
            val lines =
                paragraph
                    .descriptionText()
                    ?.lines()
                    .orEmpty()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            if (lines.firstOrNull().equals(DJS_HEADING, ignoreCase = true)) {
                lines.drop(1).map { ScrapedArtist(it.replace(DJS_PREFIX, ""), ArtistRole.DJ) }
            } else {
                lines.flatMap(::programmeLine)
            }
        }
}

/** One programme line: an act and its `feat` guests, or a `feat` line that adds guests to the act above. */
private fun programmeLine(line: String): List<ScrapedArtist> {
    val feat = FEAT_WORD.find(line)
    val act = (if (feat == null) line else line.substring(0, feat.range.first)).trim()
    val guests = feat?.let { line.substring(it.range.last + 1).split(GUEST_BREAK) }.orEmpty()
    return listOfNotNull(act.takeIf { it.isNotEmpty() }?.let { ScrapedArtist(stripFriendsTail(it)) }) +
        guests.map { it.trim() }.filter { it.isNotEmpty() }.map { ScrapedArtist(it, ArtistRole.GUEST) }
}

private val PROGRAMME_HEADING = Regex("""(?:the\s+)?(?:festival\s+)?programm?e?\s+(?:includes|umfasst)\s*:|$LINE_UP_WORD\s*:""", RegexOption.IGNORE_CASE)
private val BOLD_TAGS = setOf("b", "strong")
private const val DJS_HEADING = "DJs"
private val DJS_PREFIX = Regex("""^DJs\s+""")
private val FEAT_WORD = Regex("""(?:^|\s)feat\.?\s""", RegexOption.IGNORE_CASE)
private val GUEST_BREAK = Regex("""\s+&\s+|,\s+""")
