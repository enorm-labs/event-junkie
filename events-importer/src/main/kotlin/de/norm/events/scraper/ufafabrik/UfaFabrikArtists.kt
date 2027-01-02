package de.norm.events.scraper.ufafabrik

import de.norm.events.event.ArtistRole
import de.norm.events.event.EventType
import de.norm.events.scraper.CONJUNCTION_TAIL_MARKERS
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.buildArtistsForEventType
import de.norm.events.scraper.headlinersFromTitle
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.performersBilledWith
import de.norm.events.scraper.stripArtistSuffix
import de.norm.events.scraper.troupeNamedIn

/**
 * The acts of a row. A concert title bills people with the German `mit` and a mid-title `Special Guest`
 * (#3106): `Ulla Meinecke mit Reinmar Henschke` is two acts, the one after `mit` her accompanist and so
 * support, and the guest of `… – special guest: Dotschy Reinhardt` is support too. Local, because at most
 * venues `mit` opens a night's guests, which is why the shared `WITH_FRAME_PATTERN` is opt-in. `Lacrimosa mit Orchester` and `X mit seiner Band` stay one act.
 * A subtitle that bills `<Act> & Special Guest <Guest>` names the acts of a night the title only names
 * (`Balkan Christmas Night`), and a sing-along bills nobody (#3731): a `Karaoke` or `Mitsing-Abend` label, or a title
 * that names the format (`Schalala - Das Mitsingding`, event 10730), whose hosts are named only in the blurb. The title
 * counts too, because the show page's second read has no label. Only an accompanist the blurb names with an instrument is
 * billed: `Begleitet von Stefanie Bonse an der Gitarre` (event 22847). Nor does a show about someone bill anybody, whose subtitle
 * reads `Ein musikalischer Abend über …` (events 12457, 12458): its title names the subject, and the house names the
 * performers only in the blurb. A title act ending in `Party`, `Show`, `Revue` or `Gala` is the show's name, not an act
 * (`Gretchens Christmas Party`, #4419); a subtitle's acts and a special guest still count. A title that ends in the house's
 * own [label] names the night (`ST. PATRICK´S MUSIC & DANCE`, event 22853), and a puppet company in the subtitle plays a
 * story, so `Rabe Socke` is its hero (event 22830).
 *
 * The show page's [description] can confirm that a show's title is its performer's name, or list the cast
 * ([troupeNamedIn]). A subtitle bills a show's performer after `mit` or `by`.
 */
internal fun ufaFabrikArtists(
    title: String,
    subtitle: String?,
    eventType: String,
    label: String? = null,
    description: String? = null
): List<ScrapedArtist> {
    if (listOfNotNull(label, title).any(::isSingAlong)) return accompanist(description)
    if (subtitle != null && listOf(SHOW_ABOUT, PUPPET_COMPANY).any { it.containsMatchIn(subtitle) }) return emptyList()
    if (label != null && title.endsWith(label, ignoreCase = true)) return emptyList()
    if (eventType != EventType.CONCERT.name) return showArtists(title, subtitle, eventType, description)
    if (subtitle != null && SPECIAL_GUEST.find(title) == null && (SPECIAL_GUEST.find(subtitle)?.range?.first ?: 0) > 0) {
        return ufaFabrikArtists(subtitle, null, eventType)
    }
    val cut = SPECIAL_GUEST.find(title)?.takeIf { it.range.first > 0 }
    val billing = cut?.let { title.substring(0, it.range.first) } ?: title
    val guests =
        cut
            ?.let { headlinersFromTitle(title.substring(it.range.last + 1)) }
            .orEmpty()
            .map { it.copy(role = ArtistRole.SUPPORT) }
    val (fromTitle, fromSubtitle) = buildArtistsForEventType(billing, subtitle, eventType).partition { it.titleDerived }
    val headliners = fromTitle.filterNot { SHOW_TITLE.containsMatchIn(it.name) }.flatMap(::splitAtMit)
    return headliners + guests.flatMap(::splitAtMit) + fromSubtitle
}

private fun showArtists(
    title: String,
    subtitle: String?,
    eventType: String,
    description: String?
): List<ScrapedArtist> =
    buildArtistsForEventType(title, subtitle, eventType, description)
        .ifEmpty { performersBilledWith(subtitle) }
        .ifEmpty { listOfNotNull(subtitle?.let { BY_ACT.find(it) }?.let { ScrapedArtist(name = it.groupValues[1]) }) }
        .ifEmpty { listOfNotNull(title.takeIf { it.isPerformerIn(description) }?.let { ScrapedArtist(name = it) }) }
        .ifEmpty { troupeNamedIn(description) }

/** Whether the blurb speaks of an appearance by the one-word title: `Bei einem Auftritt von Hieronymus` (event 22854). */
private fun String.isPerformerIn(description: String?): Boolean =
    ONE_WORD.matches(this) && description != null && Regex("""\bAuftritt(?:e|en|s)?\s+von\s+${Regex.escape(this)}\b""").containsMatchIn(description)

internal fun isSingAlong(text: String): Boolean = SING_ALONG.containsMatchIn(text)

private fun accompanist(description: String?): List<ScrapedArtist> =
    listOfNotNull(description?.let { ACCOMPANIST.find(it) }?.let { ScrapedArtist(name = it.groupValues[1]) })

private fun splitAtMit(artist: ScrapedArtist): List<ScrapedArtist> {
    val cuts = MIT.findAll(artist.name).filterNot { it.groupValues[1].lowercase() in MIT_TAIL_MARKERS }.toList()
    if (cuts.isEmpty()) return listOf(artist)
    val bounds = listOf(0) + cuts.flatMap { listOf(it.range.first, it.range.last + 1 - it.groupValues[1].length) } + artist.name.length
    return bounds
        .chunked(2)
        .map { (from, to) -> stripArtistSuffix(artist.name.substring(from, to)) }
        .filterNot { it.isBlank() || isNonArtistName(it) }
        .mapIndexed { index, name -> artist.copy(name = name, role = if (index == 0) artist.role else ArtistRole.SUPPORT) }
}

/** A mid-title guest credit, after a dash, `&`, `+`, a comma or `mit`; the guests follow. */
private val SPECIAL_GUEST =
    Regex("""\s*(?:(?:[-–—&+,]|\bmit\b)\s*)?\bspecial\s+guests?\b\s*:?\s*""", RegexOption.IGNORE_CASE)

/** A night where the audience sings: `Karaoke`, `Mitsing-Abend`, `Das Mitsingding`. */
private val SING_ALONG = Regex("karaoke|mitsing", RegexOption.IGNORE_CASE)

/** `Ein Abend über …`, `Ein musikalischer Abend für …`: a show about a person, not a billing. */
private val SHOW_ABOUT = Regex("""^\s*ein(?:\s+\p{L}+)?\s+abend\s+(?:über|für)\b""", RegexOption.IGNORE_CASE)

/** `Kammerpuppenspiele Bielefeld`: the company, in the subtitle of a story. */
private val PUPPET_COMPANY = Regex("""puppenspiele|puppentheater|figurentheater""", RegexOption.IGNORE_CASE)

/** `A video cabaret by martinmarion` (event 22844): the act spells its stage name as one word. */
private val BY_ACT = Regex("""\bby\s+(\S+(?:\s\S+)?)\s*$""")

private val ONE_WORD = Regex("""\p{Lu}\p{Ll}+""")

private val ACCOMPANIST = Regex("""\bBegleitet von (\p{Lu}[\p{L}'’-]+(?:\s\p{Lu}[\p{L}'’-]+)+) an der \p{Lu}""")

/** The last word of a show's name, not an act's. `Night` is not one: `Balkan Christmas Night` bills its acts in the subtitle. */
private val SHOW_TITLE = Regex("""\b(?:party|show|revue|gala)\s*$""", RegexOption.IGNORE_CASE)

/** A ` mit ` between two acts; the group is the next word, which can keep the name whole. */
private val MIT = Regex("""\s+mit\s+(\S+)""", RegexOption.IGNORE_CASE)

/** The shared band-tail words plus German possessives: `X mit seiner Band` is one act. */
private val MIT_TAIL_MARKERS: Set<String> = CONJUNCTION_TAIL_MARKERS + setOf("seiner", "seinem", "ihrer", "ihrem", "seinen", "ihren")
