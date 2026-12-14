package de.norm.events.scraper.acudmachtneu

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.DOORS_LABELS
import de.norm.events.scraper.LINE_UP_WORD
import de.norm.events.scraper.START_LABELS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.UNRESOLVED_EVENT_DATE
import de.norm.events.scraper.backToBackParts
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.firstUnpaired
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.labelledClock
import de.norm.events.scraper.mapText
import de.norm.events.scraper.parseClock
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.time.LocalTime

/**
 * Pure parser for one ACUD event page. The header line names the room and one time, `ACUD CLUB 20h → Concert`. The
 * text below repeats the facts in free form: a labelled `Start:` there wins over the header's time, which is sometimes
 * the doors time. `Doors:`, `Entrance:`, `Tickets: 16E`, `Club tickets:` and `FREE ENTRY` or `Free entrance` lines, also after a `•` bullet, a ticket
 * link after `Presale:`, `Ticketing` or `presale link:`, or one that reads `PRESALE ONLY`, a plain-text URL after `Presale:`, and a
 * `Line up` or `// dj:` paragraph are read where present. A price line with two amounts is kept as the note.
 * `PRESALE ONLY` makes the entrance amount a presale price, and the amount lines below it the note.
 * The paragraph names one act per line, or a festival's acts on one line between
 * slashes (`ABIGAIL TOLL / ACTIVEMIRROR /CALVIN LOVE`). A heading can carry a qualifier, `Lineup (A-Z):`, and an act its
 * crew in brackets, `Hayaku [astral.lab]`: the name is billed without either.
 *
 * The text stays plain on purpose (#6023): its bold is layout, a date line (`**SUN 6.12, 17H ACUD Club**`) and the
 * evening's name at the head of the text (`**Every story burns, like fire**. An evening of storytelling …`).
 */
class AcudMachtNeuEventPageScraper {
    fun scrape(
        document: Document,
        sourceUrl: String
    ): ScrapedEvent? {
        val article = document.selectFirst("article.event-article") ?: return null
        val title = article.selectFirst("h1.t-title-header--event")?.text().blankToNull() ?: return null
        val header =
            HEADER.find(
                article
                    .selectFirst(".t-margin-header--t2")
                    ?.text()
                    ?.replace(' ', ' ')
                    .orEmpty()
            )
        val content = article.selectFirst(".event-article__content")
        val text = content?.let { htmlParagraphText(it.html()) }
        val lines = text?.lines().orEmpty().map { it.replaceFirst(BULLET, "") }
        val startTime = lines.firstNotNullOfOrNull { labelledClock(it, START_LABELS) } ?: header?.let(::headerTime)
        val entranceLine = lines.indexOfFirst { labelledPrice(it) != null }
        val entrance = lines.getOrNull(entranceLine)?.let(::labelledPrice) ?: lines.firstOrNull { FREE_ENTRY.containsMatchIn(it) }?.trim()
        val amount = euroAmounts(entrance).singleOrNull()?.takeUnless { RANGE.containsMatchIn(entrance.orEmpty()) }
        val presaleOnly = amount != null && lines.any { PRESALE_ONLY.containsMatchIn(it) }
        return ScrapedEvent(
            title = title,
            description = text,
            eventDate = UNRESOLVED_EVENT_DATE,
            startTime = startTime,
            doorsTime = lines.firstNotNullOfOrNull { labelledClock(it, DOORS_LABELS) }?.takeIf { it != startTime },
            room = header?.groupValues?.get(1)?.let(::roomName),
            imageUrl = article.selectFirst(".event-article__figure img[src]")?.absUrl("src").blankToNull(),
            ticketUrl = content?.let { ticketUrl(it, lines) },
            priceBoxOffice = amount.takeUnless { presaleOnly },
            pricePresale = amount.takeIf { presaleOnly },
            priceNote = if (amount == null) entrance else lowerTiers(lines, entranceLine).takeIf { presaleOnly },
            sourceUrl = sourceUrl,
            sourceId = acudMachtNeuSourceId(sourceUrl),
            artists = content?.let(::lineUp).orEmpty()
        )
    }

    /**
     * The text after `Entrance:` or `Entrance fee:`, or after `Tickets:` or `Price at the door` when it holds an amount, since
     * `Tickets:` also heads a shop link, or the amount before `at the door` (`28e at the door`). `16E` and `28e` are the
     * venue's spellings of `16 €` and `28 €`.
     */
    private fun labelledPrice(line: String): String? {
        val text = line.replace(LETTER_E_EURO, "$1 €")
        return ENTRANCE
            .find(text)
            ?.groupValues
            ?.get(1)
            .blankToNull()
            ?: DOOR_PRICE
                .find(text)
                ?.groupValues
                ?.get(1)
                ?.takeIf { euroAmounts(it).isNotEmpty() }
                ?.trim()
            ?: AMOUNT_AT_THE_DOOR
                .find(text)
                ?.groupValues
                ?.get(1)
                ?.takeIf { euroAmounts(it).isNotEmpty() }
    }

    /** The amount lines right below the entrance line, `10 € ballroom community (limited)`, kept as the venue wrote them. */
    private fun lowerTiers(
        lines: List<String>,
        entranceLine: Int
    ): String? =
        lines
            .drop(entranceLine + 1)
            .takeIf { entranceLine >= 0 }
            .orEmpty()
            .takeWhile { euroAmounts(it.replace(LETTER_E_EURO, "$1 €")).isNotEmpty() }
            .joinToString("\n") { it.trim() }
            .blankToNull()

    private fun headerTime(match: MatchResult): LocalTime? {
        val (_, hour, minute) = match.destructured
        return parseClock("$hour:${minute.ifEmpty { "00" }}")
    }

    /** `ACUD CLUB` is the Club, `ACUD GALERIE` the Galerie, as the site's Spaces menu names them. */
    private fun roomName(raw: String): String? =
        raw
            .replace(ACUD_PREFIX, "")
            .blankToNull()
            ?.lowercase()
            ?.replaceFirstChar { it.uppercase() }

    /**
     * The first link whose label just before it names a presale or tickets: `Presale: <a>`, `Ticketing<br><a>`,
     * `Resident Advisor ticket link: <a>`. Failing that, the first link that is itself the label: `<a>PRESALE ONLY</a>`.
     * Failing that, a URL the page writes as plain text after such a label, `Presale: https://luma.com/…` (#6368). The
     * line-up's plain URLs follow an act's name, not a label, so they stay out.
     */
    private fun ticketUrl(
        content: Element,
        lines: List<String>
    ): String? {
        val links = content.select("a[href]")
        val link =
            links.firstOrNull { link -> textBefore(link)?.let { TICKET_LABEL.containsMatchIn(it) } == true }
                ?: links.firstOrNull { TICKET_LINK_TEXT.matches(it.text().trim()) }
        return link?.absUrl("href").blankToNull() ?: lines.firstNotNullOfOrNull(::plainTicketUrl)
    }

    private fun plainTicketUrl(line: String): String? {
        val url = PLAIN_URL.find(line) ?: return null
        return url.value.takeIf { TICKET_LABEL.containsMatchIn(line.substring(0, url.range.first)) }
    }

    private fun textBefore(link: Element): String? {
        var node: Node? = link.previousSibling()
        while (node != null && node.isSpacing()) node = node.previousSibling()
        return when (node) {
            is TextNode -> node.text()
            is Element -> node.text()
            else -> null
        }
    }

    /** Blank text or a line break between a label and its link. */
    private fun Node.isSpacing(): Boolean = (this is TextNode && isBlank) || (this is Element && normalName() == "br")

    /**
     * The acts of the paragraph headed `Line up` or `LINE UP`, then the DJs of one headed `// dj:`. `Name – Track` bills the
     * name, `Name [crew]` the name. A `// mc:` or `// judges:` paragraph stays prose: no [ArtistRole] fits a host or a judge.
     */
    private fun lineUp(content: Element): List<ScrapedArtist> =
        (acts(content, LINE_UP, ArtistRole.HEADLINER) + acts(content, DJ_BLOCK, ArtistRole.DJ)).distinctBy { it.name.lowercase() }

    private fun acts(
        content: Element,
        heading: Regex,
        role: ArtistRole
    ): List<ScrapedArtist> {
        val paragraph = content.select("p").firstOrNull { heading.containsMatchIn(it.text()) } ?: return emptyList()
        return htmlParagraphText(paragraph.html())
            .orEmpty()
            .lines()
            .dropWhile { !heading.containsMatchIn(it) }
            .map { it.replace(heading, "") }
            .flatMap { it.split(SLASH_SEPARATOR) }
            .map { it.split(TRACK_TAIL, limit = 2).first() }
            .flatMap { slot ->
                backToBackParts(slot)
                    .map { part -> part.mapText { it.replace(CREW_TAG, "") } }
                    .filter { it.text.isNotBlank() && !isNonArtistName(it.text) }
                    .firstUnpaired()
            }.map { ScrapedArtist(name = it.text, role = role, b2bWithPrevious = it.b2bWithPrevious) }
    }

    private companion object {
        /** `ACUD CLUB 20h → …`: the room, then the hour. */
        val HEADER = Regex("""^\s*(.*?)\s*(\d{1,2})(?:[:.](\d{2}))?\s*h\b""", RegexOption.IGNORE_CASE)

        val ACUD_PREFIX = Regex("""^\s*acud\s*""", RegexOption.IGNORE_CASE)

        val ENTRANCE = Regex("""^\s*(?:entrance(?:\s+fee)?|eintritt)\s*:\s*(.*)$""", RegexOption.IGNORE_CASE)

        /** `Tickets:`, or one word before it that is not a presale's (`Club tickets:`), or `Price at the door`. */
        val DOOR_PRICE =
            Regex(
                """^\s*(?:(?:(?!presale|vorverkauf|vvk)\p{L}+\s+)?tickets?\s*:|price at the door(?:\s+(?:will be|is))?\s*:?)\s*(.*)$""",
                RegexOption.IGNORE_CASE
            )

        /** A list bullet before a line's label, `• Club tickets:`; a hyphen or star only with a space after it. */
        val BULLET = Regex("""^\s*(?:•\s*|[-*–]\s+)""")

        /** A URL up to the next space, without a sentence's closing `.`, `,`, `;` or `)`. */
        val PLAIN_URL = Regex("""https?://\S*[^\s.,;)]""")

        /** An amount, or a sliding scale, just before `at the door`. */
        val AMOUNT_AT_THE_DOOR =
            Regex("""((?:\d+(?:[.,]\d{1,2})?\s*[-–]\s*)?(?:€\s*)?\d+(?:[.,]\d{1,2})?\s*€?)\s+at the door\b""", RegexOption.IGNORE_CASE)

        /** `16E` or `28e`, but not the `E` that starts a word (`3 Ebenen`, `2026 E-Werk`). */
        val LETTER_E_EURO = Regex("""(\d)\s?[eE](?![\p{L}\d-])""")

        val FREE_ENTRY = Regex("""^\s*(?:free entry|free entrance|free admission|eintritt frei)\b""", RegexOption.IGNORE_CASE)

        /** `15 - 18 €` is a sliding scale, kept as the venue wrote it. */
        val RANGE = Regex("""\d\s*[-–]\s*\d""")

        val TICKET_LABEL = Regex("""(?:presale|vorverkauf|vvk|tickets?|ticketing)(?:\s+link)?\s*:?\s*$""", RegexOption.IGNORE_CASE)

        /** A link that reads as nothing but a ticket word; `Tickets und Infos` is prose, not a label. */
        val TICKET_LINK_TEXT = Regex("""(?:presale(?:\s+only)?|tickets?|vorverkauf|vvk)""", RegexOption.IGNORE_CASE)

        /** A qualifier in brackets, `Lineup (A-Z):`, only before a colon or the line's end, so `Line up (band) X` keeps its act. */
        val LINE_UP = Regex("""^\s*$LINE_UP_WORD\s*(?:\([^()]*\)\s*(?::|$)|:)?\s*""", RegexOption.IGNORE_CASE)

        /** `// dj:` or `// djs:` heading the DJs, the way the venue heads `// mc:` and `// judges:` too. */
        val DJ_BLOCK = Regex("""^\s*//\s*djs?\s*:\s*""", RegexOption.IGNORE_CASE)

        /** The page's word that no door sale exists, as a ticket link's text or in a line. */
        val PRESALE_ONLY = Regex("""\bpresale\s+only\b""", RegexOption.IGNORE_CASE)

        /** One trailing `[crew]` after a space; a name that is all brackets, or `Name[x]`, stays. */
        val CREW_TAG = Regex("""(?<=\S)\s+\[[^\[\]]*]\s*$""")

        val TRACK_TAIL = Regex("""\s+[–—-]\s+""")

        /** A slash with a space on at least one side; a bare one stays inside a name (`AC/DC`). */
        val SLASH_SEPARATOR = Regex("""\s+/\s*|/\s+""")
    }
}
