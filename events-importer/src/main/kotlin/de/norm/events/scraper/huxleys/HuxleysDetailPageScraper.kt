package de.norm.events.scraper.huxleys

import de.norm.events.event.EventType
import de.norm.events.scraper.CleanedTitle
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ISO_DATE_LENGTH
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.promoterFromCredit
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Pure HTML parser for Huxleys Neue Welt event detail pages (`/event/YYYY-MM-DD-<slug>`, or a bare
 * post id such as `/event/9740`).
 *
 * One `article.event`: a `.tourtitel` tour name, an optional `.canceledsoldout` badge, an
 * `.event-info` box (poster, a labelled `Datum` / `Beginn` / `Einlass` block, the Eventim link)
 * and the `.event-content` blurb.
 *
 * Two things live only here. The **taxonomies** are slugs on the `article` element —
 * `event-tags-*` are real music genres (`electronic`, `indietronica`, unlike other venues' mixed
 * vocabularies), except `party`, which marks a club night and types it, `podcast`, which marks a stage show and types it, and
 * `promoters-*` the booking agency — read from the
 * class list at no extra request. The promoter comes from the hero's visible `<promoter> presents` credit first, since
 * the slug loses what the editor left out (`promoters-schoneberg` for "Konzertbüro Schoneberg",
 * #1139). And the page has **no heading of its own**: the act's name is only in the document
 * title with a site suffix, so the overview's `.eventname` stays authoritative and this scraper
 * derives a title only to stand alone (see [HuxleysWebsiteImporter.fillGapsFromOverview]).
 * A `.tourtitel` such as `DAS VPT INTERPRETIERT:` makes the title a staged work: a show with no act ([isInterpretationCredit]).
 *
 * @see HuxleysOverviewPageScraper for overview parsing (discovery, date, times, status, fallback).
 * @see HuxleysWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://huxleysneuewelt.de/event/2026-08-02-thievery-corporation">Example detail page</a>
 */
class HuxleysDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page into a [ScrapedEvent], or `null` without an event article or derivable title.
     *
     * @param sourceUrl the event's URL: [ScrapedEvent.sourceUrl], its date and [ScrapedEvent.sourceId].
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val article = document.selectFirst("article.event") ?: document.selectFirst("article")
        if (article == null) {
            logger.warn { "Detail page has no event article, skipping" }
            return null
        }
        val cleanedTitle = parseTitle(document)
        if (cleanedTitle == null) {
            logger.warn { "Detail page has no derivable title, skipping" }
            return null
        }
        val title = cleanedTitle.text

        val slug = extractEventSlug(sourceUrl, EVENT_PATH_PREFIX)
        val details = article.textAt(".event-info").orEmpty()
        val subtitle = article.textAt(".tourtitel")
        val genres = parseTaxonomy(article, GENRE_CLASS_PREFIX)
        val eventType =
            inferConcertVenueType(title).let {
                when {
                    it != EventType.CONCERT.name -> it
                    isInterpretationCredit(subtitle) -> EventType.SHOW.name
                    PARTY_TAG in genres -> EventType.PARTY.name
                    HUXLEYS_PODCAST_TAG in genres -> EventType.SHOW.name
                    else -> it
                }
            }
        val (presale, boxOffice, priceNote) = parsePrices(article)

        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = article.selectFirst(".event-content")?.descriptionText(keepMarkup = true),
            eventType = eventType,
            eventDate = parseIsoDate(slug.take(ISO_DATE_LENGTH)) ?: parseLabelledDate(details) ?: UNRESOLVED_EVENT_DATE,
            doorsTime = huxleysClock(details, DOORS_LABELS),
            startTime = huxleysClock(details, START_LABELS),
            // The linked file is the full-size poster; the nested <img> is a scaled-down variant.
            imageUrl = article.hrefAt("a.event-image"),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.HUXLEYS.sourceIdPrefix}$slug",
            ticketUrl = article.hrefAt(".ticket-links a.ticket"),
            pricePresale = presale,
            priceBoxOffice = boxOffice,
            priceNote = priceNote,
            genre = genres.joinToString(", ").takeIf { it.isNotBlank() },
            soldOut = article.textAt(".canceledsoldout")?.contains(SOLD_OUT_TEXT, ignoreCase = true) == true || cleanedTitle.soldOut,
            status = parseHuxleysStatus(article),
            artists = huxleysArtists(title, subtitle, eventType, genres, tourTitle = subtitle),
            promoters = parsePromoters(document, article)
        )
    }

    /**
     * The `Datum: Mi. 10.03.2027` line, checked against its weekday. Read only when the permalink is a
     * bare post id (`/event/9740`, #3313): the overview's `.date` cell has no year, so this line is
     * then the only date. A dated slug's ISO prefix always wins.
     */
    private fun parseLabelledDate(details: String): LocalDate? {
        val match = DATE_LINE.find(details) ?: return null
        val (weekday, date) = match.destructured
        return parseGermanDate(date)?.let { dateCheckedAgainstWeekday(it, parseGermanWeekdayAbbreviation(weekday), match.value) }
    }

    /**
     * The promoter as the hero credits it — `Konzertbüro Schoneberg presents`, minus the verb —
     * else the `promoters-*` taxonomy slug. The hero sits above the article, so read off the document.
     */
    private fun parsePromoters(
        document: Document,
        article: Element
    ): List<String> =
        document
            .textAt(".promoter")
            .let(::promoterFromCredit)
            ?.let { listOf(it) }
            ?: parseTaxonomy(article, PROMOTER_CLASS_PREFIX)

    /**
     * The presale/box-office price, when stated at all. Most shows sell through Eventim and print
     * none — one of eleven sampled pages did — as a labelled line in the `Details` box ("VVK: 28 €
     * (zzgl. Gebühr)"). The whole line is the note whenever it carries a booking-fee qualifier,
     * which the bare amount cannot express.
     */
    private fun parsePrices(article: Element): Triple<BigDecimal?, BigDecimal?, String?> {
        val (line, prices) =
            article
                .select(".event-info > p")
                .map { it.text().trim() }
                .map { it to parseLabelledPrices(it) }
                .firstOrNull { (_, prices) -> prices.presale != null || prices.boxOffice != null } ?: return Triple(null, null, null)
        return Triple(prices.presale, prices.boxOffice, line.takeIf { FEE_NOTE.containsMatchIn(it) })
    }

    /**
     * The act's name from `og:title` with the site suffix stripped — the page renders no heading.
     * Only when this page stands alone; a successful merge keeps the overview's cleaner `.eventname`.
     */
    private fun parseTitle(document: Document): CleanedTitle? {
        val raw =
            document.attrAt("meta[property=og:title]", "content")
                ?: document.title().takeIf { it.isNotBlank() }
                ?: return null
        return raw
            .substringBeforeLast(SITE_TITLE_SUFFIX)
            .blankToNull()
            ?.let(::cleanEventTitle)
    }

    /**
     * A WordPress taxonomy off the `article` class list, de-slugified (`event-tags-indietronica` →
     * `Indietronica`, `promoters-trinity-music` → `Trinity Music`). The theme emits every term as a
     * class, so no extra request. Title-cased word by word, the display form the pipeline's name
     * and genre normalizers expect.
     */
    private fun parseTaxonomy(
        article: Element,
        prefix: String
    ): List<String> =
        article
            .classNames()
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix) }
            .filter { it.isNotBlank() }
            .map { term -> term.split('-').filter { it.isNotBlank() }.joinToString(" ") { word -> word.replaceFirstChar(Char::uppercaseChar) } }

    private companion object {
        /** The `article` class prefix carrying the venue's music-genre taxonomy. */
        const val GENRE_CLASS_PREFIX = "event-tags-"

        /** The genre tag of a club night with no act in its title, such as event 11982: it types the night a party. */
        const val PARTY_TAG = "Party"

        /**
         * The `article` class prefix carrying the booking agency. The sibling `presenters-*` taxonomy
         * (media partners such as `laut-de`, `radio-eins`) is deliberately **not** read: de-slugifying
         * a domain-shaped term mangles it (`laut-de` → "Laut De"), and the agency is what a user recognises.
         */
        const val PROMOTER_CLASS_PREFIX = "promoters-"

        /** The suffix WordPress appends to every document title. */
        const val SITE_TITLE_SUFFIX = " - Huxleys Neue Welt"

        /** The sold-out badge text. */
        const val SOLD_OUT_TEXT = "ausverkauft"

        /** The labelled date line, its weekday abbreviation optional: `Datum: Mi. 10.03.2027`. */
        val DATE_LINE = Regex("""Datum:\s*(?:(\p{L}{2})\.?\s+)?(\d{1,2}\.\d{1,2}\.\d{4})""", RegexOption.IGNORE_CASE)

        /** A booking-fee qualifier, which makes the raw line worth keeping as a note. */
        val FEE_NOTE = Regex("""zzgl|geb(?:ü|ue)hr""", RegexOption.IGNORE_CASE)
    }
}

/** The genre tag of a live podcast or talk tour, such as event 14046: it types the night a show. */
private const val HUXLEYS_PODCAST_TAG = "Podcast"

/**
 * The event type the line-up is built for. A podcast tour's title is its host, so it keeps the concert billing; the show
 * rules bill no bare name.
 */
internal fun huxleysBillingType(
    eventType: String?,
    genres: List<String>
): String? = if (HUXLEYS_PODCAST_TAG in genres) EventType.CONCERT.name else eventType

/**
 * A tour name that credits a company's staging of a work, `DAS VPT INTERPRETIERT:` (#6680). The title is then the work,
 * and the company is not minted from the tour name: `VPT` is an abbreviation of an artist stored in full.
 */
private val INTERPRETATION_CREDIT = Regex("""^(?:das|die|der)?\s*(.+?)\s+interpretiert:?$""", RegexOption.IGNORE_CASE)

/** Whether the [tourTitle] is an [INTERPRETATION_CREDIT], which types the night a show with no act. */
internal fun isInterpretationCredit(tourTitle: String?): Boolean = tourTitle?.trim()?.let(INTERPRETATION_CREDIT::matches) == true

/** The line-up for the [eventType] and [genres]: none under an interpretation credit, since the title is a work. */
internal fun huxleysArtists(
    title: String,
    lineupSubtitle: String?,
    eventType: String?,
    genres: List<String>,
    tourTitle: String?
): List<ScrapedArtist> =
    if (isInterpretationCredit(tourTitle)) emptyList() else buildArtistsForEventType(title, lineupSubtitle, huxleysBillingType(eventType, genres))
