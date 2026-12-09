package de.norm.events.scraper.so36

import de.norm.events.event.ArtistRole
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.isNonArtistName
import de.norm.events.scraper.splitSupportActs

/**
 * The acts of a subtitle that is a `+`-joined list of two or more names, read when the title bills nobody: the benefit
 * night `CHOIRS FOR KÄLTEHILFE` names `ok!choir + Dienstag Choir + BVG Choir` (#6216). Each act is a headliner, as
 * none supports another. A support line ([isSupportLine]) bills support acts instead.
 */
internal fun subtitleCoBill(subtitle: String?): List<ScrapedArtist> {
    val line = subtitle?.trim().orEmpty()
    if (isSupportLine(line) || line.split('+').count { it.isNotBlank() } < 2) return emptyList()
    return splitSupportActs(line)
        .filter { it.isNotBlank() && !isNonArtistName(it) }
        .map { ScrapedArtist(name = it, role = ArtistRole.HEADLINER) }
}
