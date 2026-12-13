package de.norm.events.scraper.waschhaus

import de.norm.events.common.deshout
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.classifyByTitleKeyword
import de.norm.events.scraper.isNonArtistName

/**
 * The acts of a concert whose subtitle is its lineup, a comma list of two or more names: `SUBWAY TO SALLY, FIDDLER’S GREEN,
 * MANNTRA` (event 17817), `mit Badmómzjay, Vicky, Domiziana u.v.m.` (event 17918). Only commas split it, so
 * `Mr. Hurley und die Pulveraffen` stays one band (event 17940). Every name must be name-shaped and repeated in the
 * description, so a tour name or a slogan with a comma bills nobody.
 */
internal fun subtitleLineup(
    subtitle: String?,
    description: String?
): List<ScrapedArtist> {
    if (subtitle == null || description == null || '\n' in subtitle) return emptyList()
    val names =
        subtitle
            .trim()
            .replace(LIST_OPENER, "")
            .replace(LIST_CLOSER, "")
            .split(',')
            .map { it.trim() }
    val repeated =
        names.all { name ->
            NAME_SHAPE.matches(name) &&
                Regex("""(?<![\p{L}\p{N}])${Regex.escape(name)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE).containsMatchIn(description)
        }
    if (names.size < 2 || !repeated) return emptyList()
    return names.filterNot(::isNonArtistName).map { ScrapedArtist(name = deshout(it), role = ArtistRole.HEADLINER) }
}

/**
 * The comedian of a `Wort+` night titled with the performer and subtitled with the programme in quotes: `HORST EVERS`
 * and `"So gesehen natürlich lustig"` (event 17844), `Der Physiopath` and `„Machen Sie sich bitte frei!“` (event 17807).
 * A format's title bills nobody: `Comedyflash`, `NightWash Live`, `QUATSCH COMEDY CLUB`. [FORMAT_TITLE] reads the house's
 * own formats, which the shared stop lists do not know as one word.
 */
internal fun programmeComedian(
    title: String,
    subtitle: String?,
    eventType: String?
): List<ScrapedArtist> {
    if (eventType != EventType.COMEDY.name || subtitle == null || !QUOTED.matches(subtitle.trim())) return emptyList()
    val name = title.trim()
    if (!NAME_SHAPE.matches(name) || isFormatTitle(name)) return emptyList()
    return listOf(ScrapedArtist(name = deshout(name), role = ArtistRole.HEADLINER, titleDerived = true))
}

private fun isFormatTitle(name: String): Boolean = isNonArtistName(name) || classifyByTitleKeyword(name) != null || FORMAT_TITLE.containsMatchIn(name)

/** The promoter a `Präsentiert von` logo links to, by the link's host. Radio stations there are media partners, not promoters. */
internal val PRESENTER_HOSTS = mapOf("wunderlich-music.de" to "Wunderlich Music")

/** One to six words of letters, as a name is written: `Mr. Hurley und die Pulveraffen`, `FIDDLER’S GREEN`. */
private val NAME_SHAPE = Regex("""^[\p{L}'’.&-]+(?:\h+[\p{L}'’.&-]+){0,5}$""")

private val LIST_OPENER = Regex("""^mit\h+""", RegexOption.IGNORE_CASE)
private val LIST_CLOSER = Regex("""\h*(?:u\.\h?v\.\h?m\.?|und viele mehr)$""", RegexOption.IGNORE_CASE)

/** A format word anywhere in a comedy title: `Comedyflash`, `NightWash Live`. */
private val FORMAT_TITLE = Regex("""comedy|nightwash|slam|show|mixed""", RegexOption.IGNORE_CASE)

/** A subtitle that is wholly one quotation, with an optional bracketed note after it: `„Bananen sind aus“ (aktuelle Texte, Bier)`. */
private val QUOTED = Regex("""^[„“"»][^„“”"»«]+[“”"«](?:\h*\([^()]+\))?$""")
