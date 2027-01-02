package de.norm.events.artist

import de.norm.events.common.change
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

/** The [slug] an artist gets, and the artist [besideId] that holds the plain slug of the same name, or null when the artist got the plain one. */
data class AssignedArtistSlug(
    val slug: String,
    val besideId: Long? = null
)

/** Picks the slug of an artist an admin write creates or renames, and keeps the slug a rename leaves (#3289). */
@Component
class ArtistSlugAssigner(
    private val artistRepository: ArtistRepository,
    private val slugAliasStore: ArtistSlugAliasStore
) {
    private val logger = KotlinLogging.logger {}

    /**
     * The slug for [name]: its plain slug when no other artist holds it, as its own or as a former slug. The import
     * resolves a former slug to its artist, so a second artist under it would never be billed (#3289).
     *
     * With [homonym] a taken plain slug gives the first free `-2`, `-3`, … (#8000). A number that an artist holds, or that
     * an override entry reserves for an act whose row may not exist yet, is not free. What [renamedId] itself holds or held
     * is free to it.
     *
     * The import does not read the flag: it still sends the bare name to the plain slug. A venue that bills the second act
     * needs a `SOURCE_ARTIST_SLUG_OVERRIDES` entry.
     *
     * @throws DuplicateArtistSlugException if another artist holds the plain slug and [homonym] is false.
     */
    suspend fun assign(
        name: String,
        homonym: Boolean,
        renamedId: Long? = null
    ): AssignedArtistSlug {
        val plain = artistSlugFor(name)
        val holder = holderOf(plain)?.takeIf { it.artist.id != renamedId } ?: return AssignedArtistSlug(plain)
        if (!homonym) throw DuplicateArtistSlugException(name, plain, holder.artist, isFormerSlug = holder.isFormerSlug)
        var number = 2
        while (!isFree("$plain-$number", renamedId)) number++
        return AssignedArtistSlug("$plain-$number", besideId = holder.artist.id)
    }

    /** Records [oldSlug] as an alias of artist [id], and drops [newSlug] from its aliases when the rename takes it back. */
    suspend fun keepOldSlug(
        id: Long,
        oldSlug: String,
        newSlug: String
    ) {
        if (slugAliasStore.remove(newSlug, id)) logger.change { "Artist $id took its former slug '$newSlug' back" }
        if (slugAliasStore.add(oldSlug, id)) logger.change { "Kept the former slug '$oldSlug' of artist $id as an alias: the import resolves it to $newSlug" }
    }

    private suspend fun isFree(
        slug: String,
        renamedId: Long?
    ): Boolean {
        val holder = holderOf(slug) ?: return !isReservedArtistSlug(slug)
        return holder.artist.id == renamedId
    }

    private suspend fun holderOf(slug: String): SlugHolder? =
        artistRepository.findBySlug(slug)?.let { SlugHolder(it, isFormerSlug = false) }
            ?: slugAliasStore.artistIdOf(slug)?.let { artistRepository.findById(it) }?.let { SlugHolder(it, isFormerSlug = true) }

    private class SlugHolder(
        val artist: ArtistEntity,
        val isFormerSlug: Boolean
    )
}
