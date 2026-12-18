package de.norm.events.scraper.orangerieoranienburg

import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.LINE_BREAK_TAG
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.collapseWhitespace
import de.norm.events.scraper.descriptionText
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.endOn
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.parseClock
import de.norm.events.scraper.parseGermanDate
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.performersListed
import de.norm.events.slug.SlugGenerator
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure parser for one event page of oranienburg-erleben.de, the town's tourism site. The page holds labelled fields:
 * `datum_von`, `datum_bis`, `zeit_von`, `zeit_bis`, `preis`, `kontakt_firma` and `location_name`. The categories
 * are the `term-<slug>` spans under the title.
 *
 * The category decides the type and the scope. A `Klassisches Konzert / Oper` night is out (EVENT_SCOPE.md §3.4), and so is
 * a page with no stage category: a dinner, a tour, a workshop or a market. A `datum_bis` is kept only for an exhibition.
 * A show printed `05.02.2027 bis 06.02.2027, 20:00 bis 19:00` has one ticket shop entry, so it is one night on its first day.
 * The `Kinder und Jugendliche` category, or a children's phrase in the title, marks a show `for-children` (§3.5).
 * The text keeps its lists: a crime dinner prints its menu as one (event 19183). A title bills the person it names before
 * the dash when the text spells the same name ([titleActs]).
 * The site re-creates the posts every night and numbers a repeated slug, so a night is keyed by date and title.
 */
class OrangerieOranienburgEventPageScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        pageUrl: String
    ): ScrapedEvent? {
        val title =
            document
                .selectFirst("h1.post_title")
                ?.text()
                ?.collapseWhitespace()
                ?.blankToNull() ?: return null
        val location = document.field("location_name")
        if (location == null || !location.contains(VENUE_WORD, ignoreCase = true)) {
            logger.warn { "Orangerie Oranienburg page $pageUrl names the place '$location', skipping" }
            return null
        }
        val categories = document.select(".post_taxonomy span[class*=term-]").flatMap { span -> span.classNames().map { it.removePrefix("term-") } }
        val type = eventTypeOf(categories)
        if (type == null) {
            logger.debug { "Orangerie Oranienburg '$title' is filed under $categories, out of scope, skipping" }
            return null
        }
        val date = parseGermanDate(document.field("datum_von"))
        if (date == null) {
            logger.warn { "Orangerie Oranienburg '$title' has no readable date, skipping" }
            return null
        }
        val lastDay = parseGermanDate(document.field("datum_bis"))?.takeIf { type == EventType.EXHIBITION.name && it.isAfter(date) }
        val start = parseClock(document.field("zeit_von"))
        // Beside a `datum_bis`, the `zeit_bis` belongs to another day: `20:00 bis 19:00` at the travesty show.
        val end = parseClock(document.field("zeit_bis"))?.takeIf { document.field("datum_bis") == null && type != EventType.EXHIBITION.name }
        val priceNote = document.priceNote()
        val price = parsePriceValue(priceNote)
        val description = document.selectFirst(".post_content[itemprop=text]")?.descriptionText()
        return ScrapedEvent(
            title = title,
            description = description,
            eventType = type,
            eventDate = date,
            startTime = start,
            endDate = lastDay ?: end?.let { endOn(date, start, it) },
            endTime = end,
            imageUrl = document.selectFirst("meta[property=og:image]")?.attr("content")?.blankToNull(),
            sourceUrl = pageUrl,
            sourceId = EventSource.ORANGERIE_ORANIENBURG.sourceIdPrefix + "$date-${SlugGenerator.slugify(title)}",
            ticketUrl =
                document
                    .select("a.w-btn[href]")
                    .firstOrNull { it.text().contains(TICKET_LABEL, ignoreCase = true) }
                    ?.absUrl("href")
                    ?.blankToNull(),
            pricePresale = price,
            priceNote = priceNote,
            free = detectFree(pricePresale = price, priceNote = priceNote),
            promoters = listOfNotNull(document.field("kontakt_firma")?.takeUnless { HOUSE.containsMatchIn(it) }),
            artists = if (type in TITLE_BILLED) titleActs(title, description) else emptyList()
        ).forChildrenIf(childrensShowPhrase(title, null) ?: CHILDREN.takeIf { CHILDREN in categories })
    }

    companion object {
        private const val VENUE_WORD = "Orangerie"
        private const val TICKET_LABEL = "Ticket"
        private const val CLASSICAL = "klassisches-konzert-oper"
        private const val CHILDREN = "kinder-und-jugendliche"

        /** The town's own tourism and culture company runs the house, so naming it adds no promoter. */
        private val HOUSE = Regex("""Tourist-Information Oranienburg|TKO Oranienburg|Tourismus und Kultur Oranienburg""", RegexOption.IGNORE_CASE)

        /**
         * The people a `<name> – <programme>` title bills, when the text spells the same names: `Stefan Jürgens – Nenn‘ es Liebe`
         * (event 19177), `Roland Jankowsky liest… – Over is back` (event 19178). A head that is not a person's name, such as
         * `Magie der Travestie`, bills no one.
         */
        internal fun titleActs(
            title: String,
            description: String?
        ): List<ScrapedArtist> {
            val head = title.substringBefore(PROGRAMME_DASH, "").replace(READS, "").trim()
            if (head.isEmpty() || description?.contains(head) != true) return emptyList()
            return performersListed(head)
        }

        private const val PROGRAMME_DASH = " – "

        /** `liest…`: the reading format after the reader's name. */
        private val READS = Regex("""\s+liest\W*$""")

        /** The types whose title names the act; a concert's title here names a programme, such as a Christmas concert. */
        private val TITLE_BILLED = setOf(EventType.SHOW.name, EventType.READING.name)

        private val NOT_FREE = Regex("""kostenfrei:\s*nein""", RegexOption.IGNORE_CASE)

        /** The stage categories, in the order they decide: a crime dinner filed under food and theatre is a show. */
        private val TYPES =
            linkedMapOf(
                "theater-tanz-kabarett" to EventType.SHOW.name,
                "musical" to EventType.SHOW.name,
                "rock-pop-jazz" to EventType.CONCERT.name,
                "chor-folklore-volksmusik" to EventType.CONCERT.name,
                "lesung-vortrag" to EventType.READING.name,
                "film" to EventType.SCREENING.name,
                "silvester" to EventType.PARTY.name,
                "ausstellung" to EventType.EXHIBITION.name
            )

        /** The type of the first stage category among [categories], or null for a classical night or a page with none. */
        fun eventTypeOf(categories: List<String>): String? = if (CLASSICAL in categories) null else TYPES.entries.firstOrNull { it.key in categories }?.value

        private fun Document.field(name: String): String? =
            selectFirst(".post_custom_field.$name .w-post-elm-value")?.text()?.collapseWhitespace()?.blankToNull()

        /** The price lines, in a `<p>` or a bare value, without their heading and the `kostenfrei: nein` line. */
        private fun Document.priceNote(): String? =
            selectFirst(".post_custom_field.preis")
                ?.let { it.selectFirst("p") ?: it.selectFirst(".w-post-elm-value") }
                ?.let(::lines)
                ?.filterNot { NOT_FREE.containsMatchIn(it) }
                ?.joinToString("; ")
                ?.blankToNull()

        private fun lines(paragraph: Element): List<String> =
            paragraph
                .html()
                .split(LINE_BREAK_TAG)
                .map {
                    Jsoup
                        .parse(it)
                        .text()
                        .collapseWhitespace()
                        .trim()
                }.filter { it.isNotEmpty() }
    }
}
