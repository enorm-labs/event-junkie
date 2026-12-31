package de.norm.events.scraper.hausdersinne

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.EventSource
import de.norm.events.scraper.PAY_WHAT_YOU_WANT
import de.norm.events.scraper.SENTENCE_BREAK
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.TecPage
import de.norm.events.scraper.cleanEventTitle
import de.norm.events.scraper.detectFree
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.parsePriceValue
import de.norm.events.scraper.parseTecPage
import de.norm.events.scraper.performersBilledWith
import de.norm.events.scraper.splitDjList
import de.norm.events.scraper.splitSupportActs
import de.norm.events.scraper.stringOrNull
import de.norm.events.scraper.tecCostAmounts
import de.norm.events.scraper.tecDateTime
import de.norm.events.scraper.tecDescription
import de.norm.events.scraper.tecFromPrice
import de.norm.events.scraper.tecImageUrl
import de.norm.events.scraper.tecSourceId
import de.norm.events.scraper.tecTermNames
import de.norm.events.scraper.tecText
import de.norm.events.scraper.withFrameActs
import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode

/**
 * Pure JSON parser for Haus der Sinne's **The Events Calendar** REST API; the page shape and the field readers are [parseTecPage]'s.
 *
 * - **The type comes from the house's categories** ([typeOf]). A milonga files only `Tango` and `Tanz`, and is a `PARTY`.
 * - **The monthly open mic files only `Open Mic`**, so its title makes it a `CONCERT` with no act (EVENT_SCOPE.md §2).
 * - **Classes and prácticas are dropped** (EVENT_SCOPE.md §3.2): `Workshop/Tanzunterricht` or `Tango Práctica`. The
 * Tuesday `Sentidos` night files both, because its milonga follows the class.
 * - **An entry with no category is a closure notice** (`Heute tanzt das Haus mal nicht – Neujahrspause!`).
 * - **A milonga bills its DJs in the title** (`mit den DJs Juliana (Neo) und …`); the bracket names the DJ's style.
 * - **With no `cost`, the description's entry sentence decides** ([entrySentence]): `Der Eintritt zur Vernissage ist frei!` is free,
 * and `Eintritt auf Spendenbasis` is the price note of a night that is not free (#3011). A stall fee for sellers names no `Eintritt`.
 * No amount is stored from the text, but an amount in the sentence keeps a `Kinder frei` from reading as free entry.
 */
class HausDerSinneApiScraper {
    private val logger = KotlinLogging.logger {}

    fun scrapePage(json: String): TecPage = parseTecPage(json, EventSource.HAUS_DER_SINNE, ::toScrapedEvent)

    private fun toScrapedEvent(event: JsonNode): ScrapedEvent? {
        val slug = event.stringOrNull("slug") ?: return null
        val start = event.tecDateTime("start_date") ?: return null
        val cleanedTitle = event.tecText("title")?.let(::cleanEventTitle)
        val title = cleanedTitle?.text
        if (title.isNullOrBlank()) {
            logger.warn { "Haus der Sinne event '$slug' has no title, skipping" }
            return null
        }
        val categories = event.tecTermNames("categories")
        if (categories.isEmpty()) {
            logger.warn { "Haus der Sinne event '$slug' has no category, skipping it as a notice" }
            return null
        }
        if (categories.any { it in PARTICIPATION_CATEGORIES }) {
            logger.debug { "Skipping Haus der Sinne event '$title': a class or a práctica" }
            return null
        }
        val eventType = typeOf(categories) ?: EventType.CONCERT.name.takeIf { OPEN_STAGE.containsMatchIn(title) }
        val description = event.tecDescription()
        val end = event.tecDateTime("end_date")?.takeIf { it.isAfter(start) }
        val prices = event.tecCostAmounts()
        val cost = event.tecText("cost")
        val entry = if (cost == null && prices.isEmpty()) description?.let(::entrySentence) else null
        val donation = entry?.takeIf(PAY_WHAT_YOU_WANT::containsMatchIn)?.removeSuffix(".")

        return ScrapedEvent(
            title = title,
            description = description,
            eventType = eventType ?: EventType.OTHER.name,
            typeIsFallback = eventType == null,
            eventDate = start.toLocalDate(),
            startTime = start.toLocalTime(),
            endDate = end?.toLocalDate(),
            endTime = end?.toLocalTime(),
            imageUrl = event.tecImageUrl(),
            sourceUrl = event.stringOrNull("url") ?: return null,
            sourceId = event.tecSourceId(EventSource.HAUS_DER_SINNE, slug),
            pricePresale = tecFromPrice(prices),
            priceNote = cost?.takeIf { prices.size > 1 } ?: donation,
            free = detectFree(pricePresale = prices.singleOrNull() ?: parsePriceValue(entry), priceNote = cost ?: entry),
            soldOut = cleanedTitle.soldOut,
            artists = actsOf(title, eventType, description)
        )
    }

    /** The first sentence of [description] that names the `Eintritt`. */
    private fun entrySentence(description: String): String? = description.split(SENTENCE_BREAK).map(String::trim).firstOrNull(ENTRY::containsMatchIn)

    /** The first category that names a format, in [CATEGORY_TYPES] order: a reading before a concert before a dance night. */
    private fun typeOf(categories: List<String>): String? = CATEGORY_TYPES.entries.firstOrNull { (name, _) -> name in categories }?.value

    /**
     * The acts the title bills. A milonga bills its DJs after `mit den DJs`, or else in the prose as `DJ Juliana begleitet …`.
     * A live milonga bills its band, then its DJ. A concert bills its acts after `mit`, or else its head before a colon or a
     * dash. An open stage bills nobody. A reading's acts are [readingActs].
     */
    private fun actsOf(
        title: String,
        eventType: String?,
        description: String?
    ): List<ScrapedArtist> {
        if (eventType == EventType.CONCERT.name && OPEN_STAGE.containsMatchIn(title)) return emptyList()
        val billing = title.replace(STYLE_NOTE, "")
        return when (eventType) {
            EventType.PARTY.name -> {
                DJ_FRAME.find(billing)?.let { djs(it.groupValues[1]) }
                    ?: description?.let(DESCRIPTION_DJ::find)?.let { djs(it.groupValues[1], fromTitle = false) }.orEmpty()
            }

            EventType.CONCERT.name -> {
                LIVE_MILONGA.find(billing)?.let { liveMilongaActs(billing.substring(it.range.last + 1)) }
                    ?: withFrameActs(billing.replace(ARTICLE_AFTER_MIT, "mit "))
                    ?: headlinersFromTitle(billing.split(HEAD_END, limit = 2).first())
            }

            EventType.READING.name -> {
                readingActs(billing, description)
            }

            else -> {
                emptyList()
            }
        }
    }

    /**
     * A reading bills a `mit` list of people, else a Lesebühne's crew (`Die Brauseboys-Lesebühne`, event 22191), else
     * the head when the text opens with it in quotes (`„A Schwoazzes Gebiss“ spielt …`, event 22189). A novel the text
     * quotes later stays a title (`Tango Vicioso`). A guest after `zu Gast ist` or `Stargast:` follows as [ArtistRole.GUEST].
     */
    private fun readingActs(
        billing: String,
        description: String?
    ): List<ScrapedArtist> {
        val segments = billing.split(DASH, limit = 3)
        val head = segments.first().trim()
        val acts =
            performersBilledWith(segments.take(2).joinToString(" – "))
                .ifEmpty {
                    listOfNotNull(
                        LESEBUEHNE
                            .find(head)
                            ?.groupValues
                            ?.get(1)
                            ?.let(::readingAct)
                    )
                }.ifEmpty { listOfNotNull(head.takeIf { description?.trimStart()?.startsWith("„$head“") == true }?.let(::readingAct)) }
        val guests =
            GUEST.find(billing)?.groupValues?.get(1)?.let(::splitSupportActs).orEmpty().filterNot(::isNonArtistName).map {
                ScrapedArtist(name = it, role = ArtistRole.GUEST, titleDerived = true)
            }
        return acts + guests
    }

    private fun readingAct(name: String) = ScrapedArtist(name = name, role = ArtistRole.HEADLINER, titleDerived = true)

    private fun djs(
        list: String,
        fromTitle: Boolean = true
    ): List<ScrapedArtist> =
        splitDjList(list)
            .filterNot { isNonArtistName(it) }
            .map { ScrapedArtist(name = it, role = ArtistRole.DJ, titleDerived = fromTitle) }

    /** `Orquesta de Señoritas aus Rosario und DJingo`, `Ensemble Tangocito Berlin! DJ UW`: the band, then a DJ by the `DJ` its name opens with. */
    private fun liveMilongaActs(bill: String): List<ScrapedArtist> =
        bill
            .split(LIVE_MILONGA_JOIN)
            .map { it.replace(HOMETOWN, "").trim().trimEnd('!') }
            .filter { it.isNotEmpty() && !isNonArtistName(it) }
            .map { part ->
                DJ_PREFIX.find(part)?.let { ScrapedArtist(name = part.substring(it.range.last + 1).trim(), role = ArtistRole.DJ, titleDerived = true) }
                    ?: if (part.startsWith("DJ")) {
                        ScrapedArtist(name = part, role = ArtistRole.DJ, titleDerived = true)
                    } else {
                        ScrapedArtist(name = part, role = ArtistRole.HEADLINER, titleDerived = true)
                    }
            }

    private companion object {
        val ENTRY = Regex("""\bEintritt\b""", RegexOption.IGNORE_CASE)

        val PARTICIPATION_CATEGORIES = setOf("Workshop/Tanzunterricht", "Tango Práctica")

        val CATEGORY_TYPES =
            linkedMapOf(
                "Lesung" to EventType.READING.name,
                "Konzert" to EventType.CONCERT.name,
                "Livemusik" to EventType.CONCERT.name,
                "Ausstellung" to EventType.EXHIBITION.name,
                "Tango" to EventType.PARTY.name,
                "Swing" to EventType.PARTY.name,
                "Tanz" to EventType.PARTY.name
            )

        /** `Open Mic – die offene Bühne`. */
        val OPEN_STAGE = Regex("""\bopen\s+mic\b|\boffene\s+bühne\b""", RegexOption.IGNORE_CASE)

        /** `mit den DJs Juliana und Maria August`, `mit DJ UW`. */
        val DJ_FRAME = Regex("""\bmit\s+(?:den\s+)?DJs?\s+(.+)$""")

        /** `DJ Juliana begleitet den Nachmittag`: the verb keeps a `Tango-DJ aus Buenos Aires` out. */
        val DESCRIPTION_DJ = Regex("""\bDJ\s+(\p{Lu}[\p{L}'-]*(?:\s+\p{Lu}[\p{L}'-]*){0,2})\s+(?:begleitet|legt|spielt|sorgt)\b""")

        /** A bracketed note after a name: the DJ's style `(Neo)`, a country `(Argentinien)`, a format `(Konzert)`. */
        val STYLE_NOTE = Regex("""\s*\([^)]*\)""")

        val LIVE_MILONGA = Regex("""^Live-Milonga\s*:\s*""", RegexOption.IGNORE_CASE)

        /** `und` between the band and its DJ, or a `!` that ends the band's name: `Ensemble Tangocito Berlin! DJ UW`. */
        val LIVE_MILONGA_JOIN = Regex("""\s+und\s+|!\s+""")

        val DJ_PREFIX = Regex("""^DJs?\s+""")

        /** A band's hometown after its name: `Orquesta de Señoritas aus Rosario`. */
        val HOMETOWN = Regex("""\s+aus\s+\p{Lu}[\p{L}-]*(?:\s+\p{Lu}[\p{L}-]*)*$""")

        /** `Swingparty mit der Berlin Jive Company`: the article would read as the start of the act's name. */
        val ARTICLE_AFTER_MIT = Regex("""\bmit\s+(?:der|dem|den)\s+""")

        /** Where a concert's billed head ends: `Bernardo Monk Tango Cuarteto: Meisterwerke …`, `About Aphrodite – Oriental Electro-Jazz`. */
        val HEAD_END = Regex("""\s*:\s+|\s+[–-]\s+""")

        val DASH = Regex("""\s+[–-]\s+""")

        /** `Die Brauseboys-Lesebühne`: the crew before the format. */
        val LESEBUEHNE = Regex("""^(.+?)-Lesebühne$""")

        /** `zu Gast ist der Musiker George Leitenberger`, `Stargast: Moses Wolff`; an article and a job word before the name are dropped. */
        val GUEST = Regex("""(?:\bzu Gast ist|\bStargast:)\s+(?:(?:der|die)\s+\p{Lu}\p{Ll}+\s+)?(\p{Lu}.*?)\s*$""")
    }
}
