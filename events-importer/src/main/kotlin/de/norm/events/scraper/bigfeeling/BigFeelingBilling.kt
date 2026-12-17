package de.norm.events.scraper.bigfeeling

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.hasProductionWord
import de.norm.events.scraper.performersListed

/**
 * The acts in a BigFeeling title. A night that names its lineup after `mit` or `w/.` bills those acts
 * (`Schlagernacht Bernau mit Marianne Rosenberg, Claudia Jung, Marie Reim u.w.`), and a band's line-up word is not an act
 * (`Youn Sun Nah & Trio`). Any other title is the billing as it stands.
 */
internal fun bigFeelingBilling(title: String): String {
    val lineup = LINEUP.find(title)?.groupValues?.get(1)
    return (lineup ?: title)
        .replace(MORE_ACTS, "")
        .replace(ENSEMBLE, "")
        .trim()
}

/**
 * Whether [description] bills a classical orchestra: a `Konzertorchester`, `Sinfonieorchester`, `Staatsorchester` or
 * `Kammerorchester`, or a `Philharmonie`. A bare `Orchester` does not count, because a film-music or tribute night names one too.
 */
internal fun billsAnOrchestra(description: String?): Boolean = description != null && ORCHESTRA.containsMatchIn(description)

/** The postponement a title carries after the name, `Heino - VERSCHOBEN VOM 22.11.2026`, which is no part of it. */
internal fun withoutPostponement(title: String): String = title.replace(POSTPONED, "").trim()

private val LINEUP = Regex("""\s(?:mit|w/\.?)\s+(?:(?:der|den|dem)\s+(?:Familie\s+)?)?(.+)$""", RegexOption.IGNORE_CASE)
private val MORE_ACTS = Regex("""\s+(?:u\.\s?w\.|u\.\s?v\.\s?m\.|und viele mehr)\s*$""", RegexOption.IGNORE_CASE)
private val ENSEMBLE = Regex("""\s*&\s*(?:Trio|Quartett|Quintett|Band)$""", RegexOption.IGNORE_CASE)
private val ORCHESTRA = Regex("""\b\p{L}*(?:Konzert|Sinfonie|Symphonie|Staats|Kammer)orchester\b|\bPhilharmoni(?:e|ker)\b""", RegexOption.IGNORE_CASE)
private val POSTPONED = Regex("""\s+[-–]\s+VERSCHOBEN\b.*$""", RegexOption.IGNORE_CASE)

/**
 * Whether [title] names a touring production rather than its cast, and bills no act: `Magic Gregorian Night`,
 * `Bridgerton Musik bei Kerzenschein`, `Viva Frida – Eine musikalische Hommage`, `The Magic of Hans Zimmer - The Concert`.
 * A title that names its lineup after `mit` still bills it. The words are shared ([hasProductionWord]).
 */
internal fun namesAProduction(title: String): Boolean = LINEUP.find(title) == null && hasProductionWord(title)

/**
 * The acts a page's text lists, one per line: `● MARIANNE ROSENBERG` (event 18060), `🎧 Felix Kröcher` (event 18058),
 * `• Michael Hirte: Der „Mann mit der Mundharmonika“ …` (event 19002), or one line `Mit Ronny Weiland` (event 18087).
 * Empty when the text lists none, or fewer than two bullets. A `• Wann:` or `• Einlass & Beginn:` bullet is a fact, not an act.
 */
internal fun listedActs(description: String?): List<ScrapedArtist> {
    val lines = description?.lines()?.map { it.trim() }.orEmpty()
    val bullets =
        lines.mapNotNull { line ->
            (BULLET_LINE.find(line) ?: PRESENTED_ACT_LINE.find(line))
                ?.groupValues
                ?.get(1)
                ?.trim()
                ?.takeUnless(FACT_LABEL::containsMatchIn)
        }
    if (bullets.size >= 2) return bullets.map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
    return lines.firstNotNullOfOrNull { WITH_LINE.find(it)?.groupValues?.get(1) }?.let(::performersListed).orEmpty()
}

/** The month and day a recurring night's title carries: `Ü50 Party 01/2027 - 29.01.2027`. */
internal fun withoutDateTail(title: String): String = title.replace(DATE_TAIL, "").replace(MONTH_TAIL, "").trim()

private val BULLET_LINE = Regex("""^(?:●|🎧)\s*(\p{L}[^●🎧\d]{1,60})$""")
private val WITH_LINE = Regex("""^Mit\s+(\p{Lu}.+)$""")

/** A bullet that names an act and presents it after a colon. */
private val PRESENTED_ACT_LINE = Regex("""^•\s*(\p{Lu}[^:•\d]{1,40}):\s+\S""")

private val FACT_LABEL =
    Regex("""^(?:Wann|Wo|Wer|Was|Einlass|Beginn|Tickets?|Preise?|Ort|Datum|Uhrzeit|Location|Infos?|Hinweis)\b""", RegexOption.IGNORE_CASE)
private val DATE_TAIL = Regex("""\s*[-–]?\s*\b\d{1,2}\.\d{1,2}\.\d{4}\s*$""")
private val MONTH_TAIL = Regex("""\s+\d{2}/\d{4}\s*$""")
