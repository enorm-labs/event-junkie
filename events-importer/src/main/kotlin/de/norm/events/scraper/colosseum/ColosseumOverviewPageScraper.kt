package de.norm.events.scraper.colosseum

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WIX_REGISTRATION_TICKETS
import de.norm.events.scraper.WixEventsWarmupData
import de.norm.events.scraper.billsMarket
import de.norm.events.scraper.buildArtistList
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.colosseum.ColosseumOverviewPageScraper.Companion.CINEMA_AS_PLACE
import de.norm.events.scraper.colosseum.ColosseumOverviewPageScraper.Companion.VENUE_FORMATS
import de.norm.events.scraper.extractSupportFromSubtitle
import de.norm.events.scraper.inferUnmarkedTitleType
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.isWixCheckoutOpen
import de.norm.events.scraper.mapWixEventStatus
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.parseWixSchedule
import de.norm.events.scraper.parseWixTicketPrice
import de.norm.events.scraper.resolveUrl
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.stripAcademicTitle
import de.norm.events.scraper.wixFitImage
import de.norm.events.scraper.wixPriceRangeNote
import de.norm.events.scraper.wixSoldOut
import de.norm.events.scraper.wixTicketing
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import tools.jackson.databind.JsonNode

/**
 * Pure parser for Colosseum's Wix Events programme page (`/event`).
 *
 * Every field comes from the embedded `wix-warmup-data` JSON (see [WixEventsWarmupData]) — the
 * rendered cards are never read. The payload carries every event, its listing time, a price and
 * the sold-out flag; [ColosseumDetailPageScraper] replaces the times and the price with the event
 * page's own (#1684, #1954). The event `slug` yields the canonical [ScrapedEvent.sourceUrl] and
 * the stable [ScrapedEvent.sourceId]. The detail path `/details-registrierung/<slug>` is a
 * constant: the payload's `siteSettings.detailsPagePath` says `"details"`, not the live path.
 *
 * **`registration.ticketing` lies for externally ticketed events.** Three of the eighteen live
 * events sell through a promoter's shop (`registration.type == 3`); Wix still emits a
 * `ticketing` node for them and — with no Wix ticket definitions — reports `"soldOut": true`
 * while the page renders a working "Tickets kaufen" button. The block is read only when Wix
 * itself sells the tickets ([WIX_REGISTRATION_TICKETS]). The ticket URL is the external shop,
 * or the event's own page, where an open Wix sale has its checkout.
 *
 * [buildArtistList] bills a title only when it names a `with special guest` (event 12025): a Colosseum title is as often an event
 * name ("Investment", "Das Betreute Singen September") as a performer's, so minting every title would create artists that are not
 * people. A subtitle that opens with the title, or names a tour, makes that title one act ([subtitleAct], [tourAct]).
 *
 * Typing: [VENUE_FORMATS] first, then a sing-along named in the title ([SING_ALONG_TITLE]), then
 * [inferUnmarkedTitleType] over title and subtitle with [CINEMA_AS_PLACE] removed, else `OTHER` —
 * the house publishes no category (`categories` is empty on every event), and `CONCERT` would be
 * wrong for a talks-and-readings room. A talk is a `READING` (EVENT_SCOPE.md §2). The event's own
 * page can still type an `OTHER` night ([ColosseumDetailPageScraper]).
 *
 * @see COLOSSEUM_LIMITATIONS for what the house does not publish.
 * @see ColosseumWebsiteImporter for the HTTP fetch orchestrator.
 */
class ColosseumOverviewPageScraper {
    private val logger = KotlinLogging.logger {}

    /**
     * Parses all events from the programme page's embedded Wix warmup payload, one per listed event.
     *
     * @param baseUrl the URL the document was fetched from, for the `/details-registrierung/<slug>` URLs.
     */
    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> {
        val events = WixEventsWarmupData.events(document, EventSource.COLOSSEUM) ?: return emptyList()
        return events.parseListing(logger, "Colosseum event") { node ->
            parseEvent(node, baseUrl)
        }
    }

    private fun parseEvent(
        node: JsonNode,
        baseUrl: String
    ): ScrapedEvent? {
        val slug = node.stringOrNull("slug")
        if (slug == null) {
            logger.warn { "Colosseum event has no slug, skipping" }
            return null
        }
        val cleanedTitle = node.stringOrNull("title")?.let { cleanEventTitle(it) }
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Colosseum event '$slug' has no title, skipping" }
            return null
        }
        // A market is out of scope (EVENT_SCOPE.md §3.2): the design Christmas market (#4585).
        if (billsMarket(title)) {
            logger.info { "Skipping Colosseum event '$slug': a market, out of scope" }
            return null
        }
        // No detail page is fetched, so an event without a resolvable startDate has no second chance
        // at a date — drop it rather than persist a sentinel.
        val schedule = parseWixSchedule(node.path("scheduling").path("config"))
        val eventDate = schedule.date
        if (eventDate == null) {
            logger.warn { "Colosseum event '$slug' has no parseable start date, skipping" }
            return null
        }

        // Wix's `description` is the one-line strapline under the title ("mit Thomas Schaaf &
        // Freunden", "CEO, Wirtschaftsmanager, Aufsichtsrat") — a subtitle, not a description.
        val subtitle = node.stringOrNull("description")
        val registration = node.path("registration")
        val ticketing = registration.wixTicketing()
        val eventPage = resolveUrl(baseUrl, "$DETAILS_PATH$slug")
        return ScrapedEvent(
            title = title,
            subtitle = subtitle,
            eventType = eventType(title, subtitle),
            eventDate = eventDate,
            startTime = schedule.startTime,
            endDate = schedule.endDate,
            endTime = schedule.endTime,
            imageUrl = node.path("mainImage").stringOrNull("url")?.let(::wixFitImage),
            sourceUrl = eventPage,
            sourceId = "${EventSource.COLOSSEUM.sourceIdPrefix}$slug",
            ticketUrl =
                registration.path("external").stringOrNull("registration")
                    ?: eventPage.takeIf { registration.isWixCheckoutOpen() },
            pricePresale = ticketing?.let { parseWixTicketPrice(it.path("lowestTicketPrice")) },
            priceNote = ticketing?.let { wixPriceRangeNote(it) },
            soldOut = registration.wixSoldOut() || cleanedTitle.soldOut,
            status = mapWixEventStatus(node.path("status")),
            artists =
                hostedTalkBill(title, subtitle)
                    ?: titleGuestBill(title)?.let { (acts, guest) -> buildArtistList(acts, listOf(guest)) }
                    ?: buildArtistList(title, extractSupportFromSubtitle(subtitle))
                        .ifEmpty { subtitleAct(title, subtitle) }
                        .ifEmpty { tourAct(title, subtitle) }
        )
    }

    /** The title as the act when the subtitle names a tour, `TOUR - „Der Spuk, der uns verbindet“` under `Das Paradies` (event 17147). */
    private fun tourAct(
        title: String,
        subtitle: String?
    ): List<ScrapedArtist> {
        val name = title.trim().takeIf { subtitle != null && TOUR.containsMatchIn(subtitle) && !isNonArtistName(it) } ?: return emptyList()
        return listOf(ScrapedArtist(name = name, role = ArtistRole.HEADLINER, titleDerived = true))
    }

    /**
     * The act a subtitle opens with when it repeats the title, `Bombargo kommen nach Berlin …` under `BOMBARGO` (event 15856):
     * a title the house writes in capitals is a name when the strapline uses it as one. The subtitle's spelling wins.
     */
    private fun subtitleAct(
        title: String,
        subtitle: String?
    ): List<ScrapedArtist> {
        val head = title.trim()
        val text = subtitle?.trim().orEmpty()
        val opensWithTitle = text.length > head.length && text.startsWith(head, ignoreCase = true) && !text[head.length].isLetter()
        val name = text.take(head.length).takeIf { opensWithTitle && !isNonArtistName(it) } ?: return emptyList()
        return listOf(ScrapedArtist(name = name, role = ArtistRole.HEADLINER, titleDerived = true))
    }

    /**
     * A talk's guest and host, from a [GYSI_GUEST] title or a [GUEST_OF_HOST] subtitle; else `null`. Both are top-billed: a host
     * does not open for the guest, as a support act does (events 15808, 15809). Distel bills its `zu Gast bei` talks the same way.
     */
    private fun hostedTalkBill(
        title: String,
        subtitle: String?
    ): List<ScrapedArtist>? {
        val (guest, host) =
            GYSI_GUEST.matchEntire(title.trim())?.let { it.groupValues[1] to GYSI }
                ?: subtitle?.let { GUEST_OF_HOST.matchEntire(it.trim()) }?.let { it.groupValues[1] to it.groupValues[2] }
                ?: return null
        return listOf(guest, host).map { ScrapedArtist(name = stripAcademicTitle(it), role = ArtistRole.HEADLINER) }
    }

    /** A `<acts> with special guest <guest>` title split into its two halves, or `null` without the marker. */
    private fun titleGuestBill(title: String): Pair<String, String>? {
        val marker = SPECIAL_GUEST_MARKER.find(title) ?: return null
        val acts = title.substring(0, marker.range.first).trim()
        val guest = title.substring(marker.range.last + 1).trim()
        return (acts to guest).takeIf { acts.isNotEmpty() && guest.isNotEmpty() }
    }

    private fun eventType(
        title: String,
        subtitle: String?
    ): String {
        val text = listOfNotNull(title, subtitle).joinToString(" ")
        return VENUE_FORMATS.entries.firstOrNull { (cue, _) -> cue.containsMatchIn(text) }?.value
            ?: EventType.CONCERT.name.takeIf { SING_ALONG_TITLE.containsMatchIn(title) }
            ?: inferUnmarkedTitleType(CINEMA_AS_PLACE.replace(text, ""))
    }

    private companion object {
        /** A tour named in a subtitle: `TOUR - …`, `World Tour 2027`. */
        private val TOUR = Regex("""\btour\b""", RegexOption.IGNORE_CASE)

        /** The title's own support billing, `Peter Broderick & The Winterage Men with special guest Marlais`. */
        private val SPECIAL_GUEST_MARKER = Regex("""\s+(?:with|mit)\s+special\s+guests?:?\s+""", RegexOption.IGNORE_CASE)

        /** `Gysis Begegnungen mit … Eva Mattes`: the guest and the host Gregor Gysi head the bill. */
        private val GYSI_GUEST = Regex("""Gysis\s+Begegnungen\s+mit\s*(?:…|\.{3})?\s*(\S.*)""", RegexOption.IGNORE_CASE)

        private const val GYSI = "Gregor Gysi"

        /**
         * `Hanns Zischler zu Gast bei Gregor Gysi`, the strapline of `MISSVERSTEHEN SIE MICH RICHTIG`. A topic after a bar
         * is not the host's name: `… zu Gast bei Gregor Gysi | Antifaschistische Wirtschaftspolitik` (event 17780).
         */
        private val GUEST_OF_HOST = Regex("""(\S.*?)\s+zu\s+Gast\s+bei\s+(\S.*?)(?:\s+\|.*)?""", RegexOption.IGNORE_CASE)

        /** Path prefix of a Colosseum event's own page, e.g. `/details-registrierung/irvine-welsh-live`. */
        private const val DETAILS_PATH = "/details-registrierung/"

        /**
         * Formats this house names in its own words that the shared classifier misses: a film night as
         * "… - Film: <title>" or its "Kinoevents" series, a book launch as a "Buchpremiere" or a
         * "Roman" or "Buch" presented, a "Lesung", and podcasts recorded on stage before an audience —
         * a staged show. Checked before [inferUnmarkedTitleType], first match wins.
         *
         * The screening cues come first on purpose: a film night is regularly *presented by* a
         * podcast ("… Kinoevents 2026, presented by … Podcast & ByteFM"), and what the audience watches
         * decides the type, not who hosts it. The book cues come before the shared cues, which would
         * read the building's "Kino" first (#2562). `roman` and `buch` match as whole words, so
         * "Romantik" and "Tagebuch" stay untyped; `buchpremiere` and `lesung` match inside a compound
         * ("Kinderbuchpremiere"). A talk is a reading: `themondaytalks`, `Gysis Begegnungen`.
         */
        private val VENUE_FORMATS: Map<Regex, String> =
            linkedMapOf(
                Regex("""film:|kinoevent""", RegexOption.IGNORE_CASE) to EventType.SCREENING.name,
                Regex("""buchpremiere|lesung|(?<!\p{L})(?:roman|buch)(?!\p{L})""", RegexOption.IGNORE_CASE) to EventType.READING.name,
                Regex("""podcast""", RegexOption.IGNORE_CASE) to EventType.SHOW.name,
                Regex("""talks?(?!\p{L})|begegnungen""", RegexOption.IGNORE_CASE) to EventType.READING.name
            )

        /**
         * A sing-along in the title, "Das Betreute Singen Oktober": the house band plays and the room
         * sings. Title only, because the house clones the strapline "… und singen sie gemeinsam" onto
         * other nights.
         */
        private val SING_ALONG_TITLE = Regex("""(?<!\p{L})singen(?!\p{L})""", RegexOption.IGNORE_CASE)

        /**
         * The house itself, named as a place: "im historischen Berliner Kino". Every event here is in a
         * former cinema, so the word says where, not what; a film night carries a [VENUE_FORMATS] cue.
         */
        private val CINEMA_AS_PLACE = Regex("""\bim\s+(?:\p{L}+\s+){0,3}kino\b""", RegexOption.IGNORE_CASE)
    }
}
