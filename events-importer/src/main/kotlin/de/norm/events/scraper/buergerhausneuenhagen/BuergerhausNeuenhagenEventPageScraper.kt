package de.norm.events.scraper.buergerhausneuenhagen

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.genretag.GENRE_SYNONYMS
import de.norm.events.genretag.lookupKey
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.hasProductionWord
import de.norm.events.scraper.isNonArtistName
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Reads an event's own page for the text, the promoter, the ticket shop and the full-size image.
 *
 * - The page prints no price field. A free night says `Eintritt: kostenlos` in its text, and that line marks it free.
 * - `Veranstalter` names the promoter. The house and the municipality run many nights, and neither is a promoter.
 * - The links box lists the ticket shops (`Kartenvorverkauf: Reservix`) and the house's own page of box offices.
 * - A show for children says so in its title or text (`empfohlen für Kinder ab 3`, `Kita- und Vorschulkinder`), or is a
 *   `Puppentheater`.
 *
 * The page's JSON-LD repeats the listing's date and clock, and its `location` is empty, so it is not read.
 *
 * Null when the page holds no event.
 */
class BuergerhausNeuenhagenEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val content = document.selectFirst(CONTENT) ?: return null
        val description = content.selectFirst(DESCRIPTION)?.descriptionText().blankToNull()
        val entry = description?.let { ENTRY_LINE.find(it)?.value }
        val enriched =
            event.copy(
                description = description ?: event.description,
                imageUrl = content.httpUrl(IMAGE, "href") ?: event.imageUrl,
                ticketUrl = ticketUrlOf(content) ?: event.ticketUrl,
                free = event.free || hasFreeEntryPhrase(entry) || entry?.let(FREE_OF_CHARGE::containsMatchIn) == true,
                promoters = listOfNotNull(promoterOf(content)),
                artists = artistsOf(event, description)
            )
        return enriched.forChildrenIf(
            childrensShowPhrase(event.title, description) ?: KITA.find(description.orEmpty())?.value ?: PUPPET_SHOW.find(event.title)?.value
        )
    }

    /**
     * A party bills its DJs ([djsOf]), and a text that names its ensemble bills that: `mit dem REINHARD LAKOMY-Ensemble`
     * (#6527). A children's concert its text plays with puppets bills nobody, because its title names a puppet
     * (`Pittiplatsch im Zauberwald`, "mit den bekannten DDR-Fernsehpuppen").
     */
    private fun artistsOf(
        event: ScrapedEvent,
        description: String?
    ): List<ScrapedArtist> =
        when {
            event.eventType == EventType.PARTY.name -> {
                djsOf(event.title, description)
            }

            else -> {
                ensembleOf(description)?.let(::listOf) ?: when {
                    event.eventType != EventType.CONCERT.name -> buildArtistsForEventType(event.title, null, event.eventType, description)
                    playedByPuppets(event.title, description) -> emptyList()
                    else -> concertActsOf(event, description)
                }
            }
        }

    /**
     * A concert bills `ACT - tour name` or `ACT: programme`, so the act is cut off at the first dash or colon. A tribute
     * names its band last (`FOREVER QUEEN - performed by Queen Alive`, `Die Udo Lindenberg Tribute Show - Panik Power Band`),
     * and a night of the house itself bills nobody. So does a head that is a genre (`K-Pop Live!`), or the idol a tribute
     * text honours: `ABBA - The Concert` ("ABBA-Tribute-Shows"), `TINA - The Rock Legend` ("Tina Turner"), #6503. So does a
     * touring production ([namesAProduction], #6527). A text that lists a band's musicians with their instruments bills
     * none of them: they are members, not acts (#6520).
     */
    private fun concertActsOf(
        event: ScrapedEvent,
        description: String?
    ): List<ScrapedArtist> {
        val named =
            NAMED_ACT
                .find(event.title)
                ?.groupValues
                ?.get(1)
                ?.trim()
        val parts = (named ?: event.title.replace(CONCERT_SUFFIX, "")).split(ACT_SEPARATOR, limit = 2)
        val band = parts.getOrNull(1)?.trim()?.takeIf { TRIBUTE_HEAD.containsMatchIn(parts[0]) }
        val act = band ?: parts[0].trim()
        if (HOUSE.containsMatchIn(act)) return emptyList()
        if (named == null && band == null && namesAProduction(act, parts.getOrNull(1))) return emptyList()
        val artists = buildArtistsForEventType(act, if (band == null) parts.getOrNull(1)?.trim() else null, event.eventType, description)
        val genreForName = artists.any { lookupKey(it.name) in GENRE_SYNONYMS }
        return if (genreForName || honoursIdol(act, description)) emptyList() else artists
    }

    /**
     * The main act a party title bills after `mit` (`DANCE DELUXE mit DJ Thomas Lizzara`), then the warm-up its text names
     * (`einem Warm-Up von DJ RIC´OH!`). The flyer prints the same as `MAIN-ACT:` and `WARM-UP:` (#6520).
     */
    private fun djsOf(
        title: String,
        description: String?
    ): List<ScrapedArtist> {
        val main = TITLE_DJ.findAll(title).map { ScrapedArtist(it.groupValues[1].trim(), ArtistRole.HEADLINER, titleDerived = true) }
        val warmUp = WARM_UP_DJ.findAll(description.orEmpty()).map { ScrapedArtist(it.groupValues[1].trim(), ArtistRole.SUPPORT) }
        return (main + warmUp).filterNot { isNonArtistName(it.name) }.distinctBy { it.name.lowercase() }.toList()
    }

    /**
     * Whether a title names a touring production, by a shared production word ([hasProductionWord]) in its [head]
     * (`Magic Gregorian Night`) or its [tail] (`Viva Frida – Eine musikalische Hommage`). In the tail a `Show` or a
     * `Tribute` says whose music a band plays (`The Cashbags - The Johnny Cash Show`, `We Salute You - World's biggest
     * Tribute to AC/DC`), so there only the other words count.
     */
    private fun namesAProduction(
        head: String,
        tail: String?
    ): Boolean = hasProductionWord(head) || tail?.let { hasProductionWord(it.replace(IDOL_SHOW, "")) } == true

    /** The ensemble a text names after `mit dem`, de-shouted: `Reinhard Lakomy-Ensemble`. */
    private fun ensembleOf(description: String?): ScrapedArtist? =
        description
            ?.let { ENSEMBLE.find(it) }
            ?.let { ScrapedArtist(deshout(it.groupValues[1]), ArtistRole.HEADLINER) }

    private fun playedByPuppets(
        title: String,
        description: String?
    ): Boolean = description != null && PUPPETS.containsMatchIn(description) && childrensShowPhrase(title, description) != null

    /** A tribute text that writes [head] as part of the honoured artist's name: `ABBA-Tribute-Shows`, `Tina Turner`. */
    private fun honoursIdol(
        head: String,
        description: String?
    ): Boolean {
        if (description == null || !TRIBUTE_TEXT.containsMatchIn(description)) return false
        val name = Regex.escape(head)
        return Regex("""(?i:$name)-Tribute|(?i:$name)\s+\p{Lu}\p{Ll}+""").containsMatchIn(description)
    }

    private fun ticketUrlOf(content: Element): String? =
        content
            .select(LINK)
            .firstOrNull { SHOP_LINK.containsMatchIn(it.text()) }
            ?.absUrl("href")
            ?.takeIf { it.startsWith("http") }

    private fun promoterOf(content: Element): String? =
        content
            .selectFirst(ORGANIZER)
            ?.text()
            .blankToNull()
            ?.takeUnless { HOUSE.containsMatchIn(it) }

    private fun Element.httpUrl(
        selector: String,
        attribute: String
    ): String? = selectFirst(selector)?.absUrl(attribute)?.takeIf { it.startsWith("http") }

    private companion object {
        const val CONTENT = "#single-view-1"
        const val DESCRIPTION = "#modern-view-image + div"
        const val IMAGE = "#modern-view-image a[href]"
        const val ORGANIZER = "p.single-view-1-organizer"
        const val LINK = "li.single-view-1-link a[href]"

        val SHOP_LINK = Regex("""^Kartenvorverkauf\b|\bTickets?\b""", RegexOption.IGNORE_CASE)
        val HOUSE = Regex("""B(?:ü|ue)rgerhaus|Gemeinde Neuenhagen""", RegexOption.IGNORE_CASE)

        /** `Eintritt: kostenlos`, the house's words for free entry, which the shared phrase does not read. */
        val FREE_OF_CHARGE = Regex("""^Eintritt\s*:?\s*(?:kostenlos|kostenfrei)\b""", RegexOption.IGNORE_CASE)
        val ENTRY_LINE = Regex("""Eintritt\s*:?[^\n]*""", RegexOption.IGNORE_CASE)

        /** A Kasper show bills itself `für Groß und Klein`, which names no age; the puppet theatre plays for children. */
        val PUPPET_SHOW = Regex("""\bPuppentheater\b""", RegexOption.IGNORE_CASE)
        val KITA = Regex("""\bKita-\s+und\s+Vorschulkinder\b|\bKitakinder\b""", RegexOption.IGNORE_CASE)

        /** The words with which a text calls the night a tribute: `Tribute-Show`, `Tribute Show`, `Tribute-Event`. */
        val TRIBUTE_TEXT = Regex("""\bTribute[\s-](?:Show|Event)""", RegexOption.IGNORE_CASE)

        /** A head that names the show, not the band: `Die Udo Lindenberg Tribute Show` (event 17999). */
        val TRIBUTE_HEAD = Regex("""\bTribute\b""", RegexOption.IGNORE_CASE)
        val IDOL_SHOW = Regex("""\b(?:Show|Tribute)\b""", RegexOption.IGNORE_CASE)
        val ENSEMBLE = Regex("""\b[Mm]it dem\s+(\p{Lu}[\p{L}.' ]*?-Ensemble)\b""")
        val PUPPETS = Regex("""\p{L}*[Pp]uppen\b""")
        val CONCERT_SUFFIX = Regex("""\s+[-–]\s+Konzert$""", RegexOption.IGNORE_CASE)
        val ACT_SEPARATOR = Regex("""\s+[-–]\s+|:\s+""")

        /** A DJ name runs to `und`, a comma, `!` or the line end. */
        const val DJ_NAME = """(DJ\s+[^,!\n]+?)(?=\s+und\b|[,!\n]|$)"""
        val TITLE_DJ = Regex("""\bmit\s+""" + DJ_NAME)
        val WARM_UP_DJ = Regex("""\bWarm-?Up(?:\s+von|\s*:)\s+""" + DJ_NAME, RegexOption.IGNORE_CASE)
        val NAMED_ACT = Regex("""(?:performed by|präsentiert von|Konzert mit|Spezial mit(?: den| der| dem)?)\s+([^"“”„]+)""", RegexOption.IGNORE_CASE)
    }
}
