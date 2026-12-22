package de.norm.events.scraper.gretchen

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.DJ_SET_PARTY_KEYWORDS
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.SUPPORT_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.SlotPart
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.dateCheckedAgainstWeekday
import de.norm.events.scraper.dropping
import de.norm.events.scraper.featuring
import de.norm.events.scraper.germanDecimalOrNull
import de.norm.events.scraper.gretchen.GretchenOverviewPageScraper.Companion.COLLAB_SEPARATOR
import de.norm.events.scraper.gretchen.GretchenOverviewPageScraper.Companion.DROP_LINE_PATTERN
import de.norm.events.scraper.gretchen.GretchenOverviewPageScraper.Companion.PRESENTS_PREFIX
import de.norm.events.scraper.gretchen.GretchenOverviewPageScraper.Companion.RESIDUAL_DASH
import de.norm.events.scraper.hrefAt
import de.norm.events.scraper.inferConcertVenueType
import de.norm.events.scraper.isFestivalTitle
import de.norm.events.scraper.isNonArtistBilledName
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isPlaceholderName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.parseEventStatus
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parseGermanWeekdayAbbreviation
import de.norm.events.scraper.parseLabelledPrices
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseTime
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.splitCrossBilled
import de.norm.events.scraper.splitPromoterCredit
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.textAt
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure HTML parser for Gretchen Berlin's retro hand-coded single-page listing: every upcoming
 * event on the homepage (`/`) as a `<div class="gig">` with a `.date` cell (weekday, full
 * `DD.MM.YYYY` date, `Doors:`/`Show:` times), a `.title` with the genre line then an `<h2><a
 * href="detail.php?id=…">` headline, one or more `.lineup` lists (one per stage, separated by
 * `.box` markers), a trailing pricing `<em>` (`*Vorverkauf … * Abendkasse …*`), an image, an
 * optional Resident Advisor link in `.social`, and a `.promoter` line. Every essential field is
 * on the overview, so no detail fetch.
 *
 * Two quirks: times use a dot separator (`Doors: 19.30`, `Show: 20.30`), rebuilt to `HH:mm`
 * for [parseTime]; status is signalled two ways, a rotated overlay badge (`.rotated`, "Abgesagt"
 * / "neuer Ort") and/or a `// CANCELLED` / `// verlegt …` headline suffix, folded into one
 * decision with the suffix stripped. A sold-out night says so three times: the badge, a `// SOLD
 * OUT` tail and an `Ausverkauft - keine Abendkasse` lineup line ([isSoldOut]). The identity is the
 * `detail.php?id=<n>` query id.
 *
 * A show the club books at another house (`ACID ARAB live @ HUXLEYS`, promoter `Gretchen @ Huxleys`,
 * `Das Konzert findet im Huxleys am Hermannplatz statt.`) is that house's event and is skipped
 * ([heldElsewhere]), because a source imports for one venue only (#4042). A show moved away is
 * different: it carries the "neuer Ort" badge and is kept as `RELOCATED`.
 *
 * @see GretchenWebsiteImporter for the HTTP fetch orchestrator.
 * @see <a href="https://www.gretchen-club.de/">Gretchen Berlin</a>
 */
@Suppress("TooManyFunctions")
class GretchenOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all `<div class="gig">` blocks from the homepage.
     *
     * @param baseUrl the URL the document was fetched from, for resolving relative links.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val gigs = document.select("div.gig")
        return gigs.parseListing(logger, "Gretchen gig block") { gig ->
            parseGig(gig, baseUrl)
        }
    }

    /**
     * Parses one `<div class="gig">` into a [ScrapedEvent], or `null` when the headline with its
     * `detail.php?id=…` link or a parseable date is missing.
     */
    private fun parseGig(
        gig: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val headline = gig.selectFirst(".title h2 a")
        val rawTitle = headline?.text()?.trim()
        if (rawTitle.isNullOrBlank()) {
            logger.warn { "Gretchen gig has no title, skipping" }
            return null
        }

        val eventId = headline.attr("href").substringAfter("id=", "").takeIf { it.isNotBlank() }
        if (eventId == null) {
            logger.warn { "Gretchen event '$rawTitle' has no detail id, skipping" }
            return null
        }

        val eventDate = parseEventDate(gig)
        if (eventDate == null) {
            logger.warn { "Could not parse date for Gretchen event '$rawTitle', skipping" }
            return null
        }

        // The headline may carry a "// CANCELLED" / "// verlegt …" status tail — split it off.
        val titleWithoutStatus = rawTitle.substringBefore("//").trim().ifBlank { rawTitle }
        // Drop the recurring "NN Years GRETCHEN:" anniversary-series banner so the act name remains.
        val title = titleWithoutStatus.replaceFirst(SERIES_PREFIX, "").trim().ifBlank { titleWithoutStatus }
        val statusTail = rawTitle.substringAfter("//", "")
        val status = parseStatus(gig, statusTail)
        val otherVenue = if (status == EventStatus.RELOCATED.name) null else heldElsewhere(gig, title)
        if (otherVenue != null) {
            logger.at(Level.INFO) {
                message = "Skipping Gretchen event '$title': it is held at $otherVenue"
                payload = mapOf(LogFields.EVENT_SOURCE_ID to "${EventSource.GRETCHEN.sourceIdPrefix}$eventId")
            }
            return null
        }
        val statusNote = "${gig.textAt(".rotated").orEmpty()} $statusTail".trim()

        val (doorsTime, startTime) = parseTimes(gig)
        val (pricePresale, priceBoxOffice, priceNote) = parsePrices(gig)

        return ScrapedEvent(
            title = title,
            eventType = inferEventType(title, doorsTime, startTime),
            eventDate = eventDate,
            doorsTime = doorsTime,
            startTime = startTime,
            imageUrl = parseImageUrl(gig, baseUrl),
            sourceUrl = resolveUrl(baseUrl, "detail.php?id=$eventId"),
            sourceId = "${EventSource.GRETCHEN.sourceIdPrefix}$eventId",
            // The fallback: the "TICKETS" popup's shop, which GretchenWebsiteImporter fetches, replaces it.
            ticketUrl = gig.hrefAt(".social a[href*=\"ra.co\"]"),
            genre =
                gig
                    .selectFirst(".title")
                    ?.ownText()
                    ?.blankToNull(),
            pricePresale = pricePresale,
            priceBoxOffice = priceBoxOffice,
            priceNote = priceNote,
            status = status,
            statusNote = statusNote,
            soldOut = isSoldOut(gig, statusTail),
            artists = parseArtists(gig).ifEmpty { headlinerFromPresentsTitle(title) },
            promoters = parsePromoters(gig)
        )
    }

    /**
     * Best-effort [EventType] from the title, since Gretchen exposes no machine-readable category
     * (like Bi Nuu and Badehaus). A live-music-leaning club, so the shared concert-venue rule, with
     * a DJ set (`BALKANBEATS - Robert Soko DJ-Set`) as a party; a concert whose title names a
     * festival is a `FESTIVAL`. Only
     * the title, never the genre list, which carries literal tokens (`90's Rave`, `House`) that
     * would mislabel a concert. A club night (`GIRLS TOWN`, `PURO BARRIO`) names no format, but it
     * prints only doors at [CLUB_NIGHT_DOORS] or later, where every concert prints a show time.
     */
    private fun inferEventType(
        title: String,
        doorsTime: LocalTime?,
        startTime: LocalTime?
    ): String {
        val type = inferConcertVenueType(title, null, DJ_SET_PARTY_KEYWORDS)
        return when {
            type != EventType.CONCERT.name -> type
            isFestivalTitle(title) -> EventType.FESTIVAL.name
            startTime == null && doorsTime != null && doorsTime >= CLUB_NIGHT_DOORS -> EventType.PARTY.name
            else -> type
        }
    }

    /**
     * The other venue the page says the night is held at, or `null` for a night at Gretchen. Any one
     * signal is enough: a headline `… @ HUXLEYS`, a promoter `Gretchen @ Huxleys`, or a lineup line
     * `findet im Huxleys am Hermannplatz statt`. A named venue that is Gretchen itself does not count.
     */
    private fun heldElsewhere(
        gig: Element,
        title: String
    ): String? =
        sequenceOf(
            AT_VENUE.find(title),
            AT_VENUE.find(gig.textAt(".promoter").orEmpty()),
            HELD_AT.find(gig.select(".lineup").text())
        ).mapNotNull { match -> match?.groupValues?.get(1)?.trim() }
            .firstOrNull { it.isNotBlank() && !it.contains("gretchen", ignoreCase = true) }

    /**
     * Parses the date from the `.date` cell's `<strong>`, a full `DD.MM.YYYY` ("10.07.2026"),
     * checked against the weekday the cell opens with ("Fr.", [dateCheckedAgainstWeekday]).
     */
    private fun parseEventDate(gig: Element): LocalDate? {
        val date = parseGermanDate(gig.textAt(".date strong")) ?: return null
        val cell = gig.textAt(".date").orEmpty()
        val weekday = parseGermanWeekdayAbbreviation(LEADING_WEEKDAY.find(cell)?.groupValues?.get(1))
        return dateCheckedAgainstWeekday(date, weekday, cell)
    }

    /**
     * Parses doors and show times from the `.date` cell, dot-separated ("Doors: 19.30", "Show:
     * 20.30"), rebuilt to `HH:mm`. The show time is optional.
     */
    private fun parseTimes(gig: Element): Pair<LocalTime?, LocalTime?> {
        val dateText = gig.textAt(".date").orEmpty()
        val doorsTime = labelledClock(dateText, DOORS_LABELS)
        val startTime = labelledClock(dateText, START_LABELS)
        return doorsTime to startTime
    }

    /**
     * The poster URL from `.img img`: a page-relative `src` (`./bilder_upload/…jpg`) that may
     * contain spaces, percent-encoded and resolved against [baseUrl]; unresolvable degrades to `null`.
     */
    private fun parseImageUrl(
        gig: Element,
        baseUrl: String
    ): String? {
        val src =
            gig
                .selectFirst("span.img img")
                ?.attr("src")
                ?.blankToNull() ?: return null
        return runCatching { resolveUrl(baseUrl, src.replace(" ", "%20")) }.getOrNull()
    }

    /**
     * The status from the `.rotated` badge ("Abgesagt", "neuer Ort") and the headline's "//
     * CANCELLED" / "// verlegt …" tail, combined and mapped by [parseEventStatus], which reads
     * "neuer Ort" itself.
     */
    private fun parseStatus(
        gig: Element,
        statusTail: String
    ): String {
        val badge = gig.textAt(".rotated").orEmpty()
        return parseEventStatus("$badge $statusTail")
    }

    /**
     * Prices from the trailing `<em>`: `*Vorverkauf 12 €/ 18 €/ 25 € zzgl. Gebühren * Abendkasse 30
     * €*`, a tiered presale range and one box-office price (or "tba."). The lowest presale tier and
     * the box-office value become structured prices; the cleaned string is kept as the note so the
     * tiers are not lost. A free night prints only `*freier Eintritt // Anmeldung erforderlich*`, which
     * is kept as the note. `.lineup` blocks with neither marker are ignored. A presale figure without
     * the `€` sign (`Vorverkauf 29,30 inkl. Gebühren`) is read by [BARE_PRESALE] (#4580).
     */
    private fun parsePrices(gig: Element): Triple<BigDecimal?, BigDecimal?, String?> {
        val priceText =
            gig
                .select(".lineup em")
                .map { it.text().trim() }
                .firstOrNull { PRICE_MARKER_PATTERN.containsMatchIn(it) }
                ?: return Triple(null, null, null)

        val prices = parseLabelledPrices(priceText)
        val presale = prices.presale ?: bareFeePresale(priceText)
        val priceNote = priceText.trim('*', ' ').blankToNull()
        return Triple(presale, prices.boxOffice, priceNote)
    }

    /** The figure of a `Vorverkauf 24 zzgl. Gebühren` note, which prints no `€` sign; `null` without the fee words. */
    private fun bareFeePresale(priceText: String): BigDecimal? =
        BARE_PRESALE
            .find(priceText)
            ?.groupValues
            ?.get(1)
            ?.germanDecimalOrNull()

    /**
     * The performer list from the `.lineup` blocks, the authoritative artist source (the headline is
     * often a party name). Each holds `<br>`-separated names, some with a `(country)` /
     * `(label/country)` annotation and `*live*` markers. Dropped before splitting: the pricing
     * `<em>`, and `<b>` floor headers (`AFRO FLOOR`, `RECYCLE NEOSIGNAL`), which the source renders
     * flush against the first act with no `<br>`. Each line is then dropped if a credit or note
     * ([isCreditOrNoteLine]: "Hosted by …", "Live Visuals by …", "Ersatztermin vom …", "VVK ab 30.10.", an
     * instrument-credited member list, a bare "+ guests" or "+ more", a `DANCE PERFORMANCE:` heading, a `w/ … Sound System` rig); stripped of a role prefix
     * ([stripCreditPrefix]: "Support:", "+ Show:", "Opening DJ-Set by"; a support or opening-set remainder
     * `A & B` is two acts, [splitCreditList]); split on `feat.`/`ft.`
     * ([splitFeaturedActs]: "Mop Mop ft. Anthony Joseph"); freed of a sound system's jobs ([splitSoundsystemCrew]); cleaned of country/`*live*`/`+tag`
     * decorations; split at a ` x ` co-bill ([splitCrossBilled]: "Marthe X Pilani Bubu"); stripped
     * of a set label ([OLD_SCHOOL_SET]: "Goth-Trad Old Skool") and a format suffix ([stripArtistSuffix]: "Acid Arab DJ-Set"); and dropped if [isNonArtistBilledName]
     * or [isProseNote]. A line-up is no title, so a band `Somewhere Special` stays (#5703). An act under a `DJ…` heading is a DJ
     * ([lineupSections]); of the others, the first survivor is headliner and the rest support.
     */
    private fun parseArtists(gig: Element): List<ScrapedArtist> {
        val seen = mutableSetOf<String>()
        var headlinerBilled = false
        return lineupSections(gig).flatMap { section ->
            actsIn(section.lines).dropping { !seen.add(it.text) }.map { act ->
                val role =
                    when {
                        section.djs -> ArtistRole.DJ
                        headlinerBilled -> ArtistRole.SUPPORT
                        else -> ArtistRole.HEADLINER.also { headlinerBilled = true }
                    }
                ScrapedArtist(name = act.text, role = role, featuredWithPrevious = act.featuredWithPrevious)
            }
        }
    }

    /** The acts of one section's lines, in billing order, by the steps [parseArtists] lists. */
    private fun actsIn(lines: List<String>): List<SlotPart> =
        lines
            .filterNot { it.isBlank() || isCreditOrNoteLine(it) }
            // An opening-set or support line keeps its prefix here, so the step after the `ft.` cut splits its `A & B` (#3579, #3747).
            .map { if (LIST_CREDIT_PREFIX.containsMatchIn(it)) it else stripCreditPrefix(it).replaceFirst(ROOM_LABEL, "") }
            .flatMap { it.split(PADDED_PLUS) }
            // The guests of a lone act share its row (#6131): the act counts as one only after every split below.
            .flatMap { line -> featuring(splitFeaturedActs(line).map(::actsOf)) }
            .dropping { it.text.isBlank() || isNonArtistBilledName(it.text) || isProseNote(it.text) }

    /** The acts one piece of a line names, once a sound system's jobs, the decorations, a credit list, a ` x ` co-bill and a set label are off it. */
    private fun actsOf(piece: String): List<String> =
        splitSoundsystemCrew(piece)
            .map(::cleanArtistName)
            // A credit after `ft.` (`Àbáse ft. special guests: A & B`) is only exposed by the cut above.
            .flatMap { if (CREDIT_PREFIX_PATTERN.containsMatchIn(it)) splitCreditList(it) else listOf(it) }
            .flatMap(::splitCrossBilled)
            .map { it.replace(OLD_SCHOOL_SET, "") }
            .map(::stripArtistSuffix)

    /**
     * The `.lineup` blocks' lines, trimmed, without a block that is a cancellation notice
     * ([isNoticeSentence]). On a clone: the pricing `<em>` and the `<b>` floor headers become line
     * breaks, not nothing, because an `<em>` can hold the only `<br>` between two lines (#1755).
     */
    private fun lineupBlocks(gig: Element): List<List<String>> =
        gig.select(".lineup").map { lineup ->
            val work = lineup.clone()
            work.select("em, b").forEach { it.replaceWith(TextNode("\n")) }
            work.select("br").forEach { it.replaceWith(TextNode("\n")) }
            work
                .wholeText()
                .split(LINE_BREAK)
                .map { it.trim() }
                .takeUnless { lines -> lines.any(::isNoticeSentence) }
                .orEmpty()
        }

    private fun lineupLines(gig: Element): List<String> = lineupBlocks(gig).flatten()

    /**
     * Each block cut at its set-type headings ([SET_TYPE_HEADING]: `LIVE`, `DJ‘s`), which go (#7150). The acts under a
     * `DJ…` heading play DJ sets, those under `LIVE` or no heading are billed as before. A heading holds to the block's end.
     */
    private fun lineupSections(gig: Element): List<LineupSection> =
        lineupBlocks(gig).flatMap { block ->
            block.fold(listOf(LineupSection(emptyList(), djs = false))) { sections, line ->
                val heading = SET_TYPE_HEADING.matchEntire(line)
                when {
                    heading != null -> sections + LineupSection(emptyList(), djs = heading.groupValues[1].isNotEmpty())
                    else -> sections.dropLast(1) + sections.last().let { it.copy(lines = it.lines + line) }
                }
            }
        }

    /** The lines of a `.lineup` block under one set-type heading; [djs] when that heading is `DJ…`. */
    private data class LineupSection(
        val lines: List<String>,
        val djs: Boolean
    )

    /**
     * Whether the night is sold out: the `.rotated` badge, the headline's `//` tail or a lineup line
     * opens with the word ([SOLD_OUT_NOTE]). The shared title rule never sees the tail, because the
     * stored title is cut at `//`.
     */
    private fun isSoldOut(
        gig: Element,
        statusTail: String
    ): Boolean =
        (listOf(gig.textAt(".rotated").orEmpty(), statusTail) + lineupLines(gig))
            .any { SOLD_OUT_NOTE.containsMatchIn(it) }

    /**
     * Fallback headliner for a concert whose `.lineup` carries no names: a few promoter-booked shows
     * list the act only in a `<promoter> presents:` title with a price-only lineup ("Landstreicher
     * presents: XAVI - Sorgenfrei Tour 2027"). The prefix is dropped ([PRESENTS_PREFIX]), the tail
     * stripped ([stripArtistSuffix], "XAVI"), the result billed sole HEADLINER. Narrow so it cannot
     * mint party names: only on an empty lineup, only with the prefix, and a candidate still
     * containing a spaced dash ([RESIDUAL_DASH]) is rejected, so "MIND Enterprises GmbH presents:
     * WRESTLEFEST Europa - Opening Night" stays artist-less; plus [isNonArtistName] /
     * [isProseNote].
     */
    private fun headlinerFromPresentsTitle(title: String): List<ScrapedArtist> {
        if (!PRESENTS_PREFIX.containsMatchIn(title)) return emptyList()
        val act = stripArtistSuffix(cleanArtistName(title.replaceFirst(PRESENTS_PREFIX, "")))
        val isCleanAct =
            act.isNotBlank() &&
                !RESIDUAL_DASH.containsMatchIn(act) &&
                !isNonArtistName(act) &&
                !isProseNote(act)
        return if (isCleanAct) listOf(ScrapedArtist(name = act, role = ArtistRole.HEADLINER)) else emptyList()
    }

    /**
     * Splits a line on an inline collaboration credit ([COLLAB_SEPARATOR]): "MOP MOP ft. ANTHONY
     * JOSEPH" to ["MOP MOP", "ANTHONY JOSEPH"], "Tikiman w/Scion" to ["Tikiman", "Scion"]. No
     * credit returns a singleton; a credit that would leave an empty half collapses back. Unlike the
     * ambiguous single-line `&` co-bill, `feat.`/`with`/`w/` unambiguously mark a guest.
     */
    private fun splitFeaturedActs(line: String): List<String> {
        val parts = line.split(COLLAB_SEPARATOR).map { it.trim() }.filter { it.isNotBlank() }
        return parts.ifEmpty { listOf(line) }
    }

    /**
     * The crew of a sound system, whose part says who does what: `Dub Jewel, Tom Tom & Señor W on the decks`, `Puppa D. at the
     * controls`, `on the mic Fyah Bantu & Joseph "Still Cool" Blue` (event 15226). Only such a part is a list of names.
     */
    private fun splitSoundsystemCrew(part: String): List<String> {
        val names = part.replace(CREW_JOB, "").trim()
        return if (names == part.trim() || names.isEmpty()) listOf(part) else splitSupportActs(names)
    }

    /**
     * Strips a lineup line to the name: a leading `+ ` (`+ Mittelmeer Monologe`, an act added
     * after the main billing) or `w/ ` (an act billed with the night, #6849), `*…*` markers and an unclosed `*live`, a trailing `(country)` /
     * `(label)`, a trailing `+<tag>` (`OKVSHO +experience` to `OKVSHO`), whitespace collapsed. The
     * `+<tag>` strip is safe because every co-billed act has its own `<br>` line. A set note after a dash goes first
     * (`The Swag (DE) – perfoms The Shining LP`, event 12969), so the annotation before it is trailing.
     */
    private fun cleanArtistName(line: String): String =
        line
            .replace(PERFORMS_NOTE, "")
            .replaceFirst(LEADING_PLUS, "")
            .replaceFirst(LEADING_WITH, "")
            .replace(STAR_MARKER, " ")
            .replace(LONE_TRAILING_STAR, "")
            .replace(TRAILING_PARENS, "")
            .replace(TRAILING_PLUS_TAG, "")
            .replace(WHITESPACE, " ")
            .trim()

    /**
     * True when a line is a credit or note rather than an act: "Hosted by …" / "Live Visuals by …",
     * "Ersatztermin vom …", "verlegt vom <venue>", "Ausverkauft - keine Abendkasse", a presale note
     * ("VVK ab 30.10."), an instrument-credited member list ("… (Bass), … (Drums)"), a bare
     * "+ (special) guests", a "+ more" continuation ([isPlaceholderName]) —
     * read before [cleanArtistName] strips the `+` and leaves "more", which is also a band's name.
     * A `w/ <name> Sound System` line credits the rig the night plays on ([RIG_CREDIT], #6849).
     * A line that ends in `:` heads the acts below it (`DANCE PERFORMANCE:`, #6404); `Support: X` goes on to [stripCreditPrefix].
     */
    private fun isCreditOrNoteLine(line: String): Boolean =
        line.endsWith(':') ||
            isPlaceholderName(line) ||
            DROP_LINE_PATTERN.containsMatchIn(line) ||
            RIG_CREDIT.containsMatchIn(line) ||
            INSTRUMENT_CREDIT_PATTERN.containsMatchIn(line) ||
            SCHEDULE_NOTE_PATTERN.containsMatchIn(line) ||
            SOLD_OUT_NOTE.containsMatchIn(line) ||
            PRESALE_NOTE.containsMatchIn(line)

    /**
     * Strips a leading role prefix: "Support: Steinza" to "Steinza", "+ SHOW: Yenny Stark" to "Yenny
     * Stark", "Opening DJ-Set by Phat Fred" to "Phat Fred". The role variants require a colon and
     * "opening DJ-set" the literal "by", so "Showtek" is intact.
     */
    private fun stripCreditPrefix(line: String): String = line.replaceFirst(CREDIT_PREFIX_PATTERN, "")

    /**
     * A support or opening-set line to its acts: the prefix stripped, every `(country)` / `(label/country)`
     * annotation removed so its `/` cannot split a name, then [splitSupportActs] (`LXST CXNTURY & ÆSTRAL`
     * to two acts, `Feo & Friends` whole).
     */
    private fun splitCreditList(line: String): List<String> = splitSupportActs(stripCreditPrefix(line).replace(PARENS_ANNOTATION, " ").collapseWhitespace())

    /**
     * A prose note that leaked into the lineup ("Die Show wird … verlegt.", a long blurb). Real act
     * lines top out well under ten words, so ten or more is prose, a guard that cannot touch a short
     * name ending in a dot ("moe.", "MOMO.").
     */
    private fun isProseNote(name: String): Boolean = name.split(' ').size >= PROSE_WORD_THRESHOLD

    /**
     * A sentence of four words or more, ending in `.` or `?`: the venue writes a cancellation
     * notice as its own `.lineup` block, one sentence per line ("Es tut uns sehr leid."). A block
     * that holds one is a notice, so none of its lines is read as an act (#2167). A `!` does not end
     * one, because act names end in it ("Krizzi with the K!").
     */
    private fun isNoticeSentence(line: String): Boolean = NOTICE_SENTENCE.matches(line)

    /**
     * Promoters from the `.promoter` line, "Veranstalter*in: <name>", split by [splitPromoterCredit]
     * ("Afro Haus & Purple Events"). "Gretchen" is the venue itself, dropped.
     */
    private fun parsePromoters(gig: Element): List<String> =
        gig
            .textAt(".promoter")
            ?.substringAfter(":")
            ?.let(::splitPromoterCredit)
            .orEmpty()
            .filterNot { it.equals("Gretchen", ignoreCase = true) }

    companion object {
        /** A ` @ <venue>` tail on a headline or a promoter credit: `ACID ARAB live @ HUXLEYS`, `Gretchen @ Huxleys`. */
        private val AT_VENUE = Regex("""\s@\s+(\p{L}[^@]*)$""")

        /** A lineup line that names where the night is held: `Das Konzert findet im Huxleys am Hermannplatz statt.` */
        private val HELD_AT =
            Regex(
                """\bfindet\s+(?:im|in\s+(?:der|dem))\s+(\p{L}[^,.!?;:()\n]*?)\s+statt\b""",
                RegexOption.IGNORE_CASE
            )

        /** A presale note, not an act: `VVK ab 30.10.`, `Der VVK startet Ende Oktober.`, `Vorverkaufsstart …`. */
        private val PRESALE_NOTE = Regex("""\b(?:vvk|vorverkauf)""", RegexOption.IGNORE_CASE)

        /**
         * A presale figure without the `€` sign, anchored on the fee words that follow it: `Vorverkauf 29,30 inkl.
         * Gebühren`. A bare figure elsewhere is a date (`VVK ab 30.10.`), so the shared parser does not read one.
         */
        private val BARE_PRESALE =
            Regex("""\bVorverkauf\s+(\d+(?:,\d{1,2})?)\s+(?:inkl|zzgl)\.?\s+Geb""", RegexOption.IGNORE_CASE)

        /** The earliest doors of a club night; the latest concert doors are 20:00. */
        private val CLUB_NIGHT_DOORS = LocalTime.of(22, 0)

        /** A pricing `<em>` is the one carrying a "Vorverkauf" or "Abendkasse" marker. */
        private val PRICE_MARKER_PATTERN = Regex("""Vorverkauf|Abendkasse|freier?\s+Eintritt|Eintritt\s+frei""", RegexOption.IGNORE_CASE)

        /** A `.lineup` line that only names the set type below it: `LIVE`, `DJ`, `DJs`, `DJ's`, `DJ‘s`, `DJ’s`; group 1 is set for a DJ heading. */
        private val SET_TYPE_HEADING = Regex("""^(?:live|(dj(?:['‘’]?s)?))$""", RegexOption.IGNORE_CASE)

        /** Splits a `.lineup` block's whole text into its `<br>`-delimited lines. */
        private val LINE_BREAK = Regex("""\r?\n""")

        /** The two-letter weekday the `.date` cell opens with: "Fr. 10.07.2026 Doors: 19.30". */
        private val LEADING_WEEKDAY = Regex("""^\s*(\p{L}{2})\.""")

        /** ` – performs The Donuts LP`, with the venue's typo `perfoms` too: what the act plays, not its name. */
        private val PERFORMS_NOTE = Regex("""\s+[-–—]\s+perfo?r?ms?\b.*$""", RegexOption.IGNORE_CASE)

        /** A `*…*` decoration on a lineup line (e.g. `*live*`). */
        private val STAR_MARKER = Regex("""\*[^*]*\*""")

        /** A `*…*` decoration the page never closed, at the end of a line: `Tontom (BR) *live` (#1761). */
        private val LONE_TRAILING_STAR = Regex("""\s*\*[^*\s]+\s*$""")

        /** A sound system's job before or after its names: `on the mic`, `at the controls`. */
        private val CREW_JOB = Regex("""^on\s+the\s+(?:mic|decks)\s+|\s+(?:on\s+the\s+(?:mic|decks)|at\s+the\s+controls)\s*$""", RegexOption.IGNORE_CASE)

        /** A trailing `(country)` / `(label/country)` annotation on a lineup line. */
        private val TRAILING_PARENS = Regex("""\s*\([^)]*\)\s*$""")

        /** A leading `+` and its space; a `+` fused to a word (`+44`) is part of the name. */
        private val LEADING_PLUS = Regex("""^\s*\+\s+""")

        /** A leading `w/` and its space: `w/ Scion` on its own line is an act billed with the night. */
        private val LEADING_WITH = Regex("""^\s*w/\s*""", RegexOption.IGNORE_CASE)

        /** A `w/ Lion's Den Sound System` line: the rig the night plays on, not an act (#6849). */
        private val RIG_CREDIT = Regex("""^\s*w/.*\bsound\s?system\b""", RegexOption.IGNORE_CASE)

        /**
         * The set an act plays, after its name: `Goth-Trad Old Skool ft. SGT Pokes` (#6849). Gretchen-local, so a band named
         * `… Old School` at another venue keeps its name.
         */
        private val OLD_SCHOOL_SET = Regex("""\s+old\s+s(?:kool|chool)(?:\s+set)?$""", RegexOption.IGNORE_CASE)

        /** A trailing `+<tag>` stylisation on a lineup line (e.g. `OKVSHO +experience`). */
        private val TRAILING_PLUS_TAG = Regex("""\s*\+\s*\S+\s*$""")

        /**
         * An inline collaboration credit: `feat.` / `ft.` / `featuring` / `with` need surrounding
         * whitespace; `w/` needs no trailing space, since the source writes "…w/Scion".
         */
        private val COLLAB_SEPARATOR =
            Regex("""\s+(?:feat\.?|ft\.?|featuring|with)\s+|\s+w/\s*""", RegexOption.IGNORE_CASE)

        /**
         * A `<promoter> presents:` / `… präsentiert:` prefix whose remainder is the act ("Landstreicher
         * presents: XAVI …"). Non-greedy, stopping at the first `presents:` colon.
         */
        private val PRESENTS_PREFIX =
            Regex("""^.*?\bpr(?:e|ä)sent(?:s|ed|iert|ieren)?\s*:\s*""", RegexOption.IGNORE_CASE)

        /** A residual spaced dash in a fallback act name — the signature of a compound event label, not an act. */
        private val RESIDUAL_DASH = Regex("""\s[-–—]\s""")

        /**
         * The "NN Years GRETCHEN:" anniversary banner ("15 Years GRETCHEN: BOTTICELLI BABY"), anchored
         * on "gretchen" so "Recycle: 15 Years FLEXOUT AUDIO" is intact.
         */
        private val SERIES_PREFIX = Regex("""^\d+\s+years\s+gretchen\s*:\s*""", RegexOption.IGNORE_CASE)

        /**
         * A room label before the room's crews: `Box 2: Bassism + Impulse Basskultur` (#1843). The
         * crews follow, joined with a padded [PADDED_PLUS]; production lineups hold no act with one.
         */
        private val ROOM_LABEL = Regex("""^box\s*\d+\s*:\s*""", RegexOption.IGNORE_CASE)

        /** A `+` with a space on each side: two acts on one line. A glued `+experience` tag is [TRAILING_PLUS_TAG]'s. */
        private val PADDED_PLUS = Regex("""\s+\+\s+""")

        /** A line of four words or more that ends a sentence with `.` or `?`. */
        private val NOTICE_SENTENCE = Regex("""\S+(?:\s+\S+){3,}[.?]""")

        /** A lineup line of this many words or more is prose (a note/blurb), not a performer name. */
        private const val PROSE_WORD_THRESHOLD = 10

        /**
         * A whole line that is a credit or note: "Hosted by …" / "Live Visuals by …", "Ersatztermin vom
         * …", a bare "+ (special) guests". Anchored at the line start.
         */
        private val DROP_LINE_PATTERN =
            Regex(
                """^(?:hosted\s+by\b|live\s+visuals?\b|ersatztermin\b|\+\s*(?:special\s+)?guests?\s*$)""",
                RegexOption.IGNORE_CASE
            )

        /**
         * A line carrying a scheduling note rather than an act ("verlegt vom Frannz", "verschoben auf
         * den 12.03."): [isProseNote] catches only the ten-word sentence form, so the terse form was
         * billed as support. Matched anywhere, since the note is written with and without a subject;
         * `ersatztermin` / `nachholtermin` are here as well as in [DROP_LINE_PATTERN].
         */
        private val SCHEDULE_NOTE_PATTERN =
            Regex(
                """\b(?:verlegt|verschoben|ersatztermin|nachholtermin)\b""",
                RegexOption.IGNORE_CASE
            )

        /**
         * A note that opens with a sold-out word: the badge `Ausverkauft`, the tail ` SOLD OUT`, the line
         * `Ausverkauft - keine Abendkasse`. Anchored at the start, so an act with the word later in its name is kept.
         */
        private val SOLD_OUT_NOTE =
            Regex("""^[\s\p{P}]*(?:ausverkauft|ausgebucht|sold[\s-]?out)(?!\p{L})""", RegexOption.IGNORE_CASE)

        /** A parenthesised instrument credit ("… (Bass), … (Drums)"), the signature of a band-member list line. */
        private val INSTRUMENT_CREDIT_PATTERN =
            Regex(
                """\((?:bass|keys|drums|guitar|gitarre|vocals?|voc|perc(?:ussion)?|synth|sax|trumpet|trompete|piano)\)""",
                RegexOption.IGNORE_CASE
            )

        /**
         * The "Opening DJ-Set by " or [SUPPORT_LABELS] prefix, optionally after "+". Two acts follow it as
         * `A & B` (#3579, #3747), so its remainder goes through [splitCreditList]; a `Show:` line does not.
         */
        private val LIST_CREDIT_PREFIX =
            Regex("""^\s*\+?\s*(?:opening\s+dj[\s-]?set\s+by\s+|(?:$SUPPORT_LABELS)\s*:\s*)""", RegexOption.IGNORE_CASE)

        /** A parenthesised annotation anywhere on a credit line: `(US)`, `(Papercup Rec./D/IT)`. */
        private val PARENS_ANNOTATION = Regex("""\s*\([^)]*\)""")

        /**
         * A leading role prefix: "Opening DJ-Set by " (literal "by"), or a [SUPPORT_LABELS] label or
         * "Show:" (colon required), each optionally preceded by "+".
         */
        private val CREDIT_PREFIX_PATTERN =
            Regex(
                """^\s*\+?\s*(?:opening\s+dj[\s-]?set\s+by\s+|(?:$SUPPORT_LABELS|show)\s*:\s*)""",
                RegexOption.IGNORE_CASE
            )
    }
}
