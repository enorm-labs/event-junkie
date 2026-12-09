package de.norm.events.scraper.eschschloraque

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.PRESENTS_VERBS
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.attrAt
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.orderDoorsBeforeStart
import de.norm.events.scraper.paragraphText
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Pure HTML parser for Eschschloraque Rümschrümp's Drupal 7 home-page programme.
 *
 * The home page is the whole source: its front-page view renders every upcoming event as a
 * **full node** (`.node-veranstaltung`), not a teaser, so date, title, poster, billing line and
 * the complete prose arrive in one fetch. Each node's own page is byte-identical, so no detail
 * fetch. `/rss.xml` was rejected: the same teasers, ordered by *authoring* date, not event date.
 *
 * **The date comes from RDFa, not the German rendering.** Drupal's date field emits both
 * `content="2026-08-12T21:00:00+02:00"` and the human "Mittwoch, 12. August 2026 ab 21Uhr" in
 * one `span.date-display-single`; the attribute has a four-digit year and needs no German month
 * table, so it is the only date source and an event without it is skipped.
 *
 * Typing goes through [inferUnmarkedTitleType] first, so a *title* that names an unambiguous
 * format decides. A `<host> presents <act> - live!` title is one: it bills a live act, so the night
 * is a `CONCERT`. Then the billing and the prose decide (#2992): a `Live:` line makes a concert, and
 * a `Dj:` or "on the couch:" line, or prose that names a party or a dancefloor, makes a club night.
 * Without a billing line, a DJ's bio ([soloDj]) or a [titledDjs] shape bills the title's names.
 * "on the couch" is a DJ seat, and the venue calls those nights a "Partyreihe". Else `OTHER`.
 * Deliberately **not** [inferConcertVenueType][de.norm.events.scraper.inferConcertVenueType]: defaulting a bar's DJ
 * nights to `CONCERT` would also mint each event name ("Hot Tunes for Cool Cats") as a headliner. Free entry stated in
 * prose is flagged via [hasFreeEntryPhrase]; every other night keeps an unknown price rather than a guessed one.
 *
 * The description keeps its bold (#6023), an act in the prose (`mit **MissVergnügen**`); every reader takes the plain copy.
 *
 * @see ESCHSCHLORAQUE_LIMITATIONS for what the venue does not publish.
 * @see EschschloraqueWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.eschschloraque.de/">Eschschloraque Rümschrümp</a>
 */
class EschschloraqueOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses every event node on the home page, in page order (the view sorts by event date).
     *
     * @param baseUrl the URL the document was fetched from, for resolving each node's relative path.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val nodes =
            document.select(".node-veranstaltung").filterNot { node ->
                val closed = CLOSED.matches(node.textAt(".veranstaltung-title").orEmpty())
                (closed || billsOnlyOpeningHours(node.select(PROSE_PARAGRAPHS).text())).also { skipped ->
                    if (skipped && !closed) logger.info { "Skipping Eschschloraque node '${node.attr("about")}': opening hours only, out of scope" }
                }
            }
        return nodes.parseListing(logger, "Eschschloraque event node") { node ->
            parseNode(node, baseUrl)
        }
    }

    /** Parses one `.node-veranstaltung` into a [ScrapedEvent], or `null` without title, path or date. */
    private fun parseNode(
        node: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val rawTitle = node.textAt(".veranstaltung-title")
        if (rawTitle == null) {
            logger.warn { "Eschschloraque event node has no title, skipping" }
            return null
        }
        val cleanedTitle = cleanEventTitle(rawTitle)
        val title = cleanedTitle.text

        // Drupal stamps the node's path alias on the wrapper's RDFa `about` attribute. It is the
        // identity even for the first node, whose title the front-page view renders without a link,
        // so it is preferred over hunting for an anchor.
        val path = node.attr("about").takeIf { it.isNotBlank() }
        if (path == null) {
            logger.warn { "Eschschloraque event '$title' has no node path, skipping" }
            return null
        }

        val startDateTime = parseStartDateTime(node)
        if (startDateTime == null) {
            logger.warn { "Eschschloraque event '$title' has no parseable date, skipping" }
            return null
        }

        val billingParagraphs = findBillingParagraphs(node)
        val description = parseDescription(node, billingParagraphs)
        val plainDescription = stripMarkupOrNull(description)
        val (doorsTime, startTime) = resolveTimes(startDateTime.second, node.select(PROSE_PARAGRAPHS).text())
        val presentedActs = presentedLiveActs(title)
        val lineup = lineupOf(title, presentedActs, billingParagraphs, plainDescription, node)

        return ScrapedEvent(
            title = title,
            // The first billing line is the subtitle; a later one heads an act's own blurb.
            subtitle =
                billingParagraphs
                    .map { it.text() }
                    .firstOrNull { !isConnective(it) }
                    ?.blankToNull(),
            description = description,
            eventType =
                if (presentedActs.isEmpty()) {
                    typeOf(
                        title,
                        lineup,
                        billsDjs =
                            billingParagraphs.any { DJ_BILLING.containsMatchIn(it.text()) } || (billingParagraphs.isEmpty() && lineup.isNotEmpty()),
                        description = plainDescription
                    )
                } else {
                    EventType.CONCERT.name
                },
            eventDate = startDateTime.first,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl = node.attrAt(".field-type-image img", "src")?.takeIf { it.startsWith("http") },
            sourceUrl = resolveUrl(baseUrl, path),
            // URI.getPath() decodes the alias's percent escapes, so the id reads
            // "eschschloraque:20-jahre-missvergnügen-12082026" rather than "…missvergn%C3%BCgen…".
            sourceId = "${EventSource.ESCHSCHLORAQUE.sourceIdPrefix}${extractSlug(path)}",
            free = hasFreeEntryPhrase(plainDescription),
            soldOut = cleanedTitle.soldOut,
            artists = lineup
        )
    }

    /** The billed acts, else the acts that a night without a billing line names in its title and its prose. */
    private fun lineupOf(
        title: String,
        presentedActs: List<ScrapedArtist>,
        billingParagraphs: List<Element>,
        description: String?,
        node: Element
    ): List<ScrapedArtist> =
        (presentedActs + parseLineup(billingParagraphs).filterNot { repeatsNightName(it.name, title) })
            .distinctBy { it.name.lowercase() }
            .ifEmpty { soloDj(title, description) }
            .ifEmpty { namedInBio(title, node) }
            .ifEmpty { titledDjs(title, description) }

    /**
     * The doors and the start, from the one structured time and the prose (#318). The date field
     * carries one time; where a night has two, only the description says so — `Einlass: 19:00 /
     * Beginn: 19:30`, `Doors: / Starts:`, `DJs ab 21 Uhr, Showtime ab 22 Uhr`, `ab 21uhr SHOWTIME 22uhr`. **Prose fills, it
     * never overrides**: the structured time keeps its value, and a labelled pair that names it
     * decides which of the two it is, the other value filling the empty slot. A pair naming neither
     * leaves the structured time as the start and fills the doors only from before it. One time
     * alone stays the start, never a doors time.
     */
    private fun resolveTimes(
        structured: LocalTime,
        prose: String
    ): Pair<LocalTime?, LocalTime?> {
        val proseStart = labelledClock(prose, START_LABELS)
        // A bare `ab 21uhr` beside a labelled show start is the doors; alone it is the one time the venue announces.
        val proseDoors = labelledClock(prose, ESCHSCHLORAQUE_DOORS_LABELS) ?: proseStart?.let { proseTime(prose, BARE_AB) }
        return when {
            proseDoors == null && proseStart == null -> null to structured
            proseDoors == structured -> structured to (proseStart ?: structured)
            proseStart == structured -> proseDoors to structured
            else -> orderDoorsBeforeStart(proseDoors?.takeIf { it < structured }, structured)
        }
    }

    /** The first clock a label in [labels] introduces — `Einlass: 19:00`, `DJs ab 21 Uhr` — or `null`. */
    private fun proseTime(
        prose: String,
        labels: Regex
    ): LocalTime? =
        labels.find(prose)?.let { match ->
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].ifBlank { "0" }.toInt()
            runCatching { LocalTime.of(hour, minute) }.getOrNull()
        }

    /**
     * The event's start from the RDFa `content` attribute (`2026-08-12T21:00:00+02:00`): date and
     * local time. Parsed as an [OffsetDateTime] rather than the shared
     * [parseIsoDate][de.norm.events.scraper.parseIsoDate] / `parseIsoTime` pair, which expect the
     * bare `…T20:00` form of schema.org JSON-LD — the seconds and `+02:00` offset make the time
     * half unparseable for them. `null` when absent or malformed.
     */
    private fun parseStartDateTime(node: Element): Pair<LocalDate, LocalTime>? {
        val content = node.attrAt(".date-display-single", "content") ?: return null
        return try {
            val startsAt = OffsetDateTime.parse(content.trim())
            startsAt.toLocalDate() to startsAt.toLocalTime()
        } catch (_: DateTimeParseException) {
            logger.warn { "Unparseable Eschschloraque date attribute '$content'" }
            null
        }
    }

    /**
     * The paragraphs carrying the night's billing lines — those holding the venue's `.redsubtitle`
     * spans naming the DJs and live acts ("on the couch: Holly Hunted & MissVergnügen", "Live:
     * Nostalgican | ear def").
     *
     * The billing sits in the optional `field-intro-text` or the first body paragraph — but a
     * two-DJ night can bill each act at the head of its own blurb, one `.redsubtitle` per section
     * ("Krawallwitz" in the intro, "Simon Eickenboom" further down, #1136), so every such
     * paragraph is read in document order. A multi-act night repeating an act's name above its
     * blurb is covered by [parseLineup] billing each name once. Empty for a night billed in plain
     * prose with no `.redsubtitle`.
     */
    private fun findBillingParagraphs(node: Element): List<Element> = node.select(BILLING_PARAGRAPH)

    /**
     * The node's prose as a description, one paragraph per line: every text field — intro text,
     * body, and the `field-body-N` blurbs a multi-act night adds per act — selected by Drupal's
     * stable *field-type* classes rather than name, so a new `field-body-4` is picked up without a
     * code change. Image-caption `blockquote`s are excluded for free: they live inside the image
     * fields, not text fields. The [billingParagraphs] are dropped: the first is already the
     * subtitle, the rest only name an act billed by the lineup. With [keepMarkup] each paragraph carries its bold and italic,
     * and stays one line, a `<br>` in it a space, as before #6023.
     */
    internal fun parseDescription(
        node: Element,
        billingParagraphs: List<Element>,
        keepMarkup: Boolean = true
    ): String? {
        val paragraphs = node.select(PROSE_PARAGRAPHS).filterNot { paragraph -> billingParagraphs.any { it === paragraph } }
        if (!keepMarkup) return paragraphs.paragraphText()
        return paragraphs
            .mapNotNull { it.descriptionText(keepMarkup = true)?.replace(LINE_BREAKS, " ") }
            .joinToString("\n\n")
            .ifBlank { null }
    }

    /**
     * The lineup from the `.redsubtitle` spans of the [billingParagraphs], each act once. Each span
     * is one billing line and its leading label decides the role: `Live:` bills headliners, every
     * other line (`Dj:`, `on the couch:`, or an unlabelled list of DJ names) bills DJs. The label
     * is stripped so it cannot enter a name. [billingLabel] reads it from the markup, so a label in
     * any wording is stripped ("erstmals zusammen auf der Couch:", #2173).
     *
     * The event *title* is not read here: it names the night ("Hot Tunes for Cool Cats"), and
     * [presentedLiveActs] reads the one title form that bills a performer. A span that holds only
     * a connective joins the title to the next line ("Beatschuppen" `meets` "Beat Bag", event 14810)
     * and bills nobody.
     */
    private fun parseLineup(billingParagraphs: List<Element>): List<ScrapedArtist> =
        billingParagraphs
            .flatMap { it.select(".redsubtitle") }
            .filterNot { isConnective(it.text()) }
            .flatMap { line ->
                val text = line.text().trim()
                val label = billingLabel(line)
                val role = if (LIVE_LABEL.containsMatchIn(label ?: text)) LIVE_ROLE else ArtistRole.DJ
                val names = if (label != null) text.removePrefix(label).trim() else text.replaceFirst(BILLING_LABEL, "")
                splitActs(names).map { ScrapedArtist(name = it, role = role) }
            }.distinctBy { it.name.lowercase() }

    /**
     * The label the venue sets apart at the head of a billing line: a first child `<span>` whose
     * text ends in a colon, with nothing before it. The colon is what tells it from a name prefix in
     * the same span: `DJ ` in "DJ VELA" has none and stays on the name. `null` for a line typed
     * without the span, which [BILLING_LABEL] then strips by wording.
     */
    private fun billingLabel(line: Element): String? {
        val first = line.childNodes().firstOrNull { it !is TextNode || !it.isBlank } as? Element ?: return null
        return first.text().trim().takeIf { first.normalName() == "span" && it.endsWith(":") }
    }

    /**
     * Splits one billing line into act names: the venue's `|` separator first, then each segment
     * through the shared [splitSupportActs] for `, ` / `+` / `/` / `&`. An `a.k.a.` alias names
     * one performer twice ("Dinah Richten a.k.a. Seraphim"), so only the part before it is kept.
     * A [UNNAMED_GUEST] after the first act is a seat, not a name: `Jonas Poppe & Gast` (event 16288,
     * #5842). A billing that is `Gast` alone stays, because a band has that name. A [readsAsTagline] line names no act.
     */
    private fun splitActs(line: String): List<String> =
        line
            .split(PIPE_SEPARATOR)
            .flatMap { segment -> splitSupportActs(segment).filterIndexed { i, act -> i == 0 || !UNNAMED_GUEST.matches(act.trim()) } }
            .map { it.split(ALIAS_SEPARATOR).first().trim() }
            .filter { it.isNotBlank() }
            .filterNot { isNonArtistName(it) || readsAsTagline(it) }

    private companion object {
        val LINE_BREAKS = Regex("""\s*\n\s*""")

        /**
         * The paragraphs of the Drupal text fields holding a node's prose, matched by *field type*
         * rather than name so the per-act `field-body-2`/`-3`/… series needs no enumeration.
         * `text-with-summary` is the body field's type; `text-long` covers the intro text and extra
         * blurbs. Spelled out per type because a comma in a Jsoup selector separates two complete
         * selectors — the ` p` would bind to the last branch only. Photo credits are excluded for
         * free: a `blockquote` inside the *image* fields.
         */
        const val PROSE_PARAGRAPHS = ".field-type-text-with-summary p, .field-type-text-long p"

        /** The prose paragraphs carrying a `.redsubtitle` billing line. See [PROSE_PARAGRAPHS] on the repetition. */
        const val BILLING_PARAGRAPH =
            ".field-type-text-with-summary p:has(.redsubtitle), .field-type-text-long p:has(.redsubtitle)"

        /**
         * A leading role/format label on a billing line typed without its own span (see
         * [billingLabel]) — the slot, not the performer, stripped before the names are read. "on the couch" is the venue's phrase for the DJ seat in its
         * front room. Anchored and **colon-terminated**, so the unlabelled "DJ VELA & DJ Sky Deep"
         * keeps the `DJ` that is part of each name. `djs` precedes `dj` so the longer label wins. The plural
         * needs no colon, because no name opens with it: `DJs VELA & BABE IN THE WOODS` (event 16949).
         */
        val BILLING_LABEL = Regex("""^(?:(?:live|djs|dj|on\s+the\s+couch)\s*:\s*|djs\s+)""", RegexOption.IGNORE_CASE)

        /** The doors as the prose labels them, in both of the venue's languages; `DJs ab 22 Uhr` opens the night before a show. */
        const val ESCHSCHLORAQUE_DOORS_LABELS = """$DOORS_LABELS|djs"""

        /** The unlabelled `ab 21uhr` the venue writes before a `SHOWTIME`, read only beside a labelled start. Groups: hour, minutes or blank. */
        val BARE_AB = Regex("""\bab\s*:?\s*(\d{1,2})(?:[:.](\d{2}))?\s*(?:uhr)?\b""", RegexOption.IGNORE_CASE)

        /** The role a `Live:` billing line gives its acts. */
        val LIVE_ROLE = ArtistRole.LIVE

        /** A labelled DJ billing line: `Dj:`, `Djs:`, a leading `DJs `, `on the couch:`, `auf der Couch:`. */
        val DJ_BILLING = Regex("""\bdjs?\s*:|^djs\s|couch\s*:""", RegexOption.IGNORE_CASE)

        /** The house's bingo night, a game night (EVENT_SCOPE.md §2). */
        val BINGO = Regex("""\bbingo\b""", RegexOption.IGNORE_CASE)

        /** A title whose last word is a show, compounds included: `Weihnachtsshow`. */
        val SHOW_TITLE = Regex("""show\s*$""", RegexOption.IGNORE_CASE)

        /** The whole title of a day the bar stays shut: `Geschlossen`, `Heute Geschlossen!` (event 17336). */
        val CLOSED = Regex("""(?:heute\s+)?geschlossen\s*!*""", RegexOption.IGNORE_CASE)

        /** Prose that names a club night: a party, dancing, a dancefloor, or a resident DJ's set. */
        val CLUB_NIGHT_PROSE = Regex("""party|dancing|dancefloor|tanzfläche|resident\s+dj|\bdjing\b""", RegexOption.IGNORE_CASE)

        /** The `Live:` label, which bills the line's acts as headliners rather than DJs. */
        val LIVE_LABEL = Regex("""^live\s*:""", RegexOption.IGNORE_CASE)

        /** The German singular for an unnamed guest. The shared guest-slot pattern leaves it out, because it would refuse the band Gast. */
        val UNNAMED_GUEST = Regex("""(?:special\s+)?gast""", RegexOption.IGNORE_CASE)

        /** The venue's own act separator on a billing line, alongside the shared `, ` / `+` / `/` / `&` forms. */
        val PIPE_SEPARATOR = Regex("""\s*\|\s*""")

        /**
         * An `a.k.a.` alias introducing a performer's second name. Written with and without the
         * trailing space ("Dinah Richten a.k.a.Seraphim"), so nothing is required on the right — but
         * leading whitespace **is**, and the dotted form must keep its dots, so a real act opening
         * with those letters ("Akatombo") is not torn in half.
         */
        val ALIAS_SEPARATOR = Regex("""\s+a\.k\.a\.?\s*|\s+aka\s+""", RegexOption.IGNORE_CASE)

        /**
         * The type from the title, a bingo included, else from the billing, else from the prose; `OTHER` without any. An
         * unlabelled billing line is no DJ cue: a performance collective is billed that way too.
         */
        fun typeOf(
            title: String,
            lineup: List<ScrapedArtist>,
            billsDjs: Boolean,
            description: String?
        ): String {
            val fromTitle = inferUnmarkedTitleType(title)
            return when {
                fromTitle != EventType.OTHER.name -> fromTitle
                BINGO.containsMatchIn(title) -> EventType.QUIZ.name
                SHOW_TITLE.containsMatchIn(title) -> EventType.SHOW.name
                lineup.any { it.role == LIVE_ROLE } -> EventType.CONCERT.name
                billsDjs || CLUB_NIGHT_PROSE.containsMatchIn(description.orEmpty()) -> EventType.PARTY.name
                else -> fromTitle
            }
        }
    }
}

/**
 * The live acts a `<host> presents <act> - live!` title bills as headliners (#1907). The host is
 * the resident DJ, billed by the subtitle. Empty for any other title, so a night name never enters
 * the lineup.
 */
private fun presentedLiveActs(title: String): List<ScrapedArtist> {
    val act = PRESENTED_LIVE_ACT.find(title)?.groupValues?.get(1) ?: return emptyList()
    return splitSupportActs(act)
        .map { it.trim() }
        .filterNot { it.isBlank() || isNonArtistName(it) }
        .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER, titleDerived = true) }
}

/**
 * `MissVergnügen presents FRAUKE 400 - live!`, group 1 the act. The `live` suffix is required, so a
 * presented series name is never billed.
 */
private val PRESENTED_LIVE_ACT = Regex("""^.+?\s+(?:$PRESENTS_VERBS)\s+(.+?)\s*[-–—]\s*live!*$""", RegexOption.IGNORE_CASE)

/**
 * Whether a billing line is the night's own name with a tail: `Methods Of Dance - 2 Act` on the
 * night titled `Methods of Dance II`. The title loses a trailing number first. A line that is the
 * title alone stays, because a night can be named after its one DJ.
 */
private fun repeatsNightName(
    name: String,
    title: String
): Boolean {
    val nightName = title.replace(TRAILING_EDITION_NUMBER, "").trim()
    return nightName.isNotEmpty() && Regex("""${Regex.escape(nightName)}\s*[-–—:]\s*\S.*""", RegexOption.IGNORE_CASE).matches(name.trim())
}

/** A night's edition number at the end of its title: `II`, `3`, `#4`. */
private val TRAILING_EDITION_NUMBER = Regex("""\s+#?(?:[IVX]+|\d+)$""")

/** Whether a billing line is only a word that joins two names: `meets`, `vs.`, `presents`. */
private fun isConnective(line: String): Boolean = CONNECTIVE.matches(line.trim())

/** A connective on its own. `X` stays out: it is a band's name too. */
private val CONNECTIVE = Regex("""(?:meets|vs\.?|versus|presents|präsentiert|&)""", RegexOption.IGNORE_CASE)

/**
 * The DJ a night without a billing line is titled after: the prose opens with a bio, as `A DJ duo with …` on `M&Ms — born in
 * the club` (event 15418) or `Bial HClap is a music producer and DJ` on `Bial HClap` (event 15419). The words after a spaced
 * dash are the night's motto.
 */
private fun soloDj(
    title: String,
    description: String?
): List<ScrapedArtist> {
    val name = title.split(MOTTO_DASH).first().trim()
    val bio = Regex("""^(?:${Regex.escape(name)}\s+(?:is|are|ist|sind)\s+)?$DJ_BIO""", RegexOption.IGNORE_CASE)
    return if (description == null || isNonArtistName(name) || !bio.containsMatchIn(description)) {
        emptyList()
    } else {
        listOf(ScrapedArtist(name = name, role = ArtistRole.DJ, titleDerived = true))
    }
}

/**
 * The act a night without a billing line is titled after, when its prose opens with that name in the venue's red bold:
 * `<span class="redweb"><strong>Acid Washed </strong></span>( Paris / Berlin ) feeds on memories…` (event 15715).
 */
private fun namedInBio(
    title: String,
    node: Element
): List<ScrapedArtist> {
    val paragraph = node.selectFirst(".field-type-text-with-summary p") ?: return emptyList()
    val opening =
        paragraph
            .selectFirst("> .redweb")
            ?.text()
            ?.trim()
            .orEmpty()
    val name = title.trim()
    val leads = opening.equals(name, ignoreCase = true) && paragraph.text().trim().startsWith(opening)
    return if (leads && !isNonArtistName(name)) listOf(ScrapedArtist(name = name, role = ArtistRole.HEADLINER, titleDerived = true)) else emptyList()
}

/** The slug from a node path alias, percent escapes decoded: `/cool-tunes-hot-cats-19082026` → `cool-tunes-hot-cats-19082026`. */
private fun extractSlug(path: String): String = URI(path).path.trim('/')

private val MOTTO_DASH = Regex("""\s+[–—]\s+""")

/**
 * Whether a billing line is a tagline, not a name: five words or more with a lower-case `from`, `for` or `your`.
 * `Favorite Songs from Your Favorite Bartenders` bills nobody (event 16950).
 */
private fun readsAsTagline(line: String): Boolean = line.trim().split(WHITESPACE_RUN).size >= TAGLINE_MIN_WORDS && TAGLINE_WORD.containsMatchIn(line)

private const val TAGLINE_MIN_WORDS = 5

private val WHITESPACE_RUN = Regex("""\s+""")

/** A lower-case function word that a sentence has and a band name seldom has. Case-sensitive on purpose. */
private val TAGLINE_WORD = Regex("""\s(?:from|for|your|von|für|eure[mnr]?)\s""")

/**
 * The DJs a night without a billing line names in its title. A title that opens with `DJ` bills its acts, and a guest is a seat:
 * `DJ Patte + Guest (tba)` bills `Patte` (event 16953). The other two shapes bill an act only when the prose names it.
 * `Aussenborder Vinylsession` bills `Aussenborder` (event 16952), and `Soffy O. & Eva B` bills `Soffy O` and `Eva Be` (event 16951).
 */
private fun titledDjs(
    title: String,
    description: String?
): List<ScrapedArtist> {
    val prose = description ?: return emptyList()
    val dj = DJ_TITLE.find(title)?.groupValues?.get(1)
    val vinyl = VINYL_SESSION.find(title)?.groupValues?.get(1)
    val names =
        when {
            dj != null -> splitSupportActs(dj).filterIndexed { i, act -> i == 0 || !TITLE_GUEST.matches(act.trim()) }
            vinyl != null -> listOfNotNull(spelledIn(prose, vinyl))
            else -> splitSupportActs(title).takeIf { it.size >= 2 }?.map { spelledIn(prose, it.trim().trimEnd('.')) }.orEmpty()
        }
    if (null in names) return emptyList()
    return names
        .filterNotNull()
        .map { it.trim() }
        .filterNot { it.isBlank() || isNonArtistName(it) }
        .map { ScrapedArtist(name = it, role = ArtistRole.DJ, titleDerived = true) }
}

/** How [prose] spells [name], which may lengthen its last word: `Eva B` is `Eva Be`. `null` when the prose lacks it. */
private fun spelledIn(
    prose: String,
    name: String
): String? =
    name.takeIf { it.length >= MIN_TITLED_NAME }?.let {
        Regex("""(?<![\p{L}\d])${Regex.escape(it)}\p{L}*""", RegexOption.IGNORE_CASE).find(prose)?.value
    }

private const val MIN_TITLED_NAME = 3

/** A title that opens with the `DJ` it bills: `DJ Patte + Guest (tba)`. Group 1 the acts. */
private val DJ_TITLE = Regex("""^DJ\s+(.+)$""", RegexOption.IGNORE_CASE)

/** An unnamed guest seat in a title: `Guest (tba)`, `Gast`, `Guests`. */
private val TITLE_GUEST = Regex("""(?:special\s+)?(?:guests?|gast|gäste)(?:\s*\(\s*tba\s*\))?""", RegexOption.IGNORE_CASE)

/** A record night titled after its DJ: `Aussenborder Vinylsession`. Group 1 the DJ. */
private val VINYL_SESSION = Regex("""^(.+?)\s+vinyl\s*-?\s*sessions?$""", RegexOption.IGNORE_CASE)

/** An article, up to four words of description, and the word `DJ`. */
private const val DJ_BIO = """(?:an?|eine?)\s+(?:[\p{L}-]+\s+){0,4}?DJ\b"""

/**
 * Whether every clause of a night's [prose] names opening hours: `ab 14 geöffnet, wir schließen heute um 20 Uhr` (event 17072).
 * The bar is open, but nothing is on, like a night named only `Geschlossen`. One clause about anything else keeps the night.
 */
private fun billsOnlyOpeningHours(prose: String): Boolean {
    val clauses = prose.split(CLAUSE_BREAK).map { it.trim() }.filter { it.isNotEmpty() }
    return clauses.isNotEmpty() && clauses.all { OPENING_HOURS.containsMatchIn(it) }
}

/** A clause about when the bar opens or shuts. */
private val OPENING_HOURS = Regex("""geöffnet|geschlossen|schließ|schliess|öffnungszeit""", RegexOption.IGNORE_CASE)

/** A comma, semicolon or exclamation mark, or a full stop before a space: `20.30 Uhr` stays one clause. */
private val CLAUSE_BREAK = Regex("""[,;!]|\.(?=\s|$)""")
