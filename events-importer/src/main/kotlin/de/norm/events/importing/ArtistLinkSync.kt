package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistLinkStore
import de.norm.events.artist.DiscogsMatch
import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.artist.artistSlugFor
import de.norm.events.artist.links
import de.norm.events.common.ArtistLinkKind
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.artistProfileLink
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

private val logger = KotlinLogging.logger {}

/**
 * Fills the empty link columns of an act from the links its venue prints beside it (#5564). Runs within the caller's transaction.
 *
 * An artist row is shared by every venue that bills the name, so a link can land on a namesake. [refusalOf] lists the rows that
 * take none for that reason.
 */
@Component
class ArtistLinkSync(
    private val linkStore: ArtistLinkStore
) {
    /** @param artistCache artist slug to row, as [ArtistAssociationSync.resolveAllArtists] returns it. */
    suspend fun fillLinks(
        billed: Map<String, List<ScrapedArtist>>,
        artistCache: Map<String, ArtistEntity>
    ) {
        val linksByArtist =
            billed
                .flatMap { (sourceId, acts) -> acts.filter { it.links.isNotEmpty() }.map { artistCache[artistSlugFor(it.name, sourceId)] to it.links } }
                .mapNotNull { (artist, links) -> artist?.id?.let { Triple(it, artist, links) } }
                .groupBy({ it.first to it.second }, { it.third })
        if (linksByArtist.isEmpty()) return

        val refusedKinds = linkStore.refusedKinds(linksByArtist.keys.map { it.first })
        val (refused, eligible) = linksByArtist.entries.partition { (key, scraped) -> refusalOf(key.second, scraped) != null }
        // In id order, so two imports that fill the same acts cannot lock the rows crosswise.
        val filled =
            eligible.sortedBy { it.key.first }.sumOf { (key, scraped) ->
                val (id, artist) = key
                val open = scraped.flatMap { it.entries }.associate { it.toPair() } - artist.links().keys - refusedKinds[id].orEmpty()
                linkStore.fillEmpty(id, open)
                open.size
            }
        val skipped = refused.groupingBy { (key, scraped) -> refusalOf(key.second, scraped) }.eachCount()
        logger.info { "Filled $filled artist link(s) from the venue's page; acts skipped: $skipped" }
    }
}

/** Why an act takes no link from a venue's page. */
internal enum class LinkRefusal {
    /** A name of one word, which several acts carry too easily. */
    SINGLE_WORD_NAME,

    /** A lookup has not answered yet. A later import fills the links. */
    NOT_LOOKED_UP,

    /** MusicBrainz or Discogs knows several acts of this name. */
    AMBIGUOUS_NAME,

    /** The row holds another profile of the same kind, or this run's events disagree. */
    OTHER_PROFILE
}

internal fun refusalOf(
    artist: ArtistEntity,
    scraped: List<Map<ArtistLinkKind, String>>
): LinkRefusal? =
    when {
        artist.name
            .trim()
            .split(WHITESPACE)
            .size < 2 -> LinkRefusal.SINGLE_WORD_NAME

        artist.musicbrainzMatch == MusicBrainzMatch.AMBIGUOUS.name || artist.discogsMatch == DiscogsMatch.AMBIGUOUS.name -> LinkRefusal.AMBIGUOUS_NAME

        !artist.isLookedUp() -> LinkRefusal.NOT_LOOKED_UP

        disagree(artist.links(), scraped) -> LinkRefusal.OTHER_PROFILE

        else -> null
    }

/** Whether the verdict is in and, for an EXACT one, its own links are on the row to compare with. */
private fun ArtistEntity.isLookedUp(): Boolean =
    when (musicbrainzMatch) {
        MusicBrainzMatch.EXACT.name -> musicbrainzEnrichedAt?.let { read -> musicbrainzCheckedAt?.let { it <= read } } == true
        MusicBrainzMatch.NONE.name -> true
        else -> false
    }

private fun disagree(
    stored: Map<ArtistLinkKind, String>,
    scraped: List<Map<ArtistLinkKind, String>>
): Boolean =
    (scraped + stored.mapValues { (_, url) -> artistProfileLink(url)?.second ?: url })
        .flatMap { it.entries }
        .groupBy({ it.key }, { it.value.lowercase() })
        .any { (kind, urls) -> scraped.any { kind in it } && urls.distinct().size > 1 }

private val WHITESPACE = Regex("""\s+""")
