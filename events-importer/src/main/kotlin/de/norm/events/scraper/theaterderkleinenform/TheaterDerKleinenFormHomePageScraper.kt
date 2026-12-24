package de.norm.events.scraper.theaterderkleinenform

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.H_MM_CLOCK
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.WHITESPACE
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.forChildren
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseGermanShortDate
import de.norm.events.scraper.parseListing
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parser for the Theater der kleinen Form's home page, which lists every performance of the next months. Each
 * performance is a `div#mitte` (the id repeats): an `h3` with the date and the time (`Do 24.12.26 - 11:00 Uhr`), a link
 * to the reservation form, and an `h5` with the play, linked to its page, and the age (`ab 3 Jahre`). An `h6` says
 * `Gastspiel` or `ausverkauft`. A guest play links its company's site, a page of the house, or nothing.
 *
 * A performance that an `h4` marks `für Kindergruppen` is for Kita and school groups only and is skipped, as at the
 * Ratibortheater (EVENT_SCOPE.md §3.2). Every other row is a show marked `for-children` (§3.5), with the age as the phrase.
 */
class TheaterDerKleinenFormHomePageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document.select("div#mitte:has(h3)").parseListing(logger, "Theater der kleinen Form performance", url = baseUrl) {
            parseRow(it, baseUrl)
        }

    private fun parseRow(
        row: Element,
        baseUrl: String
    ): ScrapedEvent? {
        val stamp = row.selectFirst("h3")?.text().orEmpty()
        val date = SHORT_DATE.find(stamp)?.value?.let(::parseGermanShortDate)
        val play = row.selectFirst("h5")
        val title =
            play
                ?.clone()
                ?.apply { select("span").remove() }
                ?.text()
                ?.replace(WHITESPACE, " ")
                .blankToNull()
        if (play == null || title == null || date == null) {
            logger.warn { "Theater der kleinen Form row without a play or a readable date ('${row.text()}'), skipping it" }
            return null
        }
        if (row.select("h4").any { GROUPS_ONLY.containsMatchIn(it.text()) }) {
            logger.info { "Skipping Theater der kleinen Form performance on $date: for Kita and school groups only ($title)" }
            return null
        }
        val time = H_MM_CLOCK.find(stamp)?.value?.let(::parseClock)
        val playPage = play.selectFirst("a[href]")?.absUrl("href")?.takeIf { HOUSE_PLAY_PAGE.containsMatchIn(it) }
        val key = playPage?.let { it.substringAfterLast('/').substringBefore('_') } ?: SlugGenerator.slugify(title)
        val ages =
            row
                .selectFirst("h5 span")
                ?.text()
                ?.replace(WHITESPACE, " ")
                .blankToNull()
        return ScrapedEvent(
            title = title,
            eventType = EventType.SHOW.name,
            eventDate = date,
            startTime = time,
            sourceUrl = playPage ?: baseUrl,
            sourceId = "${EventSource.THEATER_DER_KLEINEN_FORM.sourceIdPrefix}$key-$date-${time?.toString()?.replace(":", "") ?: "day"}",
            ticketUrl = row.selectFirst("a[href*=ticket.php]")?.absUrl("href").blankToNull(),
            soldOut = row.select("h6").any { SOLD_OUT.containsMatchIn(it.text()) }
        ).forChildren(ages ?: HOUSE_AUDIENCE)
    }

    private companion object {
        val SHORT_DATE = Regex("""\d{1,2}\.\d{1,2}\.\d{2}\b""")
        val GROUPS_ONLY = Regex("""f(?:ü|ue)r\s+Kindergruppen""", RegexOption.IGNORE_CASE)
        val SOLD_OUT = Regex("""ausverkauft""", RegexOption.IGNORE_CASE)

        /** A play page of the house, which a guest play can have too; a guest company's own site is not read. */
        val HOUSE_PLAY_PAGE = Regex("""^https?://(?:www\.)?theater-der-kleinen-form\.de/[^/]+_stueckbeschreibung\.htm$""")

        /** The house's own line for its audience, for a row that gives no age. */
        const val HOUSE_AUDIENCE = "Theater für Kinder- und Familienpublikum"
    }
}
