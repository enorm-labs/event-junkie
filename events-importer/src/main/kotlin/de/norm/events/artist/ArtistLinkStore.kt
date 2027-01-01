package de.norm.events.artist

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.ArtistLinkKind
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository

/**
 * The links a venue's page fills, and the kinds an operator removed (#5564). No automatic fill writes a refused kind.
 * A class, not derived queries, because `ArtistRepository` is at detekt's function cap.
 */
@Repository
class ArtistLinkStore(
    private val databaseClient: DatabaseClient
) {
    private val logger = KotlinLogging.logger {}

    /** Refuses each kind an operator's edit of artist [artistId] removed, and lifts the refusal of each kind it holds [after]. */
    suspend fun recordEdit(
        artistId: Long,
        before: Set<ArtistLinkKind>,
        after: Set<ArtistLinkKind>
    ) {
        (before - after).forEach { kind ->
            refuse(artistId, kind)
            logger.info { "The ${kind.key} link of artist $artistId was removed: no import or lookup fills it again" }
        }
        after.forEach { kind -> if (lift(artistId, kind)) logger.info { "The ${kind.key} link of artist $artistId was set again: lifted its refusal" } }
    }

    /** The refused kinds of each of [artistIds]. An artist without one is absent. */
    suspend fun refusedKinds(artistIds: Collection<Long>): Map<Long, Set<ArtistLinkKind>> =
        if (artistIds.isEmpty()) {
            emptyMap()
        } else {
            databaseClient
                .sql("SELECT artist_id, kind FROM $EVENTS_SCHEMA.artist_link_refusal WHERE artist_id IN (:ids)")
                .bind("ids", artistIds)
                .map { row, _ ->
                    val kind = requireNotNull(row.get("kind", String::class.java))
                    requireNotNull(row.get("artist_id", Number::class.java)).toLong() to ArtistLinkKind.valueOf(kind.uppercase())
                }.all()
                .asFlow()
                .toList()
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, kinds) -> kinds.toSet() }
        }

    /** Records that an operator removed the [kind] link of artist [artistId]. */
    suspend fun refuse(
        artistId: Long,
        kind: ArtistLinkKind
    ) {
        databaseClient
            .sql("INSERT INTO $EVENTS_SCHEMA.artist_link_refusal (artist_id, kind) VALUES (:artistId, :kind) ON CONFLICT DO NOTHING")
            .bind("artistId", artistId)
            .bind("kind", kind.key)
            .fetch()
            .rowsUpdated()
            .awaitSingle()
    }

    /** Lifts the refusal of [kind] for artist [artistId]. True when there was one. */
    suspend fun lift(
        artistId: Long,
        kind: ArtistLinkKind
    ): Boolean =
        databaseClient
            .sql("DELETE FROM $EVENTS_SCHEMA.artist_link_refusal WHERE artist_id = :artistId AND kind = :kind")
            .bind("artistId", artistId)
            .bind("kind", kind.key)
            .fetch()
            .rowsUpdated()
            .awaitSingle() > 0

    /** Writes each of [links] into its column where that column is empty. A stored value stays. */
    suspend fun fillEmpty(
        artistId: Long,
        links: Map<ArtistLinkKind, String>
    ) {
        if (links.isEmpty()) return
        val assignments = links.keys.joinToString { "${it.column} = COALESCE(${it.column}, :${it.key})" }
        var spec = databaseClient.sql("UPDATE $EVENTS_SCHEMA.artist SET $assignments WHERE id = :id").bind("id", artistId)
        links.forEach { (kind, url) -> spec = spec.bind(kind.key, url) }
        spec.fetch().rowsUpdated().awaitSingle()
    }
}

/** The stored link of each kind this row has. */
fun ArtistEntity.links(): Map<ArtistLinkKind, String> = ArtistLinkKind.entries.mapNotNull { kind -> link(kind)?.let { kind to it } }.toMap()

private fun ArtistEntity.link(kind: ArtistLinkKind): String? =
    when (kind) {
        ArtistLinkKind.WEBSITE -> websiteUrl
        ArtistLinkKind.FACEBOOK -> facebookUrl
        ArtistLinkKind.INSTAGRAM -> instagramUrl
        ArtistLinkKind.YOUTUBE -> youtubeUrl
        ArtistLinkKind.BANDCAMP -> bandcampUrl
        ArtistLinkKind.SOUNDCLOUD -> soundcloudUrl
        ArtistLinkKind.DISCOGS -> discogsUrl
        ArtistLinkKind.WIKIDATA -> wikidataUrl
        ArtistLinkKind.RESIDENT_ADVISOR -> residentAdvisorUrl
        ArtistLinkKind.SPOTIFY -> spotifyUrl
        ArtistLinkKind.DEEZER -> deezerUrl
    }?.takeIf { it.isNotBlank() }
