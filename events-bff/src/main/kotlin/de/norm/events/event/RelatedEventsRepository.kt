package de.norm.events.event

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.bindAll
import de.norm.events.event.EventSearchRepository.Companion.START_TIME_TIEBREAKER
import de.norm.events.event.EventSearchRepository.Companion.TIEBREAK
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository

/**
 * The scoring query behind "More like this" (#359, #3337, #3338, #6939). It takes its "not over" rule, its type filter and its
 * tiebreak from [EventSearchRepository], so a suggestion is always a row the list would show, in the list's own order on a tie.
 */
@Repository
class RelatedEventsRepository(
    private val databaseClient: DatabaseClient,
    private val eventSearchRepository: EventSearchRepository
) {
    /**
     * Up to [limit] events that are not over, of the same family as the [seed]'s type, and sharing an
     * artist, a promoter, its venue, a genre tag or a similar title with it, best match first (#359, #3337,
     * #3338). Each branch of the union starts from an index. A date near the seed's and the same type raise
     * a match, and never make one. Ties fall to the earliest date, then to the list's own order. The seed's
     * own night at its venue is left out (#6939), and so is an event that will not take place on its date (#7683).
     */
    suspend fun related(
        seed: EventEntity,
        limit: Int
    ): List<Long> {
        val params =
            mutableMapOf<String, Any>(
                "eventId" to seed.requiredId(),
                "venueId" to seed.venueId,
                "title" to seed.title,
                "eventType" to seed.eventType,
                "eventDate" to seed.eventDate
            )
        val liveWhere = eventSearchRepository.buildWhereClause(EventFilter(), params, bySimilarity = false)
        val where = eventSearchRepository.buildWhereClause(EventFilter(eventTypes = typeFamily(seed.eventType)), params, bySimilarity = false)
        // Grouped by the primary key, so the ORDER BY may read the row's other columns.
        return databaseClient
            .sql(
                "${relatedTagWeights(liveWhere)} SELECT e.id FROM ($RELATED_MATCHES) m JOIN $EVENTS_SCHEMA.event e ON e.id = m.id " +
                    "$where AND e.id <> :eventId AND $NOT_THE_SAME_NIGHT AND $TAKES_PLACE " +
                    "GROUP BY e.id ORDER BY $RELATED_SCORE DESC, e.event_date ASC, $START_TIME_TIEBREAKER, $TIEBREAK " +
                    "LIMIT :limit"
            ).bindAll(params)
            .bind("seed", eventSearchRepository.tiebreakSeed())
            .bind("limit", limit)
            .eventIds()
    }

    companion object {
        /** What one shared artist, one shared promoter, a similar title, the shared venue and the exact same type add to a related event's score. */
        private const val ARTIST_WEIGHT = 6
        private const val PROMOTER_WEIGHT = 4
        private const val TITLE_WEIGHT = 3
        private const val VENUE_WEIGHT = 1
        private const val SAME_TYPE_WEIGHT = 0.5

        /** A title is a series match at this trigram similarity, the threshold `TextSearch` uses too. */
        private const val TITLE_SIMILARITY = 0.5

        /** The bonus a match gets for a date this many days from the seed's, or fewer. */
        private const val NEAR_DAYS = 7
        private const val NEAR_WEIGHT = 1
        private const val SOON_DAYS = 21
        private const val SOON_WEIGHT = 0.5

        /** The folded title as `idx_event_title_search_trgm` indexes it, so the `%` operator reaches the index. */
        private fun titleKey(alias: String) = "replace($alias.title_search, ' ', '')"

        /**
         * A suggestion is an invitation to go, so a cancelled event and a postponed one, which has no date yet, are none (#7683).
         * A relocated event still takes place. In SQL, not after it, so the limit fills with events that take place.
         */
        private val TAKES_PLACE = "e.status NOT IN ('${EventStatus.CANCELLED.name}', '${EventStatus.POSTPONED.name}')"

        /** The night's own dates are the event page's "More dates" (#6931), so they are no suggestion (#6939). */
        private val NOT_THE_SAME_NIGHT = "NOT (e.venue_id = :venueId AND ${seriesKey("e.title")} = ${seriesKey(":title")})"

        /**
         * One row per signal a candidate shares with the seed, with its weight. `%` takes the
         * `pg_trgm` default of 0.3 to reach the index, and the similarity test then holds it to [TITLE_SIMILARITY].
         */
        private val RELATED_MATCHES =
            listOf(
                "SELECT other.event_id AS id, CAST($ARTIST_WEIGHT AS float8) AS weight FROM $EVENTS_SCHEMA.event_artist own " +
                    "JOIN $EVENTS_SCHEMA.event_artist other ON other.artist_id = own.artist_id WHERE own.event_id = :eventId",
                "SELECT other.event_id, $PROMOTER_WEIGHT FROM $EVENTS_SCHEMA.event_promoter own " +
                    "JOIN $EVENTS_SCHEMA.event_promoter other ON other.promoter_id = own.promoter_id WHERE own.event_id = :eventId",
                "SELECT x.id, $VENUE_WEIGHT FROM $EVENTS_SCHEMA.event x WHERE x.venue_id = :venueId",
                "SELECT other.event_id, tw.weight FROM tag_weight tw " +
                    "JOIN $EVENTS_SCHEMA.event_genre_tag other ON other.genre_tag_id = tw.genre_tag_id",
                "SELECT x.id, $TITLE_WEIGHT FROM $EVENTS_SCHEMA.event own JOIN $EVENTS_SCHEMA.event x " +
                    "ON ${titleKey("x")} OPERATOR($EVENTS_SCHEMA.%) ${titleKey("own")} WHERE own.id = :eventId " +
                    "AND $EVENTS_SCHEMA.similarity(${titleKey("x")}, ${titleKey("own")}) >= $TITLE_SIMILARITY"
            ).joinToString(" UNION ALL ")

        /** The bonus for a date near the seed's; the date difference is in days. */
        private const val DATE_BONUS =
            "CASE WHEN abs(e.event_date - :eventDate) <= $NEAR_DAYS THEN $NEAR_WEIGHT " +
                "WHEN abs(e.event_date - :eventDate) <= $SOON_DAYS THEN $SOON_WEIGHT ELSE 0 END"

        /**
         * The sum of the matches, plus the bonuses, which only raise a match. Rounded, because float
         * sums in another order differ in the last bit.
         */
        private const val RELATED_SCORE =
            "round((SUM(m.weight) + CASE WHEN e.event_type = :eventType THEN $SAME_TYPE_WEIGHT ELSE 0 END + $DATE_BONUS)::numeric, 6)"

        /**
         * A shared tag's weight: its IDF over the events that are not over, as [liveWhere] selects
         * them, so a rare tag outweighs a common one.
         */
        private fun relatedTagWeights(liveWhere: String) =
            "WITH live AS (SELECT e.id FROM $EVENTS_SCHEMA.event e $liveWhere), " +
                "tag_weight AS (SELECT g.genre_tag_id, 1 + ln((SELECT count(DISTINCT t.event_id) FROM $EVENTS_SCHEMA.event_genre_tag t " +
                "WHERE t.event_id IN (SELECT id FROM live))::float8 / count(*)) AS weight FROM $EVENTS_SCHEMA.event_genre_tag g " +
                "WHERE g.event_id IN (SELECT id FROM live) AND g.genre_tag_id IN " +
                "(SELECT genre_tag_id FROM $EVENTS_SCHEMA.event_genre_tag WHERE event_id = :eventId) GROUP BY g.genre_tag_id)"

        /** The kinds of event that suggest each other on an event page (#3337). A type in none is its own family. */
        private val TYPE_FAMILIES: List<Set<EventType>> =
            listOf(
                setOf(EventType.CONCERT, EventType.FESTIVAL, EventType.PARTY),
                setOf(EventType.SHOW, EventType.COMEDY, EventType.READING, EventType.QUIZ),
                setOf(EventType.SCREENING, EventType.EXHIBITION),
                setOf(EventType.OTHER)
            )

        /** The type names of [eventType]'s family, [eventType] included. */
        private fun typeFamily(eventType: String): List<String> =
            TYPE_FAMILIES.firstOrNull { family -> family.any { it.name == eventType } }?.map { it.name } ?: listOf(eventType)
    }
}
