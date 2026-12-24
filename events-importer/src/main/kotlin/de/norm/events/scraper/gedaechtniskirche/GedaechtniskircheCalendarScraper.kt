package de.norm.events.scraper.gedaechtniskirche

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.blankToNull
import de.norm.events.scraper.childrensShowPhrase
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.euroAmounts
import de.norm.events.scraper.forChildrenIf
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parseListing
import de.norm.events.scraper.textLines
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure parser for the church's online calendar, a TYPO3 render of its ChurchDesk calendar. Each
 * `.kwgk__event-wrapper` links the event's page, whose ChurchDesk id is the sourceId. The paragraph below the title
 * holds the date and time, the place, and sometimes a price line. An event page's URL needs its `cHash`, so the
 * link is kept whole.
 *
 * The calendar is the parish's: services, tours and talks, organ, choir and orchestral music. Only the other
 * concerts stay (EVENT_SCOPE.md §3.4).
 *
 * The church presents its own concerts. The one outside presenter it names is the CTM Festival, in the title's opening
 * series name, so a CTM night credits the promoter row the Deutsche Oper's co-production line links.
 */
class GedaechtniskircheCalendarScraper {
    private val logger = KotlinLogging.logger {}

    fun scrape(
        document: Document,
        baseUrl: String
    ): List<ScrapedEvent> =
        document
            .select(".kwgk__event-wrapper > a[href*='/veranstaltung/']")
            .parseListing(logger, "Gedächtniskirche event", url = baseUrl, ::parseRow)

    private fun parseRow(row: Element): ScrapedEvent? {
        val url = row.absUrl("href")
        val id = EVENT_ID.find(url)?.groupValues?.get(1)
        val title =
            row
                .selectFirst(".title")
                ?.text()
                ?.replace(COPY_SUFFIX, "")
                ?.blankToNull()
        val lines = row.selectFirst(".event-detail p")?.textLines().orEmpty()
        val start = lines.firstOrNull()?.let { DATE_TIME.find(it) }
        if (id == null || title == null || start == null) {
            logger.warn { "Gedächtniskirche row $url has no id, title or date, skipping" }
            return null
        }
        if (isOutOfScope(title)) {
            logger.info { "Skipping Gedächtniskirche event $id ('$title'): a service, a talk or a classical night" }
            return null
        }
        val (day, month, year, hour, minute) = start.destructured
        val priceLine = lines.drop(2).joinToString(" ").blankToNull()
        val prices = euroAmounts(priceLine)
        return ScrapedEvent(
            title = title,
            eventType = EventType.CONCERT.name,
            eventDate = LocalDate.of(year.toInt(), month.toInt(), day.toInt()),
            startTime = LocalTime.of(hour.toInt(), minute.toInt()).takeUnless { it == LocalTime.MIDNIGHT },
            sourceUrl = url,
            sourceId = "${EventSource.GEDAECHTNISKIRCHE.sourceIdPrefix}$id",
            genre = genreOf(title),
            pricePresale = prices.minOrNull(),
            priceNote = priceLine,
            free = detectFree(pricePresale = prices.minOrNull(), priceNote = priceLine),
            artists = performers(title),
            promoters = listOfNotNull(CTM_FESTIVAL.takeIf { CTM_NIGHT.containsMatchIn(title) })
        ).forChildrenIf(childrensShowPhrase(title, null))
    }

    private companion object {
        val EVENT_ID = Regex("""/veranstaltung/(\d+)""")
        val DATE_TIME = Regex("""(\d{1,2})\.(\d{1,2})\.(\d{4})\s+(\d{1,2}):(\d{2})""")

        /** ChurchDesk's mark on a duplicated entry: the second CTM night is `… O'Malley (Kopie)`. */
        val COPY_SUFFIX = Regex("""\s*\(Kopie\)\s*$""", RegexOption.IGNORE_CASE)

        /** The name the Deutsche Oper parser stores, so both resolve to the one promoter slug. */
        const val CTM_FESTIVAL = "CTM Festival"

        /** `CTM Festival | …`, `CTM Festival 2027 | …`. */
        val CTM_NIGHT = Regex("""^\s*CTM Festival\b""", RegexOption.IGNORE_CASE)
    }
}

/**
 * A service, a talk, a tour or a parish date, or a night of organ, choir, orchestral or canon music
 * (EVENT_SCOPE.md §3.4). An InSpirit jazz night always stays, and so does the monthly BlueChurch, a jazz, pop and gospel
 * service the operator keeps as a concert. A gospel night stays though it bills a choir.
 */
internal fun isOutOfScope(title: String): Boolean =
    when {
        BLUECHURCH.containsMatchIn(title) -> false
        SERVICE.containsMatchIn(title) -> true
        INSPIRIT.containsMatchIn(title) -> false
        NOT_A_CONCERT.containsMatchIn(title) -> true
        GOSPEL.containsMatchIn(title) -> false
        else -> CLASSICAL.containsMatchIn(title)
    }

/** The style a title names: the InSpirit series is jazz, and CTM brings experimental music. */
private fun genreOf(title: String): String? =
    when {
        INSPIRIT.containsMatchIn(title) || JAZZ.containsMatchIn(title) -> "Jazz"
        GOSPEL.containsMatchIn(title) -> "Gospel"
        CTM.containsMatchIn(title) -> "Experimental"
        else -> null
    }

/**
 * The acts a billing names in one of the calendar's three shapes: a series and the act
 * (`InSpirit - Jazz am Sonntagabend: Nica's Dream Big Band`, `CTM Festival | Kali Malone presents …`), or the act
 * before a ` | ` (`Felix Räuber | Wie klingt Weihnachten`). A quoted programme name is no act, and a `feat.` names guests.
 */
internal fun performers(title: String): List<ScrapedArtist> {
    val billing =
        SERIES.find(title)?.let { title.substring(it.range.last + 1) }
            ?: title.takeIf { " | " in it }?.substringBefore(" | ")
            ?: return emptyList()
    val act = billing.replace(LEADING_QUOTE, "").substringBefore(" | ").substringBefore(" - ")
    val guests = FEAT.find(act)?.groupValues?.get(1)
    val headliner =
        act
            .substringBefore(" presents ")
            .replace(FEAT, "")
            .replace(BAND_TAIL, "")
            .trim()
    return (listOf(headliner to ArtistRole.HEADLINER) + guests.orEmpty().split(GUEST_SEPARATOR).map { it to ArtistRole.GUEST })
        .mapNotNull { (name, role) ->
            name
                .filterNot { it in QUOTES }
                .trim()
                .blankToNull()
                ?.let { it to role }
        }.filterNot { (name, _) -> isNonArtistName(name) }
        .distinctBy { it.first }
        .map { (name, role) -> ScrapedArtist(name = name, role = role) }
}

/** A service or a devotion: `Gottesdienst`, `Christvesper`, `Christmette`, `Fürbittandacht`, `Musik und Wort`. */
private val SERVICE = Regex("""gottesdienst|vesper|\w*mette\b|andacht|christnacht|musik und wort""", RegexOption.IGNORE_CASE)

/** A talk, a tour, a commemoration or a parish date, or a notice that the church is shut or opens late. */
private val NOT_A_CONCERT =
    Regex(
        """gespräch|vortrag|lesung|führung|\bgedenk|geschlossen|ge(?:ö|oe)ffnet|kirchencaf|\bgemeinde\w*|spielenachmittag""",
        RegexOption.IGNORE_CASE
    )

/**
 * An organ recital or the organ series (`Orgelkonzert`, `Orgelvesper`, `Internationaler Orgelsommer`), a choir
 * (`Solistenchor`, `Kinderchorkonzert`, `Ensemble Memoria`, but not an `Anchor`), an orchestra, or a period, a form or a composer of the canon.
 * `Orgel` on its own stays: CTM's `Konzert für Solo Orgel und Ensemble` is experimental music.
 */
private val CLASSICAL =
    Regex(
        listOf(
            """\borgel\w+""",
            """(?<![as])chor""",
            """\bchoir\b""",
            """\bmemoria\b""",
            """orchest""",
            """philharmon""",
            """sinfoni|symphoni""",
            """kantate|oratori|motette|requiem|passion\b|magnificat""",
            """\bbarock|wiener klassik""",
            """\b(?:bach|händel|mozart|haydn|beethoven|vivaldi|schubert|brahms|mendelssohn|bruckner|telemann|buxtehude|schütz)\b"""
        ).joinToString("|"),
        RegexOption.IGNORE_CASE
    )

private val INSPIRIT = Regex("""\binspirit\b""", RegexOption.IGNORE_CASE)
private val BLUECHURCH = Regex("""\bbluechurch\b""", RegexOption.IGNORE_CASE)
private val GOSPEL = Regex("""gospel""", RegexOption.IGNORE_CASE)
private val JAZZ = Regex("""\bjazz""", RegexOption.IGNORE_CASE)
private val CTM = Regex("""\bCTM\b""")

/** The series before the act: `InSpirit - Jazz am Sonntagabend: `, `CTM Festival 2027 | `, `CTM Festival `. */
private val SERIES = Regex("""^\s*(?:InSpirit\b[^:]*:|CTM Festival(?:\s+\d{4})?\s*\|?)\s*""", RegexOption.IGNORE_CASE)
private val LEADING_QUOTE = Regex("""^\s*["„“”«»][^"„“”«»]*["„“”«»]\s*""")
private val FEAT = Regex("""\s+feat\.?\s+(.+)$""", RegexOption.IGNORE_CASE)
private val BAND_TAIL = Regex("""\s*(?:&|und)\s+(?:band|friends)\s*$""", RegexOption.IGNORE_CASE)
private val GUEST_SEPARATOR = Regex("""\s*,\s*|\s+und\s+|\s+&\s+""")

/** The double quotes around a programme name; an apostrophe belongs to the name (`Nica's Dream`, `O'Malley`). */
private val QUOTES = setOf('"', '„', '“', '”', '«', '»')
