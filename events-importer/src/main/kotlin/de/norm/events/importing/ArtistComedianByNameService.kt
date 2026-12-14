package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistOccupationRepository
import de.norm.events.enrichment.LookupPass
import de.norm.events.musicbrainz.MusicBrainzMatcher
import de.norm.events.wikimedia.WikidataPerson
import de.norm.events.wikimedia.WikimediaClient
import de.norm.events.wikimedia.WikimediaProperties
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import java.time.Clock
import kotlin.time.TimeMark

/**
 * The comedian flag of an act without an EXACT MusicBrainz match, from a Wikidata search by its exact
 * name (ADR-063, #5733). Only a headliner of a night not over whose type is the venue's default is
 * read, because only there does the flag change anything ([PerformerTyping]).
 *
 * Stores `comedian` and nothing else: no item, link or label comes from an identity nobody verified.
 * Runs on [ArtistLookupSweep]'s tick after the occupation read, two requests a row at the Wikimedia
 * pace, [WikimediaProperties.occupationMaxPerRun] rows a tick, read again after
 * [WikimediaProperties.rereadAfter].
 */
@Service
class ArtistComedianByNameService(
    private val occupations: ArtistOccupationRepository,
    private val wikimedia: WikimediaClient,
    private val properties: WikimediaProperties,
    private val clock: Clock = Clock.systemUTC()
) {
    private val logger = KotlinLogging.logger {}

    /** Reads the unread rows, then the stale ones; [LookupPass.OFF] when the Wikimedia reads are off. */
    suspend fun sweep(deadline: TimeMark = LookupPass.noDeadline()): LookupPass {
        if (!properties.enabled) return LookupPass.OFF
        val candidates = occupations.findComedianByNameReads(properties.occupationMaxPerRun, properties.staleBefore(clock)).toList()
        val (pass, comedians) = drainWikidataReads("Comedian name read", candidates, deadline, ::read)
        if (candidates.isNotEmpty()) logger.info { "$comedians comedian(s) among ${pass.stored} name(s) read" }
        return pass
    }

    private suspend fun read(artist: ArtistEntity): Boolean? {
        val people = wikimedia.peopleNamed(artist.name, PerformerTyping.COMEDY_OCCUPATIONS) ?: return null
        val comedian = isComedian(artist.name, people)
        logger.info { "Wikidata name search for '${artist.name}': ${people.size} hit(s), comedian $comedian" }
        occupations.storeComedianByName(artist.requiredId(), comedian, clock.instant())
        return comedian
    }

    companion object {
        /** Germany, Austria, Switzerland: the `P27` citizenships that narrow several namesakes to one. */
        val DACH = setOf("Q183", "Q40", "Q39")

        /**
         * True when exactly one of [people] is a human comedian with a label that folds to [name], as
         * ADR-031 folds a MusicBrainz name. Several are narrowed to a German, Austrian or Swiss citizen,
         * and exactly one left is a comedian. An alias is never enough.
         */
        fun isComedian(
            name: String,
            people: List<WikidataPerson>
        ): Boolean {
            val folded = MusicBrainzMatcher.fold(name)
            val matches =
                people.filter { person ->
                    WikidataPerson.HUMAN in person.instanceOf &&
                        person.occupations.any { it in PerformerTyping.COMEDY_OCCUPATIONS } &&
                        person.labels.any { MusicBrainzMatcher.fold(it) == folded }
                }
            return matches.size == 1 || matches.count { person -> person.citizenships.any { it in DACH } } == 1
        }
    }
}
