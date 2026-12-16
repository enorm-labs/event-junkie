package de.norm.events.scraper.frannz

import de.norm.events.common.BERLIN
import de.norm.events.common.DescriptionMarkup
import de.norm.events.common.stripMarkup
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.isBoxOfficeLabel
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanDayMonth
import de.norm.events.scraper.parseGermanWeekday
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.refineConcertVenueType
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.selectWithSelf
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate

/**
 * Pure HTML parser for Frannz Club Berlin's WordPress homepage event listing.
 *
 * Every upcoming event renders server-side on the homepage inside `<article class="events">`
 * blocks with a semantic `event-*` class vocabulary, and a hidden `.entry-content` per article
 * carrying the poster, a structured price breakdown, an optional ticket link and the description.
 *
 * - **No year in the rendered date** — day number plus full German month name (`11` + `Juli`).
 * The year is the nearest future occurrence, as in
 * [de.norm.events.scraper.privatclub.PrivatclubOverviewPageScraper].
 * - **No structured status markers.** The *description* is deliberately not read for one:
 * "ausverkauft" turns up in ordinary prose ("ihrer restlos *ausverkauften* Tour"), a false
 * positive. The **title** is different — the venue appends the note tersely ("MAD TSAI -verlegt
 * ins Gretchen-", "Haken -ausverkauft-"), so the status is read from the raw title and the sold-out marker
 * comes from [cleanEventTitle], before it strips that note, the way Metropol reads its `"Verlegt ins
 * <venue> –"` prefix. A show that moved *out* is stored `RELOCATED` rather than `SCHEDULED` at a
 * venue it will not play.
 *
 * A closure notice ("Frannz Biergarten bleibt heute geschlossen!") is published as an article too,
 * and is skipped by its title ([CLOSURE_NOTICE], #3669). So is a dance class ([PARTICIPATION_FORMAT],
 * EVENT_SCOPE.md §3.2): Swing Patrol's weekly class. The swing night that follows it is its own
 * article and stays, and so does the SingAlong night, a show sung along like karaoke (#1902).
 *
 * The stable identity is the WordPress post id (`<article id="post-9874">`), used for the
 * `sourceId` and a `#post-<id>` deep-link `sourceUrl` back into the listing.
 *
 * The CMS prints Markdown as text (`**DJ Pasi**`): the description keeps a pair that reads back cleanly ([markedDescriptionLine]), readers take the plain line.
 *
 * @see FRANNZ_LIMITATIONS for what the venue does not publish.
 * @see FrannzWebsiteImporter for the HTTP fetch orchestrator.
 */
@Suppress("TooManyFunctions")
class FrannzOverviewPageScraper(
    /** Clock for year-rollover date inference; override in tests. */
    private val clock: Clock = Clock.system(BERLIN),
    /** Off, the description is the plain text, as before #6074: the gate test compares the two. */
    private val keepMarkup: Boolean = true
) {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events from the Frannz homepage: each `<article class="events">` carrying an
     * event.
     *
     * **Selected on structure, not on the `highlight` class** (#1797). The venue reuses that class
     * for two things: the carousel teaser, which renders a date and a name and nothing else, and
     * the full article of a night it is promoting. Excluding the class dropped ten upcoming nights,
     * four of them touring concerts. A teaser carries neither `h2.event-title` nor `.event-day`,
     * and every real article carries both, so the two shapes separate on what they hold.
     *
     * @param baseUrl the URL the document was fetched from, for resolving relative links.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val articles = document.select("article.events:has(h2.event-title):has(.event-day)")
        return articles.parseListing(logger, "Frannz event article") { article ->
            parseArticle(article, baseUrl)
        }
    }

    /**
     * Parses one `<article class="events">` into a [ScrapedEvent], or `null` when title or a
     * parseable date cannot be resolved, so malformed articles never reach persistence.
     */
    private fun parseArticle(
        article: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val rawTitle = article.textAt("h2.event-title")
        if (rawTitle.isNullOrBlank()) {
            logger.warn { "Frannz event article has no title, skipping" }
            return null
        }
        if (CLOSURE_NOTICE.containsMatchIn(rawTitle)) {
            logger.debug { "Frannz article '$rawTitle' is a closure notice, skipping" }
            return null
        }
        if (PARTICIPATION_FORMAT.containsMatchIn(rawTitle)) {
            logger.debug { "Frannz article '$rawTitle' is a participation format, skipping" }
            return null
        }
        // Read the status off the *raw* title first — cleanEventTitle strips the very note it comes
        // from ("… -verlegt ins Gretchen-", "… Nachholtermin vom …").
        val status = parseEventStatus(rawTitle)
        val statusNote = rawTitle
        // Strip a trailing "Nachholtermin vom …" reschedule note the venue appends to moved shows.
        val cleanedTitle = cleanEventTitle(rawTitle)
        val title = cleanedTitle.text

        val eventDate = parseEventDate(article)
        if (eventDate == null) {
            logger.warn { "Could not parse date for Frannz event '$title', skipping" }
            return null
        }

        // WordPress post id (e.g. "post-9874") is the stable per-event identity.
        val postId = article.id().removePrefix("post-").takeIf { it.isNotBlank() }
        if (postId == null) {
            logger.warn { "Frannz event '$title' has no post id, skipping" }
            return null
        }

        val subtitle = article.textAt("h4.event-utitle")?.let { stripMarkdownEmphasis(it).trim() }?.takeIf { it.isNotBlank() }
        val eventType = refineConcertVenueType(parseEventType(article), title)

        val doorsTime = parseTime(article.textAt("ul.event-times li.event-entrance .value"))
        val startTime = parseTime(article.textAt("ul.event-times li.event-start .value"))

        val (pricePresale, priceBoxOffice) = parsePrices(article)
        val lines = descriptionLines(article)
        val texts = lines.map { it.text }

        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            description = parseDescription(lines),
            eventType = eventType,
            eventDate = eventDate,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl = article.imgSrcAt(".sidebar-element-wrap.image img"),
            // No per-event pages; deep-link into the listing via the post-id anchor.
            sourceUrl = resolveUrl(baseUrl, "#post-$postId"),
            sourceId = "${EventSource.FRANNZ.sourceIdPrefix}$postId",
            ticketUrl = parseTicketUrl(article, lines),
            pricePresale = pricePresale,
            priceBoxOffice = priceBoxOffice,
            status = status,
            statusNote = statusNote,
            soldOut = cleanedTitle.soldOut,
            artists = parseArtists(article, title, subtitle, eventType, texts),
            promoters = parsePromoters(article.textAt("h4.event-otitle"))
        )
    }

    /**
     * The line-up. A party bills the DJs its subtitle names ([frannzPartyDjs], #5299), which the
     * shared reading never does. The subtitle is read line by line, because the venue puts each
     * floor on its own line. A subtitle that bills nobody leaves the DJs to the description ([frannzDescriptionDjs]).
     */
    private fun parseArtists(
        article: Element,
        title: String,
        subtitle: String?,
        eventType: String?,
        descriptionLines: List<String>
    ): List<ScrapedArtist> {
        if (eventType != EventType.PARTY.name) return buildArtistsForEventType(title, subtitle, eventType)
        val lines =
            article
                .selectFirst("h4.event-utitle")
                ?.wholeText()
                ?.lines()
                .orEmpty()
        return frannzPartyDjs(lines.map { stripMarkdownEmphasis(it) }).ifEmpty { frannzDescriptionDjs(descriptionLines) }
    }

    /**
     * The event date from `.event-day` (day number) and `.event-month` (full German month name).
     * No year is rendered, and the listing runs more than a year ahead, so the date is the first
     * occurrence from today whose weekday matches `.event-dayname` (#1988). Without a weekday, or
     * when none matches, it is the next occurrence.
     */
    private fun parseEventDate(article: Element): LocalDate? {
        val day = article.textAt(".event-day") ?: return null
        val month = article.textAt(".event-month") ?: return null

        val monthDay = parseGermanDayMonth(day, month) ?: return null

        val today = LocalDate.now(clock)
        val upcoming = (0..YEARS_AHEAD).map { monthDay.atYear(today.year + it) }.filterNot { it.isBefore(today) }
        val weekday = parseGermanWeekday(article.textAt(".event-dayname"))
        return upcoming.firstOrNull { it.dayOfWeek == weekday } ?: upcoming.first()
    }

    /**
     * The event type from the article's `event_typ-<token>` taxonomy class — a controlled
     * WordPress taxonomy, more stable than the `.event-typ` label text. `event_typ-highlight` is a
     * carousel flag, not a type, and ignored. Frannz tokens (`ballroomparty`, `kinotv`) are
     * synonyms; `konzert` / `party` resolve via the base table. Unrecognized or absent yields
     * `null`; the caller falls back to title inference ([refineConcertVenueType]).
     */
    private fun parseEventType(article: Element): String? {
        val token =
            article
                .classNames()
                .firstOrNull { it.startsWith(EVENT_TYP_PREFIX) && it != HIGHLIGHT_CLASS }
                ?.removePrefix(EVENT_TYP_PREFIX)
        return mapEventType(token, FRANNZ_TYPE_SYNONYMS)
    }

    /**
     * Presale and box-office prices from the structured `li.event-vvk` items. Each pairs a
     * `.value` ("10,00 €") with a `.key` label; a box-office label ([isBoxOfficeLabel]) is box office,
     * everything else (Vorverkauf / "VVK …") presale. First value per category wins.
     *
     * **Most articles carry no such item, and that is the source rather than this parser.** Over a
     * 30-day window, 5 of 29 nights state a figure and all 5 are read; the other 24 name the ticket
     * seller instead. [FRANNZ_LIMITATIONS] declares it (#1781).
     */
    private fun parsePrices(article: Element): Pair<BigDecimal?, BigDecimal?> {
        var presale: BigDecimal? = null
        var boxOffice: BigDecimal? = null

        for (item in article.select("ul.event-info li.event-vvk")) {
            val value = parsePriceValue(item.textAt(".value")) ?: continue
            if (isBoxOfficeLabel(item.textAt(".key"))) {
                boxOffice = boxOffice ?: value
            } else {
                presale = presale ?: value
            }
        }

        return presale to boxOffice
    }

    /**
     * The ticket link. First the first `http(s)` anchor in a seller line, whatever the seller:
     * Eventim, Greyzone, Loft, dice.fm, the Schöne Party's own shop and more (#3281). Then the
     * venue's own shop, then an Eventim anchor anywhere in the body, which also catches a seller
     * written on the line after the promo line. Last, a line that only spells `eventim.de` points
     * to Eventim's front page (#1496). Another bare host stays `null`: its front page is not the
     * event's page.
     */
    private fun parseTicketUrl(
        article: Element,
        lines: List<DescriptionLine>
    ): String? {
        val promoLines = lines.filter { TICKET_PROMO_LINE.containsMatchIn(it.text) }
        return lines
            .filter { TICKET_PROMO_LINE.containsMatchIn(it.text) || TICKET_LABEL_LINE.containsMatchIn(it.text) }
            .firstNotNullOfOrNull { line -> line.hrefs.firstOrNull { HTTP_URL.containsMatchIn(it) } }
            ?: article.hrefAt(".entry-content-wrap a[href*=\"shop.copilot.events\"]")
            ?: article.hrefAt(".entry-content-wrap a[href*=\"eventim\"]")
            ?: promoLines.firstOrNull { it.text.contains(EVENTIM_HOST, ignoreCase = true) }?.let { EVENTIM_URL }
    }

    /**
     * One `<br>`-delimited body line: its cleaned plain text, the same with the venue's emphasis, the raw `href`s of its anchors,
     * and whether a blank line comes before it, which opens a paragraph.
     */
    private data class DescriptionLine(
        val text: String,
        val marked: String,
        val hrefs: List<String>,
        val opensParagraph: Boolean = false
    )

    /**
     * The cleaned `<br>`-delimited lines of the hidden `.entry-content` body. The element mixes the
     * `.sidebar` (image + info/price facts) with the blurb as `<br>`-separated sibling text nodes;
     * the sidebar subtree is skipped, each line [cleaned][cleanDescriptionLine], blank or
     * bullet-only residue dropped. A line keeps its anchors, so [parseTicketUrl] reads the seller
     * link of a seller line and of no other line.
     */
    private fun descriptionLines(article: Element): List<DescriptionLine> {
        val content = article.selectFirst(".entry-content-wrap > .content") ?: return emptyList()

        val lines = mutableListOf<Pair<String, List<String>>>()
        val current = StringBuilder()
        val hrefs = mutableListOf<String>()
        for (node in content.childNodes()) {
            when {
                // facts live in the sidebar, not the blurb
                node is Element && node.hasClass("sidebar") -> {
                    continue
                }

                node is Element && node.tagName().equals("br", ignoreCase = true) -> {
                    lines.add(current.toString() to hrefs.toList())
                    current.clear()
                    hrefs.clear()
                }

                node is Element -> {
                    current.append(node.text())
                    node.selectWithSelf("a[href]").mapTo(hrefs) { it.attr("href").trim() }
                }

                node is TextNode -> {
                    current.append(node.text())
                }
            }
        }
        lines.add(current.toString() to hrefs.toList())

        var blankBefore = false
        return lines.mapNotNull { (raw, lineHrefs) ->
            val plain = cleanDescriptionLine(raw)
            if (plain.isBlank() || BULLET_ONLY.matches(plain)) {
                blankBefore = true
                return@mapNotNull null
            }
            DescriptionLine(plain, markedDescriptionLine(raw, plain), lineHrefs, opensParagraph = blankBefore).also { blankBefore = false }
        }
    }

    /**
     * The description: the [lines][descriptionLines] minus the "Tickets im VVK gibt es bei …"
     * promo line — a markdown-link artifact rendered raw, read for the ticket link by
     * [parseTicketUrl] before it goes. A blank line in the body stays a paragraph break (event 17145).
     * `null` when no prose remains.
     */
    private fun parseDescription(lines: List<DescriptionLine>): String? =
        lines
            .filterNot { TICKET_PROMO_LINE.containsMatchIn(it.text) }
            .mapIndexed { index, line ->
                val gap =
                    if (index == 0) {
                        ""
                    } else if (line.opensParagraph) {
                        "\n\n"
                    } else {
                        "\n"
                    }
                gap + if (keepMarkup) line.marked else line.text
            }.joinToString("")
            .takeIf { it.isNotBlank() }

    /**
     * [raw] cleaned like [plain], but a CMS emphasis pair that reads back cleanly stays, in the [DescriptionMarkup] form.
     * A pair counts on one line, at a word edge, around text with a letter or digit: `**DJ Pasi**`, `_Mind Yourself_`,
     * `**_…_**`. A run next to a URL or handle character stays text: the `_` of `@_h__c_`. The pairs become placeholders
     * that the stray-run strip does not see. When [stripMarkup] of the result is not [plain], the line stays [plain].
     */
    private fun markedDescriptionLine(
        raw: String,
        plain: String
    ): String {
        val bolded = CMS_BOLD.replace(raw) { span -> placeholderSpan(span, BOLD_MARK) }
        val marked =
            cleanDescriptionLine(CMS_ITALIC.replace(bolded) { span -> placeholderSpan(span, ITALIC_MARK) })
                .replace(BOLD_MARK.toString(), DescriptionMarkup.BOLD)
                .replace(ITALIC_MARK.toString(), DescriptionMarkup.ITALIC)
        return marked.takeIf { stripMarkup(it) == plain } ?: plain
    }

    /** [span] with its delimiters as [mark], or as it is when it holds no word or crosses a bold pair (`_a **b_ c**`). */
    private fun placeholderSpan(
        span: MatchResult,
        mark: Char
    ): String {
        val content = span.groupValues[1]
        val balanced = content.count { it == BOLD_MARK } % 2 == 0
        return if (balanced && content.any(Char::isLetterOrDigit)) "$mark$content$mark" else span.value
    }

    /**
     * Cleans one `<br>`-delimited line of the raw Markdown the copilot.events CMS emits. Frannz
     * renders it literally, so a line arrives as `-Tickets im VVK gibt es bei
     * [www.eventim.de](www.eventim.de) -`. Strips [emphasis][stripMarkdownEmphasis], a leading
     * heading marker and a leading/trailing list bullet, and unwraps inline `[label](url)` links to
     * their label (URL dropped), so `[www.eventim.de](www.eventim.de)` becomes `www.eventim.de`.
     * Callers still drop the "Tickets im VVK …" line and bullet residue.
     *
     * Emphasis goes first: the bullet strip otherwise takes one `*` of a leading `**_…_**` and
     * leaves `*_…_**` (#2328).
     *
     * A link list written as headings (`# Home : [dtroit.dk](…)`) keeps its lines without the
     * marker (#2367). The venue writes the same list in several other shapes, as `Band: …`, as a
     * `LINKS` header over bare hosts, so dropping only this one would leave the rest.
     */
    private fun cleanDescriptionLine(raw: String): String =
        stripMarkdownEmphasis(raw)
            .replaceFirst(LEADING_HEADING, "")
            .replaceFirst(LEADING_BULLET, "")
            .replace(TRAILING_BULLET, "")
            .replace(MARKDOWN_LINK) { it.groupValues[1] }
            .trim()

    /**
     * Removes the `*` / `_` runs that open or close Markdown emphasis (`**Germany Tour 2027**`,
     * `**_…_**`, `_Mind Yourself_`, `entsteht**.**`). A run between two letters or digits stays,
     * because there it is text: the gender star in `Hörer*innen`, the `_` in `utm_medium`. A run
     * with whitespace on both sides stays too; it opens nothing, and a lone line of them is a rule
     * the caller drops as residue.
     */
    private fun stripMarkdownEmphasis(text: String): String =
        EMPHASIS_RUN.replace(text) { run ->
            val before = text.getOrNull(run.range.first - 1)
            val after = text.getOrNull(run.range.last + 1)
            val intraword = before?.isLetterOrDigit() == true && after?.isLetterOrDigit() == true
            val detached = before.isBlankOrEdge() && after.isBlankOrEdge()
            if (intraword || detached) run.value else ""
        }

    private fun Char?.isBlankOrEdge(): Boolean = this == null || isWhitespace()

    /**
     * Promoter names from an `.event-otitle` presenter line: "<names> präsentiert:" / "<names>
     * präsentieren:" ("Loft & Flux FM präsentieren:"), split on comma / `&` / `/` / "und". An
     * over-title without a presenter marker ("Live im Frannz Biergarten:") is not a promoter and
     * yields an empty list.
     */
    private fun parsePromoters(otitle: String?): List<String> {
        val names = otitle?.let { PRESENTER_PATTERN.find(it)?.groupValues?.get(1) } ?: return emptyList()
        return names
            .split(PROMOTER_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    companion object {
        /** How many years past this one a year-less date may fall in; the listing reaches about 13 months. */
        private const val YEARS_AHEAD = 2

        /**
         * A title that closes the house: "… bleibt heute geschlossen!", "… bleiben zu". The verb ends
         * the title, so an act named "Wir bleiben zu Hause" or "Die Tür bleibt geschlossen – Live" stays.
         */
        private val CLOSURE_NOTICE =
            Regex("""\b(?:bleibt|bleiben)\b.*\b(?:geschlossen|zu)\W*$""", RegexOption.IGNORE_CASE)

        /** `Learn to Swing Dance mit Swing Patrol`, or a `Tanzkurs`. */
        private val PARTICIPATION_FORMAT = Regex("""^Learn to\b.*\bDance\b|\bTanzkurs""", RegexOption.IGNORE_CASE)

        private const val EVENT_TYP_PREFIX = "event_typ-"
        private const val HIGHLIGHT_CLASS = "event_typ-highlight"

        /**
         * A ticket-shop promo line, read for the seller and then dropped. The connector varies ("… gibt
         * es bei / unter / hier: <shop>"), so the match keys only on the stable opening — "Tickets"
         * followed by "im VVK" or "gibt es", or by "und Info…" and words up to "gibt es", as the
         * SingAlong nights write it ("Tickets und Informationen zu dem Event gibt es bei", #6369). In
         * English it is "on sale" or "available", then words up to "via" before any colon ("Tickets on
         * sale from 16.07 via DICE:", #6684). That keeps a genuine sentence mentioning tickets
         * ("Tickets **für den** … behalten ihre Gültigkeit, …"), whose second word is none of them.
         */
        private val TICKET_PROMO_LINE =
            Regex(
                """^Tickets\s+(?:im\s+VVK|(?:und\s+Info\w*\b[^.]*?\s+)?gibt\s+es|(?:on\s+sale|available)\b[^:]*?\bvia)\b""",
                RegexOption.IGNORE_CASE
            )

        /**
         * A labelled seller line, `Tickets: <shop>` or `Tickets online: <shop>`, read for its anchor.
         * It stays in the description: it often carries more, such as `(presale Starts on 15.04.)`.
         * `Tickets vor Ort: Abendkasse 16 €` has another label and is not one.
         */
        private val TICKET_LABEL_LINE = Regex("""^Tickets(?:\s+online)?\s*:""", RegexOption.IGNORE_CASE)

        /** The seller a promo line names when the venue does not sell the show itself. */
        private const val EVENTIM_HOST = "eventim.de"

        /** Where a promo line that only spells [EVENTIM_HOST] points: the seller's front page. */
        private const val EVENTIM_URL = "https://www.eventim.de/"

        /** An absolute web link. A bare `www.…` `href` would resolve against frannz.eu, so it does not count. */
        private val HTTP_URL = Regex("""^https?://""", RegexOption.IGNORE_CASE)

        /** A leading Markdown heading marker. Without the space it is text: `#1 on the iTunes …`. */
        private val LEADING_HEADING = Regex("""^\s*#{1,6}\s+""")

        /** A leading Markdown list-item bullet ("- ", "* ", "• ") to strip from a description line. */
        private val LEADING_BULLET = Regex("""^\s*[-–—*•]\s*""")

        /** A trailing detached bullet/dash (requires leading space, so hyphenated words are safe). */
        private val TRAILING_BULLET = Regex("""\s+[-–—*•]\s*$""")

        /** A description line that is only bullet/dash residue, or a `___` rule, after cleaning. */
        private val BULLET_ONLY = Regex("""^[-–—*•_\s]*$""")

        /** A run of Markdown emphasis delimiters; [stripMarkdownEmphasis] decides whether it is one. */
        private val EMPHASIS_RUN = Regex("""[*_]+""")

        /** Stand for a kept pair's delimiters until the stray runs are gone: private-use characters no venue text holds. */
        private const val BOLD_MARK = '\uE000'
        private const val ITALIC_MARK = '\uE001'

        /**
         * A `**…**` pair at a word edge, no space inside its delimiters. A letter, digit, star or URL character
         * (`@`, `/`, `=`, `#`, `&`, `?`, `%`, `~`, `+`) beside it makes it text.
         */
        private val CMS_BOLD =
            Regex("""(?<![\p{L}\p{N}*@/\\=#&?%~+])\*\*([^\s\u00a0*](?:[^\n]*?[^\s\u00a0*])??)\*\*(?![\p{L}\p{N}*@/\\=#&?%~+])""")

        /** A `_…_` pair, by the rule of [CMS_BOLD]. */
        private val CMS_ITALIC =
            Regex("""(?<![\p{L}\p{N}_@/\\=#&?%~+])_([^\s\u00a0_](?:[^\n]*?[^\s\u00a0_])??)_(?![\p{L}\p{N}_@/\\=#&?%~+])""")

        /** Inline Markdown link `[label](url)` — kept as its visible label, the URL dropped. */
        private val MARKDOWN_LINK = Regex("""\[([^\]]+)]\(([^)]*)\)""")

        /** Frannz-specific `event_typ-*` tokens not covered by the shared base synonym table. */
        private val FRANNZ_TYPE_SYNONYMS: Map<String, String> =
            mapOf(
                "ballroomparty" to EventType.PARTY.name,
                "kinotv" to EventType.OTHER.name
            )

        /** Captures the promoter names preceding a "präsentiert:" / "präsentieren:" marker. */
        private val PRESENTER_PATTERN =
            Regex("""(.+?)\s+präsentier(?:t|en)\s*:?\s*$""", RegexOption.IGNORE_CASE)

        /** Splits a multi-promoter presenter string on comma / `&` / `/` / "und". */
        private val PROMOTER_SEPARATOR = Regex("""\s*(?:,|&|/|\bund\b)\s*""", RegexOption.IGNORE_CASE)
    }
}
