package de.norm.events.scraper.pastiche

import de.norm.events.common.stripMarkupOrNull
import de.norm.events.scraper.LINE_BREAK_TAG
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.endOn
import de.norm.events.scraper.hasFreeEntryPhrase
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.writeMarkup
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

/**
 * Pure parser for one event's Cargo page, which the programme's button links: the poster as the first
 * `media-item` and the text in the second `column-unit` beside it. A `media-item` names only a hash; the
 * file name comes from the page's media list in its scripts. The price sits in a Cargo shop widget that
 * the page renders with JavaScript, so it is not read. A free-entry phrase anywhere in the page body ("FREE RSVP!",
 * below the columns, event 15456) marks the night free.
 *
 * The page's `h1` also states the night's times, and they win over the programme's. The two often disagree, and the
 * venue does not say which is right. This page is the one that sells the night's tickets.
 *
 * The page's text is the full one, so the programme's rules run on it again: an act named apart splits, and a night without
 * a format is a party when the text calls it one ([actsNamedApart], [PasticheProgrammePageScraper.partyOf]).
 *
 * The text keeps its bold and italic (#6023): the venue bolds a word in the prose (`made for **anyone** interested`) and puts a
 * player's instruments in italic (`Flute`). Both rules read the plain copy.
 */
class PasticheEventPageScraper {
    fun enrich(
        event: ScrapedEvent,
        document: Document
    ): ScrapedEvent? {
        val content = document.selectFirst("div.pages bodycopy") ?: return null
        val text = content.selectFirst("column-set > column-unit[slot=1]")?.paragraphText(keepMarkup = true)
        val poster = content.selectFirst("media-item[hash]")?.attr("hash")?.let { posterUrl(document, it) }
        val free = hasFreeEntryPhrase(content.text())
        if (text == null && poster == null && !free) return null
        return event
            .copy(description = text ?: event.description, imageUrl = poster ?: event.imageUrl, free = event.free || free)
            .withTimesOf(content)
            .withTextOf(stripMarkupOrNull(text))
    }

    /** This event with its acts split and its fallback type replaced by what the page's [text] says, or unchanged without text. */
    private fun ScrapedEvent.withTextOf(text: String?): ScrapedEvent {
        if (text == null) return this
        val acts =
            artists.flatMap { artist ->
                actsNamedApart(artist.name, text)
                    .filterNot { it != artist.name && isNonArtistName(it) }
                    .mapIndexed { index, name ->
                        artist.copy(
                            name = name,
                            b2bWithPrevious = artist.b2bWithPrevious && index == 0,
                            featuredWithPrevious = artist.featuredWithPrevious && index == 0
                        )
                    }
            }
        val party = PasticheProgrammePageScraper.partyOf(subtitle, text).takeIf { typeIsFallback }
        return copy(artists = acts, eventType = party ?: eventType, typeIsFallback = typeIsFallback && party == null)
    }

    /** This event with the start and end in the page's heading, or unchanged when the heading has no readable start. */
    private fun ScrapedEvent.withTimesOf(content: Element): ScrapedEvent {
        val times = content.select("h1").firstNotNullOfOrNull { TIME_RANGE.find(it.text()) } ?: return this
        val start = readClock(times.groupValues[1]) ?: return this
        val end = times.groupValues[2].blankToNull()?.let(::readClock)
        return copy(startTime = start, endDate = end?.let { endOn(eventDate, start, it) }, endTime = end)
    }

    private fun posterUrl(
        document: Document,
        hash: String
    ): String? {
        val pattern = Regex(""""name":"([^"\\]+)","hash":"${Regex.escape(hash)}"""")
        val name = document.select("script").firstNotNullOfOrNull { pattern.find(it.data())?.groupValues?.get(1) } ?: return null
        return "$POSTER_BASE$hash/${URLEncoder.encode(name, Charsets.UTF_8).replace("+", "%20")}"
    }

    private companion object {
        const val POSTER_BASE = "https://freight.cargo.site/w/1200/i/"
    }
}

/**
 * The element's text as paragraphs, one per line. Cargo wraps lines with a single `<br>`, which becomes a
 * space; two or more in a row end a paragraph. With [keepMarkup] the text carries the element's bold and italic.
 */
internal fun Element.paragraphText(keepMarkup: Boolean = false): String? {
    val source = if (keepMarkup) clone().also { it.writeMarkup() } else this
    val marked = source.html().replace(PARAGRAPH_BREAK, PARAGRAPH_MARK).replace(LINE_BREAK_TAG, " ")
    return Jsoup
        .parse(marked)
        .text()
        .split(PARAGRAPH_MARK)
        .mapNotNull { it.collapseWhitespace().blankToNull() }
        .joinToString("\n")
        .blankToNull()
}

private const val PARAGRAPH_MARK = ""
private val PARAGRAPH_BREAK = Regex("""(?:<br\s*/?>\s*(?:</?span[^>]*>\s*)*){2,}""", RegexOption.IGNORE_CASE)
