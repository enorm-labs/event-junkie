package de.norm.events.scraper.theaterderkleinenform

import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.encodeForUri
import org.jsoup.nodes.Document

/**
 * What a Theater der kleinen Form play page (`<play>_stueckbeschreibung.htm`) adds to each of its performances: the
 * `h5` under the title as the subtitle (`Puppentheater für Kinder ab 3 J.`) where the title names the play, the text with its credits (`Spiel: …`),
 * the first photo, and a guest company that an `h6` names (`Gastspiel von Maayan Iungman`). The pages are written by
 * hand: a photo's file name can hold spaces or end in one, and an old page writes `ß` as the ligature `ﬂ` (`groﬂe`),
 * the trace of a Mac Roman file read as another encoding. German has no `fl` ligature, so it becomes `ß` again.
 */
class TheaterDerKleinenFormPlayPage(
    private val heading: String?,
    private val subtitle: String?,
    private val description: String?,
    private val imageUrl: String?,
    private val guestCompany: String?
) {
    fun applyTo(event: ScrapedEvent): ScrapedEvent =
        event.copy(
            subtitle = subtitle?.takeIf { namesThePlay(event.title) } ?: event.subtitle,
            description = description ?: event.description,
            imageUrl = imageUrl ?: event.imageUrl,
            artists = guestCompany?.let { listOf(ScrapedArtist(name = it)) } ?: event.artists
        )

    /**
     * Whether the page's heading shares a word with the listing's [title]. A page can keep the heading of an older play
     * above the new play's text (`Puck, Walk Act rund um den Weißen See` over `Das sehr unfreundliche Krokodil`), and
     * then its `h5` describes the wrong play.
     */
    private fun namesThePlay(title: String): Boolean {
        val words = WORD.findAll(title.lowercase()).map { it.value }.toSet()
        return WORD.findAll(heading.orEmpty().lowercase()).any { it.value in words }
    }

    companion object {
        fun parse(document: Document): TheaterDerKleinenFormPlayPage {
            val body = document.selectFirst("div.row > div.order-1")
            val image =
                document
                    .select("div.row img[src]")
                    .firstOrNull()
                    ?.clone()
                    ?.let { img -> img.attr("src", img.attr("src").trim()).absUrl("src") }
                    .blankToNull()
                    ?.encodeForUri()
            return TheaterDerKleinenFormPlayPage(
                heading = document.selectFirst("h4")?.text().blankToNull(),
                subtitle =
                    document
                        .selectFirst("h4 ~ h5")
                        ?.text()
                        ?.collapseWhitespace()
                        .blankToNull(),
                description = body?.descriptionText()?.replace(MAC_ROMAN_SHARP_S, "ß"),
                imageUrl = image,
                guestCompany =
                    document
                        .select("h4 ~ h6")
                        .firstOrNull { GUEST.containsMatchIn(it.text()) }
                        ?.selectFirst("a")
                        ?.text()
                        .blankToNull()
            )
        }

        private const val MAC_ROMAN_SHARP_S = "\uFB02"
        private val WORD = Regex("""\p{L}{4,}""")
        private val GUEST = Regex("""^Gastspiel\s+von\b""", RegexOption.IGNORE_CASE)
    }
}
