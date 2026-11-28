package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.enrichment.LookupPass
import de.norm.events.wikimedia.WikimediaUnavailableException
import kotlin.time.TimeMark

/** One Wikimedia read pass, and how many of its stored rows the read counted. */
internal data class WikidataReads(
    val pass: LookupPass,
    val counted: Int
)

/**
 * Runs [read] over [candidates] as one [LookupPass]. A `null` stops the pass, `true` counts the row,
 * and an unanswered Wikimedia request fails only that row.
 */
internal suspend fun drainWikidataReads(
    pass: String,
    candidates: List<ArtistEntity>,
    deadline: TimeMark,
    read: suspend (ArtistEntity) -> Boolean?
): WikidataReads {
    var counted = 0
    val result =
        LookupPass.drain(pass, candidates, deadline) { artist ->
            try {
                when (read(artist)) {
                    null -> LookupPass.Row.Stop
                    true -> LookupPass.Row.Stored.also { counted++ }
                    false -> LookupPass.Row.Stored
                }
            } catch (e: WikimediaUnavailableException) {
                LookupPass.Row.Failed(e)
            }
        }
    return WikidataReads(result, counted)
}
