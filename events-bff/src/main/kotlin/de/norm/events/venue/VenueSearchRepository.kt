package de.norm.events.venue

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.NameListOrder
import de.norm.events.common.NextThirtyDays
import de.norm.events.common.TextSearch
import de.norm.events.common.bindAll
import de.norm.events.common.countQuery
import de.norm.events.common.required
import io.r2dbc.spi.Readable
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.data.domain.Pageable
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The venue list's criteria, normalised so that two orders of the same values share a cache entry.
 * Within one list any value matches, except [characters], where a venue needs every tag; across lists every list must match.
 */
data class VenueFilter(
    val query: String? = null,
    val districts: List<String> = emptyList(),
    val types: List<String> = emptyList(),
    val families: List<String> = emptyList(),
    val eventTypes: List<String> = emptyList(),
    val characters: List<String> = emptyList(),
    /** `full`, `partial` or null for any; see [WHEELCHAIR_TAGS] (#7094). */
    val wheelchair: String? = null,
    /** `true` only imported venues, `false` only the others, `null` both (#2766). */
    val imported: Boolean? = null,
    /** `false` only the venues still open, `true` only those closed for good (ADR-046). */
    val closed: Boolean = false
) {
    companion object {
        /**
         * The wheelchair levels each `wheelchair` value accepts. `partial` means at least partly, so a visitor who manages one step
         * does not have to pick both levels. A value not here matches nothing, like an unknown tag.
         */
        val WHEELCHAIR_TAGS: Map<String, List<String>> =
            mapOf(
                "full" to listOf(VenueCharacterTag.WHEELCHAIR_ACCESSIBLE.slug),
                "partial" to listOf(VenueCharacterTag.WHEELCHAIR_ACCESSIBLE.slug, VenueCharacterTag.PARTLY_WHEELCHAIR_ACCESSIBLE.slug)
            )

        /** Blank values drop out; the rest are trimmed, de-duplicated and sorted. */
        fun normalized(values: List<String>?): List<String> =
            values
                .orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
    }
}

/**
 * One venue on a list page: its id, how many of its events are still to come, how many start in [NextThirtyDays], and whether we
 * import its events at all.
 */
data class VenueListRow(
    val id: Long,
    val upcomingEventCount: Int,
    val upcomingNext30DaysCount: Int,
    val imported: Boolean = true
)

/** An ordered page of [VenueListRow] plus the total count of matches across all pages. */
data class VenueListPage(
    val rows: List<VenueListRow>,
    val total: Long
)

/**
 * The venue list query: a name search ([TextSearch]), the districts, the character tags and the array filters of [VenueFilter], ordered
 * by name or by the events in [NextThirtyDays] (#360, #2694). The same shape as `PromoterSearchRepository`, for the same reasons: the
 * counts are correlated subqueries, every order ends in `name, id`, and names sort case-folded because the database collation is `C`.
 */
@Repository
class VenueSearchRepository(
    private val databaseClient: DatabaseClient
) {
    private val order = NameListOrder("v.name", SORT_COLUMNS, TIEBREAKER)

    suspend fun search(
        filter: VenueFilter,
        now: LocalDateTime,
        pageable: Pageable,
        countCap: Int? = null
    ): VenueListPage =
        TextSearch.strictThenSimilar(filter.query, found = { it.total > 0 }) { bySimilarity -> search(filter, bySimilarity, now, pageable, countCap) }

    /**
     * For each character tag, how many venues match [filter] and also carry that tag (#2671). A tag no match carries is absent.
     * One query on the same pass the list takes: the grouping set `()` is the list's total, so a name search that only
     * matches by similarity counts those venues, as the list shows them.
     *
     * The wheelchair levels are a choice of one, not a tag to add, so they are counted without [VenueFilter.wheelchair]: each
     * shows what choosing it instead would leave (#7094).
     */
    suspend fun featureCounts(
        filter: VenueFilter,
        today: LocalDate
    ): Map<String, Long> {
        val counts = featureCountsOnePass(filter, today)
        if (filter.wheelchair == null) return counts
        val levels = VenueCharacterTag.WHEELCHAIR_LEVELS.map { it.slug }.toSet()
        val withoutChoice = featureCountsOnePass(filter.copy(wheelchair = null), today).filterKeys { it in levels }
        return counts.filterKeys { it !in levels } + withoutChoice
    }

    private suspend fun featureCountsOnePass(
        filter: VenueFilter,
        today: LocalDate
    ): Map<String, Long> =
        TextSearch
            .strictThenSimilar(filter.query, found = { it.total > 0 }) { bySimilarity -> featureCounts(filter, bySimilarity, today) }
            .counts

    private suspend fun featureCounts(
        filter: VenueFilter,
        bySimilarity: Boolean,
        today: LocalDate
    ): FeatureCounts {
        val (where, params) = where(filter, bySimilarity, today)
        val rows =
            databaseClient
                .sql(
                    "SELECT t.tag, GROUPING(t.tag) AS whole, count(DISTINCT v.id) AS n FROM $EVENTS_SCHEMA.venue v " +
                        "LEFT JOIN $EVENTS_SCHEMA.venue_character_tag t ON t.venue_id = v.id $where GROUP BY GROUPING SETS ((t.tag), ())"
                ).bindAll(params)
                .map { row: Readable ->
                    Triple(
                        row.get("tag", String::class.java),
                        row.get("whole", Int::class.javaObjectType) == 1,
                        row.get("n", Long::class.javaObjectType) ?: 0L
                    )
                }.all()
                .collectList()
                .awaitSingle()
        return FeatureCounts(
            total = rows.firstOrNull { it.second }?.third ?: 0L,
            // A NULL tag outside the total row is the venues without any tag.
            counts = rows.filter { !it.second && it.first != null }.associate { requireNotNull(it.first) to it.third }
        )
    }

    private data class FeatureCounts(
        val total: Long,
        val counts: Map<String, Long>
    )

    /** The WHERE clause for [filter] on one pass, and its bind values; `v` is the venue. A venue is closed from the day after its `closed_on`. */
    private fun where(
        filter: VenueFilter,
        bySimilarity: Boolean,
        today: LocalDate
    ): Pair<String, Map<String, Any>> {
        val params = mutableMapOf<String, Any>("openOn" to today)
        filter.query?.let { params += TextSearch.params(it, bySimilarity) }
        val conditions =
            listOfNotNull(
                filter.query?.let { TextSearch.predicate("v.name", it, bySimilarity) },
                "v.district IN (:districts)".takeIf { filter.districts.isNotEmpty() },
                CHARACTER_FILTER.takeIf { filter.characters.isNotEmpty() },
                filter.wheelchair?.let { WHEELCHAIR_FILTER },
                filter.imported?.let { if (it) IMPORTED else "NOT $IMPORTED" },
                if (filter.closed) CLOSED else "NOT $CLOSED"
            ) +
                ARRAY_FILTERS.mapNotNull { (column, param, values) ->
                    values(filter).takeIf { it.isNotEmpty() }?.let {
                        params[param] = it.toTypedArray()
                        "v.$column && :$param"
                    }
                }
        if (filter.districts.isNotEmpty()) params["districts"] = filter.districts
        if (filter.characters.isNotEmpty()) {
            params["characters"] = filter.characters
            params["characterCount"] = filter.characters.size.toLong()
        }
        // An unknown value binds a slug no row carries, so it matches nothing.
        filter.wheelchair?.let { params["wheelchairTags"] = VenueFilter.WHEELCHAIR_TAGS[it] ?: listOf("") }
        return "WHERE ${conditions.joinToString(" AND ")}" to params
    }

    private suspend fun search(
        filter: VenueFilter,
        bySimilarity: Boolean,
        now: LocalDateTime,
        pageable: Pageable,
        countCap: Int?
    ): VenueListPage {
        val (where, params) = where(filter, bySimilarity, now.toLocalDate())

        val total =
            databaseClient
                .sql(countQuery("$EVENTS_SCHEMA.venue v", where, countCap))
                .bindAll(params)
                .map { row: Readable -> row.get(0, Long::class.javaObjectType) ?: 0L }
                .one()
                .awaitSingle()

        if (total == 0L) return VenueListPage(emptyList(), 0L)

        val rows =
            databaseClient
                .sql(
                    "SELECT v.id, ($UPCOMING_COUNT) AS upcoming, ($NEXT_30_DAYS_COUNT) AS next30, $IMPORTED AS imported " +
                        "FROM $EVENTS_SCHEMA.venue v $where " +
                        "${order.clause(pageable, filter.query, bySimilarity)} LIMIT :limit OFFSET :offset"
                ).bindAll(params + NextThirtyDays.params(now))
                .bind("today", now.toLocalDate())
                .bind("limit", pageable.pageSize)
                .bind("offset", pageable.offset)
                .map { row: Readable ->
                    VenueListRow(
                        id = row.required("id", Long::class.javaObjectType),
                        upcomingEventCount = row.get("upcoming", Long::class.javaObjectType)?.toInt() ?: 0,
                        upcomingNext30DaysCount = row.get("next30", Long::class.javaObjectType)?.toInt() ?: 0,
                        imported = row.get("imported", Boolean::class.javaObjectType) ?: true
                    )
                }.all()
                .collectList()
                .awaitSingle()

        return VenueListPage(rows, total)
    }

    companion object {
        /**
         * A venue is imported while an `event_source` row points at it or it has an event that runs today or later; there is no
         * column for it (#2766). The second half counts a venue whose events come from Instagram drafts or a hand edit (ADR-048),
         * and a multi-day event by its last day, so a Christmas market that opened last month still counts (venue 281).
         */
        private const val IMPORTED =
            "(EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_source s WHERE s.venue_id = v.id) " +
                "OR EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event e WHERE e.venue_id = v.id " +
                "AND COALESCE(e.end_date, e.event_date) >= :openOn))"

        /** `closed_on` is the last day open, so the venue is closed once today is past it. */
        private const val CLOSED = "(v.closed_on IS NOT NULL AND v.closed_on < :openOn)"

        private const val UPCOMING_COUNT =
            "SELECT COUNT(*) FROM $EVENTS_SCHEMA.event e WHERE e.venue_id = v.id AND e.event_date >= :today"

        /** The count the list sorts by: one venue's events in [NextThirtyDays]. */
        private val NEXT_30_DAYS_COUNT = "SELECT COUNT(*) FROM $EVENTS_SCHEMA.event e WHERE e.venue_id = v.id AND ${NextThirtyDays.SQL}"

        /**
         * A venue carrying every chosen character tag, because a tag is a requirement and not an alternative (#2670). The key
         * `(venue_id, tag)` makes `count(*)` the number of distinct chosen tags; [VenueFilter.normalized] removes duplicates.
         */
        private const val CHARACTER_FILTER =
            "v.id IN (SELECT ct.venue_id FROM $EVENTS_SCHEMA.venue_character_tag ct WHERE ct.tag IN (:characters) " +
                "GROUP BY ct.venue_id HAVING count(*) = :characterCount)"

        private const val WHEELCHAIR_FILTER =
            "v.id IN (SELECT wt.venue_id FROM $EVENTS_SCHEMA.venue_character_tag wt WHERE wt.tag IN (:wheelchairTags))"

        val SORT_COLUMNS =
            mapOf(
                "name" to "lower(v.name)",
                "upcomingEvents" to "next30"
            )

        /** Each array column, its bind name, and the filter list it overlaps with. */
        private val ARRAY_FILTERS: List<Triple<String, String, (VenueFilter) -> List<String>>> =
            listOf(
                Triple("venue_types", "types", VenueFilter::types),
                Triple("programme_families", "families", VenueFilter::families),
                Triple("programme_event_types", "eventTypes", VenueFilter::eventTypes)
            )

        private val TIEBREAKER = listOf("lower(v.name) ASC", "v.id ASC")
    }
}
