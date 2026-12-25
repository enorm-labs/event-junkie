package de.norm.events.scraper.bkatheater

import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.htmlParagraphText
import de.norm.events.scraper.ogImageUrl
import org.jsoup.nodes.Document
import java.time.Duration

/** What a BKA Theater production page adds to its performances: the text, how long before the start the doors open, free entry and the image. */
data class BkaTheaterProduction(
    val description: String?,
    val doorsLead: Duration?,
    val free: Boolean = false,
    val imageUrl: String? = null
)

/**
 * Pure HTML parser for a BKA Theater production page (`/prg/<pid>`), which all performances of the
 * production share. The text is the block under the next-date box, the folded "mehr lesen"
 * part included, one line per paragraph or `<br>`; some paragraphs are bare text between `<p>`
 * elements. The ticket note under the dates says `Der Einlass beginnt 1 Stunde vor Veranstaltungsbeginn`,
 * and on a free production `Der Eintritt ist frei.` (#5237). Every note grants the companion of a
 * "B" pass holder free entry, so a paragraph about the `Begleitperson` is no free signal.
 *
 * The text stays plain on purpose (#6023): its only bold is layout, each name in a credit line (`**Sigrid Grajek** Gesang`).
 *
 * The image is the page's `og:image`, under `/bilder/`. The listing's image is under `/bilder/cache/`, which `robots.txt`
 * disallows, and its file name does not map back: `gastroslam2023-logo-rgb-orig.jpg` is `GastroSlam2023_Logo_RGB.jpg` (#7326).
 */
class BkaTheaterProductionPageScraper {
    fun scrape(document: Document): BkaTheaterProduction {
        val body = document.selectFirst(".bka-container-right .bka-termin-box ~ div")?.clone()
        body?.select(".accordionHeader")?.remove()
        val text =
            htmlParagraphText(body?.html())
                ?.lines()
                ?.filterNot { LINK_ONLY.matches(it) }
                .orEmpty()
        return BkaTheaterProduction(
            description = text.joinToString("\n").replace(BLANK_RUN, "\n\n").blankToNull(),
            doorsLead = DOORS_LEAD.find(document.text())?.let(::toDuration),
            free = hasFreeEntryPhrase(ticketNote(document)),
            imageUrl = imageUrl(document)
        )
    }

    /** The `og:image` less the doubled slash the site prints after the host (`https://www.bka-theater.de//bilder/…`), or null for the house logo. */
    private fun imageUrl(document: Document): String? =
        document
            .ogImageUrl()
            ?.replace(DOUBLED_SLASH, "/")
            ?.takeUnless { HOUSE_LOGO in it }

    /** The paragraphs under the dates table, less the companion rule. The note's `p.my-2` wraps `<p>`s, so the parser makes them siblings. */
    private fun ticketNote(document: Document): String =
        document
            .select(".bka-container-right .bka-termine ~ p")
            .map { it.text() }
            .filterNot { COMPANION.containsMatchIn(it) }
            .joinToString("\n")

    private fun toDuration(match: MatchResult): Duration {
        val amount = match.groupValues[1].toLong()
        return if (match.groupValues[2].startsWith("Stunde")) Duration.ofHours(amount) else Duration.ofMinutes(amount)
    }

    private companion object {
        val COMPANION = Regex("Begleitperson", RegexOption.IGNORE_CASE)

        /** A run of slashes in the path, not the pair after the scheme. */
        val DOUBLED_SLASH = Regex("""(?<!:)/{2,}""")

        /** The site's logo, the `og:image` of a page without a picture of its own. */
        const val HOUSE_LOGO = "/bilder/bka-logo-"

        val DOORS_LEAD = Regex("""Einlass beginnt (\d+) (Stunden?|Minuten) vor""")

        /** A paragraph that is only the act's social link (`instagram.com/friedemannweise`). */
        val LINK_ONLY = Regex("""^\S+\.\S+/\S*$""")

        /** The blank lines a dropped link paragraph leaves on both sides of it. */
        val BLANK_RUN = Regex("""\n{3,}""")
    }
}
