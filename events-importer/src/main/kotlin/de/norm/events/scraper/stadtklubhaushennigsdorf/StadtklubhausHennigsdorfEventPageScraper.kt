package de.norm.events.scraper.stadtklubhaushennigsdorf

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.endOn
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseIsoDate
import de.norm.events.scraper.parseLabelledPrices
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalTime

/**
 * Pure parser for one event page of the Hennigsdorf town calendar. `div.event-info` holds the title, a `time[datetime]` with
 * `20:00 Uhr` or `20:00 Uhr bis 02:00 Uhr` (and `bis 01. Januar 2027` for a night past the year's end), the prices in `<b>`
 * and a Reservix button. The text below names the doors: `Einlass: 19 Uhr`, `Einlass ab 15:00 Uhr` or `Einlass: 30 Minuten vor`.
 *
 * `Tickets: 28,00 €` names no sale: it is the presale price when the page links a ticket shop, else the door price, as the dance
 * tea sells only at the door. A `Vorverkauf` amount beside it is the presale price.
 *
 * The `Veranstalter:` line of the "Weitere Informationen" box names a guest producer, in the address record below the label.
 * A producer named only in the prose (`Präsentiert von …`) stays unread, and the house is never its own promoter.
 *
 * The text keeps its bold and italic, as the page sets its labels and its emphasis (event 19161). A tribute night bills the
 * band its title names before the dash: `Rock im Ello | BON - AC/DC Tribute` (event 19154).
 */
class StadtklubhausHennigsdorfEventPageScraper {
    fun scrape(
        document: Document,
        pageUrl: String
    ): ScrapedEvent? {
        val info = document.selectFirst("div.event-info") ?: return null
        val title =
            info
                .selectFirst(".event-info-title")
                ?.text()
                ?.collapseWhitespace()
                ?.blankToNull() ?: return null
        val time = info.selectFirst("time[datetime]") ?: return null
        val date = parseIsoDate(time.attr("datetime")) ?: return null
        val schedule = time.text().collapseWhitespace()
        val clocks =
            CLOCK
                .findAll(schedule)
                .map { it.groupValues[1] }
                .mapNotNull(::parseClock)
                .toList()
        val start = clocks.firstOrNull()
        val end = clocks.getOrNull(1)
        val lastDay = StadtklubhausHennigsdorfListingScraper.germanDates(schedule).getOrNull(1)?.takeIf { it.isAfter(date) }
        val paragraphs = textBlock(document)
        val text = paragraphs?.descriptionText()
        val ticketUrl = info.selectFirst(".ticket-reservix a[href^=http]")?.attr("href")
        val priceText =
            info
                .select("b")
                .joinToString(" ") { it.text() }
                .collapseWhitespace()
                .blankToNull()
        val labelled = parseLabelledPrices(priceText)
        val listed = euroAmounts(priceText?.substringBefore('/')).firstOrNull()
        val presale = labelled.presale ?: listed?.takeIf { ticketUrl != null }
        val boxOffice = listed?.takeIf { labelled.presale != null || ticketUrl == null }
        val type = StadtklubhausHennigsdorfListingScraper.eventTypeOf(title, text)
        return ScrapedEvent(
            title = title,
            description = paragraphs?.descriptionText(keepMarkup = true),
            eventType = type ?: StadtklubhausHennigsdorfListingScraper.FALLBACK_TYPE,
            typeIsFallback = type == null,
            eventDate = date,
            doorsTime = start?.let { doorsTime(text, it) },
            startTime = start,
            endDate = lastDay ?: end?.let { endOn(date, start, it) },
            endTime = end,
            sourceUrl = pageUrl,
            sourceId = EventSource.STADTKLUBHAUS_HENNIGSDORF.sourceIdPrefix + pageUrl.substringAfter("FID="),
            ticketUrl = ticketUrl,
            pricePresale = presale,
            priceBoxOffice = boxOffice,
            priceNote = priceText,
            free = detectFree(presale, boxOffice, priceText),
            promoters = listOfNotNull(promoterOf(document)),
            artists = TRIBUTE_ACT.find(title)?.let { listOf(ScrapedArtist(it.groupValues[1], ArtistRole.HEADLINER, titleDerived = true)) }.orEmpty()
        ).forChildrenIf(childrensPhrase(title))
    }

    /** The text's paragraphs below the banner, up to the "Weitere Informationen" box, in one block. */
    private fun textBlock(document: Document): Element? =
        document
            .selectFirst("div.bannertext")
            ?.nextElementSiblings()
            ?.takeWhile { !it.hasClass("spezialueberschrift") }
            ?.filter { it.tagName() == "p" }
            ?.let { Element("div").appendChildren(it.map(Element::clone)) }

    /** The name in the `Veranstalter:` line, or in the address record that follows an empty one. */
    private fun promoterOf(document: Document): String? {
        val label = document.select("p").firstOrNull { VERANSTALTER.containsMatchIn(it.text()) } ?: return null
        val inline = VERANSTALTER.replaceFirst(label.text(), "").collapseWhitespace().blankToNull()
        val record = label.nextElementSibling()?.takeIf { it.hasClass("adressen") }
        val name =
            inline ?: record
                ?.selectFirst("h4")
                ?.text()
                ?.collapseWhitespace()
                ?.blankToNull()
        return name?.takeUnless { HOUSE.containsMatchIn(it) }
    }

    companion object {
        private const val SECONDS_PER_MINUTE = 60L
        private val VERANSTALTER = Regex("""^\s*Veranstalter\s*:\s*""")
        private val HOUSE = Regex("""Stadtklubhaus|Stadt Hennigsdorf""", RegexOption.IGNORE_CASE)
        private val CLOCK = Regex("""(\d{1,2}:\d{2})\s*Uhr""")
        private val DOORS_AT = Regex("""Einlass(?:\s+ab)?:?\s*(\d{1,2})(?:[:.](\d{2}))?\s*Uhr""", RegexOption.IGNORE_CASE)
        private val DOORS_BEFORE = Regex("""Einlass(?:\s+ab)?:?\s*(\d{1,3})\s*Minuten\s+vor""", RegexOption.IGNORE_CASE)

        /** The band before the dash of a tribute title, after a series name and a `|`. */
        private val TRIBUTE_ACT = Regex("""(?:^|\|)\s*([^|]+?)\s+[-–]\s+[^|]*\bTribute\b""", RegexOption.IGNORE_CASE)

        private val FAMILY_THEATRE = Regex("""\bFamilientheater\b""", RegexOption.IGNORE_CASE)

        /** The phrase that marks a children's show: [childrensShowPhrase], or a `Kinder- und Familientheater` title it does not read. */
        fun childrensPhrase(title: String): String? = childrensShowPhrase(title, null) ?: FAMILY_THEATRE.find(title)?.value

        /** The doors time the text names, as a clock time or as minutes before [start]; null when it names none. */
        fun doorsTime(
            text: String?,
            start: LocalTime
        ): LocalTime? {
            if (text == null) return null
            DOORS_AT.find(text)?.let { m ->
                return parseClock("${m.groupValues[1]}:${m.groupValues[2].ifEmpty { "00" }}")?.takeIf { !it.isAfter(start) }
            }
            return DOORS_BEFORE.find(text)?.let { start.minusSeconds(it.groupValues[1].toLong() * SECONDS_PER_MINUTE) }
        }
    }
}
