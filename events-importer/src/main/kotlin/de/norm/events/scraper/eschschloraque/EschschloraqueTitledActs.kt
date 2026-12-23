package de.norm.events.scraper.eschschloraque

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.splitSupportActs

/**
 * The DJs a night without a billing line names in its title. A title that opens with `DJ` bills its acts, and a guest is a seat:
 * `DJ Patte + Guest (tba)` bills `Patte` (event 16953). The other two shapes bill an act only when the prose names it.
 * `Aussenborder Vinylsession` bills `Aussenborder` (event 16952), and `Soffy O. & Eva B` bills `Soffy O` and `Eva Be` (event 16951).
 */
internal fun titledDjs(
    title: String,
    description: String?
): List<ScrapedArtist> {
    val prose = description ?: return emptyList()
    val dj = DJ_TITLE.find(title)?.groupValues?.get(1)
    val vinyl = VINYL_SESSION.find(title)?.groupValues?.get(1)
    val names =
        when {
            dj != null -> splitSupportActs(dj).filterIndexed { i, act -> i == 0 || !TITLE_GUEST.matches(act.trim()) }
            vinyl != null -> listOfNotNull(spelledIn(prose, vinyl))
            else -> titledPair(title, prose)
        }
    if (null in names) return emptyList()
    return names
        .filterNotNull()
        .map { it.trim() }
        .filterNot { it.isBlank() || isNonArtistName(it) }
        .map { ScrapedArtist(name = it, role = ArtistRole.DJ, titleDerived = true) }
}

/**
 * The acts of a title that bills two or more, each as the prose spells it, and a guest the title names after `with Special Guest`:
 * `Soffy O. & Eva B with Special Guest Cle` bills `Soffy O`, `Eva Be` and `Cle` (event 21163). The prose need not name the guest.
 */
private fun titledPair(
    title: String,
    prose: String
): List<String?> {
    val guest = TITLED_GUEST.find(title)
    val acts = splitSupportActs(guest?.let { title.substring(0, it.range.first) } ?: title).takeIf { it.size >= 2 } ?: return emptyList()
    return acts.map { spelledIn(prose, it.trim().trimEnd('.')) } + listOfNotNull(guest?.groupValues?.get(1)?.trim())
}

/** A named guest at the end of a title: `with Special Guest Cle`. Group 1 the guest. */
private val TITLED_GUEST = Regex("""\s+(?:with|mit)\s+(?:special\s+)?(?:guests?|gast)\s+(\S.*)$""", RegexOption.IGNORE_CASE)

/** How [prose] spells [name], which may lengthen its last word: `Eva B` is `Eva Be`. `null` when the prose lacks it. */
private fun spelledIn(
    prose: String,
    name: String
): String? =
    name.takeIf { it.length >= MIN_TITLED_NAME }?.let {
        Regex("""(?<![\p{L}\d])${Regex.escape(it)}\p{L}*""", RegexOption.IGNORE_CASE).find(prose)?.value
    }

private const val MIN_TITLED_NAME = 3

/** A title that opens with the `DJ` it bills: `DJ Patte + Guest (tba)`. Group 1 the acts. */
private val DJ_TITLE = Regex("""^DJ\s+(.+)$""", RegexOption.IGNORE_CASE)

/** An unnamed guest seat in a title: `Guest (tba)`, `Gast`, `Guests`. */
private val TITLE_GUEST = Regex("""(?:special\s+)?(?:guests?|gast|gäste)(?:\s*\(\s*tba\s*\))?""", RegexOption.IGNORE_CASE)

/** A record night titled after its DJ: `Aussenborder Vinylsession`. Group 1 the DJ. */
private val VINYL_SESSION = Regex("""^(.+?)\s+vinyl\s*-?\s*sessions?$""", RegexOption.IGNORE_CASE)
