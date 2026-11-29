package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.enrichment.LookupPass
import de.norm.events.wikimedia.WikimediaProperties
import de.norm.events.wikimedia.WikimediaUnavailableException
import de.norm.events.wikimedia.wikidataIdOf
import java.time.Clock
import java.time.Instant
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

/** The instant a row read before is read again after, so a fix on Wikidata reaches us (#5253). */
internal fun WikimediaProperties.staleBefore(clock: Clock): Instant = clock.instant().minus(rereadAfter)

/** The Wikidata item id in a candidate row's link, or null when the link names none. */
internal fun ArtistEntity.candidateWikidataId(): String? = wikidataIdOf(requireNotNull(wikidataUrl) { "A candidate row has a Wikidata link" })
