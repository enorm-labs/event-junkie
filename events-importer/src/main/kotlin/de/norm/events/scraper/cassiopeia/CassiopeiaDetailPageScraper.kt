package de.norm.events.scraper.cassiopeia

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.PRESENTED_BY_WORDS
import de.norm.events.scraper.SUPPORT_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.extractEventSlug
import de.norm.events.scraper.hasVisibleWebflowFlag
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.imgSrcAt
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.mapEventType
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for Cassiopeia event detail pages, the primary data source: the description,
 * the ticket URL and clean `<img>` posters where the listing renders CSS `background-image`.
 * [CassiopeiaOverviewPageScraper] is the fallback, [CassiopeiaWebsiteImporter] merges. Parsing
 * is scoped to `.modul-section.events`, which holds every field, keeping chrome out of the
 * tree. The Webflow template gives the genre no class of its own: it is the sibling after the
 * `.subheading.invert.gap` category, the one positional read and why the category selector must
 * stay exact. Artists for concerts only: where the category is "Konzert" the title is the
 * headliner, a festival's acts are `**Name** —` heads after a `Line-up:` paragraph, and support
 * acts are description paragraphs prefixed `"Support: "`; a party's title is an event name.
 *
 * The description stays plain on purpose (#6023): its bold is layout, each act's name set above its bio (`**Kontravoid**`).
 *
 * @see CassiopeiaOverviewPageScraper for the listing and the fallback fields.
 * @see CassiopeiaWebsiteImporter for the HTTP fetch orchestrator and the merge.
 */
class CassiopeiaDetailPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses a detail page, scoped to `.modul-section.events`; `null` if the container or a title
     * is missing. Only the fields this page yields are set; the importer merges the rest. The
     * `sourceId` is derived from the [sourceUrl] path
     * (`https://cassiopeia-berlin.de/event/some-slug` to `cassiopeia:some-slug`), as the overview
     * does.
     *
     * @param sourceUrl the event's URL, [ScrapedEvent.sourceUrl] and the [ScrapedEvent.sourceId]
     * source.
     * @return the parsed event, or `null` on an unexpected page structure.
     */
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        // Scope to the event content container; navigation, footer and scripts are outside it.
        val content = document.selectFirst(CONTENT_CONTAINER)
        if (content == null) {
            logger.warn { "Detail page has no '$CONTENT_CONTAINER' container, skipping" }
            return null
        }

        val title = content.textAt("h1.event-date.dark.event")
        if (title == null) {
            logger.warn { "Detail page has no title, skipping" }
            return null
        }

        val eventSlug = extractEventSlug(sourceUrl, prefix = EVENT_PATH_PREFIX)
        val hasFlags = content.selectFirst(".flag-wrapper") != null
        val eventType = cassiopeiaEventType(content.textAt(".subheading.invert.gap"), title)
        val genreSlot = parseGenre(content)
        val eventDate =
            parseEventDate(content) ?: run {
                logger.warn { "Detail page has no parseable date, skipping" }
                return null
            }

        return ScrapedEvent(
            title = title,
            eventDate = eventDate,
            doorsTime = parseTimeByLabel(content, DOORS_LABEL),
            startTime = parseTimeByLabel(content, START_LABEL),
            eventType = eventType,
            genre = cassiopeiaGenre(genreSlot, title),
            promoters = (listOfNotNull(presenterInCredit(genreSlot)) + parseBodyPresenters(content)).distinct(),
            imageUrl = content.imgSrcAt("img.eventpage-image"),
            sourceUrl = sourceUrl,
            sourceId = "${EventSource.CASSIOPEIA.sourceIdPrefix}$eventSlug",
            soldOut = hasFlags && content.hasVisibleWebflowFlag(FLAG_SELECTOR, "Sold-Out"),
            status =
                when {
                    hasFlags && content.hasVisibleWebflowFlag(FLAG_SELECTOR, "Cancelled") -> "CANCELLED"
                    else -> "SCHEDULED"
                },
            description = parseDescription(content),
            ticketUrl = parseTicketUrl(content),
            artists = parseArtists(title, eventType, content)
        )
    }

    /**
     * The date from the date wrapper: the desktop layout reads as `"16 . 05 . 2026"`, spaces
     * stripped to `"16.05.2026"` for [parseGermanDate][de.norm.events.scraper.parseGermanDate].
     * Time wrappers (`"Einlass 19:00"`) fail the format and return `null`, so they are skipped.
     */
    private fun parseEventDate(content: Element): LocalDate? =
        content.select(".date-wrapper").firstNotNullOfOrNull { wrapper ->
            parseGermanDate(wrapper.text().replace(" ", ""))
        }

    /**
     * A time by its label inside a `.date-wrapper`, which reads as `"Einlass 19:00"` or `"Beginn
     * 20:00"`; the remainder after [label] is parsed.
     */
    private fun parseTimeByLabel(
        content: Element,
        label: String
    ): LocalTime? =
        content.select(".date-wrapper").firstNotNullOfOrNull { wrapper ->
            val text = wrapper.text().trim()
            if (!text.startsWith(label, ignoreCase = true)) return@firstNotNullOfOrNull null
            val timeText = text.removePrefix(label).trim()
            parseTime(timeText)
        }

    /**
     * The genre from the sibling after the category:
     * ```html
     * <div class="subheading invert gap">Konzert</div>
     * <div class="subheading invert event-mobile line-clamp">Noise</div>
     * ```
     */
    private fun parseGenre(content: Element): String? {
        val categoryEl = content.selectFirst(".subheading.invert.gap") ?: return null
        return categoryEl
            .nextElementSibling()
            ?.text()
            ?.blankToNull()
    }

    /**
     * The description: the `.paragraph.events` divs inside `.paragraph-wrapper`, one paragraph each, so a blank line
     * separates them (events 17781, 17782).
     */
    private fun parseDescription(content: Element): String? {
        val paragraphs =
            content
                .select(".paragraph-wrapper .paragraph.events")
                .map { it.text().trim() }
                .filter { it.isNotBlank() }
        return paragraphs.joinToString("\n\n").takeIf { it.isNotBlank() }
    }

    /**
     * The promoters a description line credits: `Präsentiert von Trinity Music`, `Veranstalter:
     * Landstreicher Konzerte`, or a list such as `präsentiert von: Kidnap Music, Audiolith Booking &
     * ROSA e.V.` (#3166). Only a line the credit opens counts, because a mid-sentence "presents" is
     * usually the act presenting its record. A block keeps its line breaks, since the credit often
     * follows a blank line inside the last block (#3286). The venue's own name is not a promoter.
     */
    private fun parseBodyPresenters(content: Element): List<String> =
        content
            .select(".paragraph-wrapper .paragraph.events")
            .flatMap { it.wholeText().lines() }
            .mapNotNull { line ->
                presenterInCredit(line) ?: ORGANISER_CREDIT.find(line)?.groupValues?.get(1) ?: PRESENTS_LINE.matchEntire(line.trim())?.groupValues?.get(1)
            }.flatMap { it.split(CO_PRESENTER_SEPARATOR) }
            .map { it.trim() }
            .filter { it.isNotBlank() && !VENUE_NAME.matches(it) }

    /**
     * The ticket URL, by reliability: an `a.faq-link-wrapper` containing "Tickets", the Webflow
     * template's semantic pattern; any link to Cassiopeia's Stager domain; the original
     * `a.faq-link-wrapper.margin-bottom` selector. Layered so a renamed layout class
     * (`margin-bottom`) does not break it.
     */
    private fun parseTicketUrl(content: Element): String? {
        // Primary: semantic match — link with "Tickets" text inside `.faq-link-wrapper`
        val byText =
            content
                .select("a.faq-link-wrapper")
                .firstOrNull { link -> link.text().contains("Tickets", ignoreCase = true) }
                ?.attr("href")
                ?.takeIf { it.isNotBlank() && it.startsWith("http") }

        // Fallback: any link to the known ticket shop domain (stager.co)
        val byDomain = content.hrefAt("a[href*=stager.co]")

        // Last resort: original positional selector for backwards compatibility
        val byPosition = content.hrefAt("a.faq-link-wrapper.margin-bottom")

        return byText ?: byDomain ?: byPosition
    }

    /**
     * Artists from a concert's title and description. For a `CONCERT` the [title] is the headliner,
     * co-bills split, added unconditionally; event-name titles ("Grey City Fest Opener") and
     * placeholders are filtered by [isNonArtistName]. Support acts are paragraphs prefixed
     * "Support: " (`"Support: Aska"`) or "+ " (`"+ Dani Lia"`), after the headliner, and split by [splitSupportActs] (`"Support: deshielo +
     * la haine"` is two acts, #2623). A festival title names no act, so its bands come from
     * [lineupHeadliners] (#3102), or from a `Mit dabei: A, B und C.` sentence. Non-concert events extract nothing, which also keeps a party's
     * `+ free Kicker…` line out.
     */
    private fun parseArtists(
        title: String,
        eventType: String?,
        content: Element
    ): List<ScrapedArtist> {
        // Only concert events use the "title = headliner" naming convention.
        if (eventType != "CONCERT") return emptyList()

        val supportActs =
            content
                .select(".paragraph-wrapper .paragraph.events")
                .mapNotNull { SUPPORT_LINE.matchEntire(it.text().trim())?.groupValues?.get(1) }
                .flatMap { splitSupportActs(it) }
                .filter { !isNonArtistName(it) }
                .map { ScrapedArtist(name = it, role = ArtistRole.SUPPORT) }

        val named =
            content
                .select(".paragraph-wrapper .paragraph.events")
                .mapNotNull { NAMED_ACTS.find(it.text().trim())?.groupValues?.get(1) }
                .flatMap { splitSupportActs(it) }
                .filter { !isNonArtistName(it) }
                .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }

        return (headlinersFromTitle(title) + lineupHeadliners(content) + named).distinctBy { it.name.lowercase() } + supportActs
    }

    /**
     * The acts a `Line-up:` paragraph introduces: each `**Sonic Death** — cult garage-punk…` head
     * in the paragraphs after it, its description dropped. One paragraph can hold several heads
     * apart by blank lines, which [Element.text] folds into spaces; the head pattern does not need
     * them. The asterisks are literal text, and only a bold head counts, so prose mints no act.
     */
    private fun lineupHeadliners(content: Element): List<ScrapedArtist> =
        content
            .select(".paragraph-wrapper .paragraph.events")
            .map { it.text().trim() }
            .dropWhile { !LINEUP_LABEL.matches(it) }
            .drop(1)
            .flatMap { paragraph -> LINEUP_HEAD.findAll(paragraph).map { it.groupValues[1].trim() } }
            .filter { it.isNotBlank() && !isNonArtistName(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }

    companion object {
        /** CSS selector for the main event content container on the detail page. */
        private const val CONTENT_CONTAINER = ".modul-section.events"

        /** Path prefix a detail-page URL puts before the slug — singular, unlike the shared default. */
        private const val EVENT_PATH_PREFIX = "/event/"

        /** CSS selector for sold-out / cancelled flag elements (Webflow conditional visibility). */
        private const val FLAG_SELECTOR = ".flag-wrapper .event-detail.sold-out"

        /** German label for doors/entry time. */
        private const val DOORS_LABEL = "Einlass"

        /** German label for show start time. */
        private const val START_LABEL = "Beginn"

        /** A description paragraph naming a support act: `Support: Aska`, `+ Dani Lia`. */
        private val SUPPORT_LINE = Regex("""(?:(?:$SUPPORT_LABELS):|\+)\s+(.+)""", RegexOption.IGNORE_CASE)

        /** What a credit list joins its promoters with: `Kidnap Music, Audiolith Booking & ROSA e.V.`. */
        private val CO_PRESENTER_SEPARATOR = Regex("""\s*[,&]\s*""")

        /** The organiser label Cassiopeia writes before a credit, `Veranstalter: Trinity Music`; the colon is required. */
        private val ORGANISER_CREDIT = Regex("""^\s*Veranstalter\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

        /** A line that is only a credit, `aufnahme + wiedergabe presents:` (event 17781); the act follows on the next line. */
        private val PRESENTS_LINE = Regex("""(.+?)\s+(?:presents|präsentiert)\s*:""", RegexOption.IGNORE_CASE)

        /** The venue's own name in a credit list, `Veranstalter: cassiopeia & King Kong Kicks`. */
        private val VENUE_NAME = Regex("""cassiopeia(?:\s+berlin)?""", RegexOption.IGNORE_CASE)

        /** The paragraph that opens a festival's act list: `Line-up:`, `Lineup`, `LINE UP:`. */
        private val LINEUP_LABEL = Regex("""$LINE_UP_WORD:?""", RegexOption.IGNORE_CASE)

        /**
         * The acts of a `Mit dabei: Abandon the Past, Defkon-1 und Salty Nacho.` sentence, up to its full stop. A stop
         * inside a name such as `C.O.F.F.I.N.` is followed by no space and a capital, so it does not end the list.
         */
        private val NAMED_ACTS = Regex("""^[Mm]it dabei:\s*(.+?)(?:\.\s+\p{Lu}|\.?$)""")

        /** An act's head in that list, `**Shaemless** — a Dutch trio…`: a bold name, then a dash. */
        private val LINEUP_HEAD = Regex("""(?:^|\s)\*\*([^*]+)\*\*\s*[—–-]\s""")
    }
}

/**
 * The promoter a text credits when the credit opens it, or `null` otherwise. The venue writes one
 * in a description paragraph and sometimes in the genre slot ("presented by ATOK Berlin", #1951).
 * Both pages' genre slots pass through here, so the listing cannot put the credit back in the merge.
 */
internal fun presenterInCredit(text: String?): String? =
    text
        ?.let { PRESENTER_CREDIT.find(it)?.groupValues?.get(1) }
        ?.blankToNull()

/**
 * The genre a slot holds as written, or `null` when it holds a promoter credit or nothing
 * [normalizeGenre] would tag. The venue sometimes writes a festival's name there ("Crunch Fest
 * Berlin", #3102). The test is the tag gate, not the known vocabulary, because that vocabulary
 * lacks styles the venue writes alone ("Hardcore", "Noise"). A Fandom Night's slot names the stars it plays ("Lady Gaga,
 * Pitbull & Ariana Grande", event 15908), so its title drops the slot. Both pages' genre slots pass through here, so the merge
 * cannot refill the slot.
 */
internal fun cassiopeiaGenre(
    slot: String?,
    title: String
): String? = slot?.takeIf { !FANDOM_NIGHT.containsMatchIn(title) && presenterInCredit(it) == null && normalizeGenre(it).isNotEmpty() }

private val FANDOM_NIGHT = Regex("""^\s*Fandom\s+Night\b""", RegexOption.IGNORE_CASE)

/**
 * The type a [category] maps to, with the catch-all `Sonstiges` (OTHER) reclassified by the
 * title: the venue files its Kneipenquiz nights there and names the format only in the title
 * (#2791). A cue-less title stays OTHER, and an unmapped category stays `null`, as Astra's
 * "Other" kind does in [refineConcertVenueType][de.norm.events.scraper.refineConcertVenueType].
 */
internal fun cassiopeiaEventType(
    category: String?,
    title: String
): String? = mapEventType(category)?.let { if (it == EventType.OTHER.name) inferUnmarkedTitleType(title) else it }

private val PRESENTER_CREDIT = Regex("""^\s*(?:$PRESENTED_BY_WORDS)\s*:?\s+(.+)$""", RegexOption.IGNORE_CASE)
