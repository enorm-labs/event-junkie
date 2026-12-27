package de.norm.events.event

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.AssumedStartTime
import de.norm.events.common.TextSearch
import de.norm.events.common.bindAll
import de.norm.events.common.countQuery
import de.norm.events.venue.VenueFilter
import io.r2dbc.spi.Readable
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.data.domain.Pageable
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Optional filter criteria for the public event search, in any combination. A null, blank or empty field imposes no constraint.
 * A list field matches any of its values unless it says otherwise, and [EventFilterParams] normalizes it.
 */
data class EventFilter(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    /**
     * The first day of a window: rows whose effective end (ADR-029) is on or after it, so a run that
     * opened earlier is still in. The calendar sets it with [to] (#1405), and so does the list with
     * `running=true` (#2674). Wins over [from].
     */
    val runningFrom: LocalDate? = null,
    /**
     * With [runningFrom], an event that started before it must also end on it at or after this time,
     * or later, so the night before stays with its own day (#2923). Only the list sets it.
     */
    val runningCutoff: LocalTime? = null,
    /**
     * A day the event is on: started by it and not ended before it (ADR-029). Internal, set by the
     * Today feed. Wins over [from] and [to].
     */
    val on: LocalDate? = null,
    /**
     * Only rows that are over today: the opposite of the default "not over" rule. Internal, set by
     * the past group of the search page (#2854). Wins over [from], [to] and [runningFrom].
     */
    val over: Boolean = false,
    /** Leaves out the long runs that fold on this day (#6906): see [LongRuns]. Null folds nothing. */
    val foldOn: LocalDate? = null,
    /** With [foldOn], only those runs instead: the list's block. */
    val onlyFolded: Boolean = false,
    val eventTypes: List<String> = emptyList(),
    val venueSlugs: List<String> = emptyList(),
    val districts: List<String> = emptyList(),
    val venueTypes: List<String> = emptyList(),
    val artistSlug: String? = null,
    val promoterSlug: String? = null,
    val genreSlugs: List<String> = emptyList(),
    val familySlugs: List<String> = emptyList(),
    val minPrice: BigDecimal? = null,
    val maxPrice: BigDecimal? = null,
    val query: String? = null,
    val excludeSoldOut: Boolean = false,
    val onlyFree: Boolean = false,
    /** [TimeOfDay] slugs. */
    val timesOfDay: List<String> = emptyList(),
    /** Spoken-language codes (#2524). A row with no known language never matches, and `subtitle_language` is not read. */
    val spokenLanguages: List<String> = emptyList(),
    /**
     * Every one of these event-feature slugs (#2631), because a feature is a requirement and not an
     * alternative, as the venue list's character tags are (#2670).
     */
    val features: List<String> = emptyList(),
    /** The venue's wheelchair level, `full` or `partial`, as `VenueFilter.WHEELCHAIR_TAGS` reads it (#7490). Null imposes none. */
    val wheelchair: String? = null,
    /** Every one of these venue access tags (#7490): a venue's facts, apart from what the event's own text states in [features]. */
    val accessTags: List<String> = emptyList(),
    /** The festival an operator linked the event to (#3273); null imposes no constraint. */
    val festivalSlug: String? = null,
    /**
     * Events of anything an account follows (#3889): an event at one of the venues, or with one of the
     * artists or promoters. Internal, set by `/api/me/following`. Null imposes no constraint; empty
     * lists match nothing.
     */
    val followed: FollowedIds? = null
) {
    /**
     * The [HIDDEN_FEATURES] the search leaves out: each one the filter does not ask for, unless the filter names a
     * venue, an artist, a promoter, a festival or a text, each a sign the visitor is looking for it (#3796, #4972).
     */
    val hiddenFeatures: List<String>
        get() =
            if (venueSlugs.isNotEmpty() || listOf(artistSlug, promoterSlug, festivalSlug, query).any { !it.isNullOrBlank() }) {
                emptyList()
            } else {
                HIDDEN_FEATURES.filterNot { it in features }
            }

    companion object {
        /** The feature slug of a show for small children (EVENT_SCOPE.md §3.5). */
        const val FOR_CHILDREN = "for-children"

        /** The feature slug of a Christmas market, entered by hand for its own page (EVENT_SCOPE.md §3.6). */
        const val CHRISTMAS_MARKET = "christmas-market"

        private val HIDDEN_FEATURES = listOf(FOR_CHILDREN, CHRISTMAS_MARKET)

        /** Before this on its end day, an earlier night is over for the list's `running=true` (#2923). */
        val RUNNING_CUTOFF: LocalTime = LocalTime.of(12, 0)
    }
}

/** The ids an account follows, per kind (#3889). The account module reads them; this module only filters on them. */
data class FollowedIds(
    val artistIds: List<Long>,
    val venueIds: List<Long>,
    val promoterIds: List<Long>,
    /** Events the account said it is interested in or going to (#3892), each in whatever else it follows. */
    val eventIds: List<Long> = emptyList(),
    /** Recurring nights the account follows (#6935): each one's dates at its venue. */
    val series: List<SeriesKey> = emptyList()
)

data class EventIdPage(
    val ids: List<Long>,
    val total: Long
)

/**
 * Dynamic, parameterized event search. Derived queries cannot express optional multi-criteria
 * filters across join tables, so this builds SQL with [DatabaseClient]: conditions only for the
 * present filters, and join-table filters as `EXISTS` subqueries to avoid row multiplication.
 * Returns an ordered page of event IDs plus a `COUNT(*)`; the service hydrates the rows.
 *
 * All values are bound. Raw SQL must qualify tables with the `events` schema, since it bypasses
 * the `NamingStrategy`.
 */
@Repository
@Suppress("TooManyFunctions") // One search in four shapes, a page, every row, the newest and the lead, over one shared WHERE builder.
class EventSearchRepository(
    private val databaseClient: DatabaseClient,
    private val clock: Clock
) {
    suspend fun search(
        filter: EventFilter,
        pageable: Pageable,
        countCap: Int? = null
    ): EventIdPage =
        TextSearch.strictThenSimilar(filter.query, found = { it.total > 0 }) { bySimilarity ->
            val params = mutableMapOf<String, Any>()
            val where = buildWhereClause(filter, params, bySimilarity)
            val total =
                databaseClient
                    .sql(countQuery("$EVENTS_SCHEMA.event e", where, countCap))
                    .bindAll(params)
                    .map { row: Readable -> row.get(0, Long::class.javaObjectType) ?: 0L }
                    .one()
                    .awaitSingle()
            if (total == 0L) {
                EventIdPage(emptyList(), 0L)
            } else {
                val ids =
                    databaseClient
                        .sql("SELECT e.id FROM $EVENTS_SCHEMA.event e $where ${orderBy(pageable)} LIMIT :limit OFFSET :offset")
                        .bindAll(params)
                        .bind("seed", tiebreakSeed())
                        .bind("limit", pageable.pageSize)
                        .bind("offset", pageable.offset)
                        .eventIds()
                EventIdPage(ids, total)
            }
        }

    /**
     * Every matching event ID in default chronological order, unpaged, for the calendar view, or the
     * first [limit] of them. Safe because the caller bounds the range (`EventService.MAX_CALENDAR_DAYS`).
     */
    suspend fun searchAll(
        filter: EventFilter,
        limit: Int? = null
    ): List<Long> =
        TextSearch.strictThenSimilar(filter.query, found = { it.isNotEmpty() }) { bySimilarity ->
            val params = mutableMapOf<String, Any>()
            val where = buildWhereClause(filter, params, bySimilarity)
            limit?.let { params["limit"] = it }
            databaseClient
                .sql("SELECT e.id FROM $EVENTS_SCHEMA.event e $where $DEFAULT_ORDER${if (limit == null) "" else " LIMIT :limit"}")
                .bindAll(params)
                .bind("seed", tiebreakSeed())
                .eventIds()
        }

    /**
     * The ID of the event that leads the list's first page (#1262): of the events matching [filter]
     * whose `featured_until` is after [now], the earliest-starting, in the list's own order. Null when
     * none is. A text query matches strictly only, so a pick the visitor did not type is never found
     * by similarity alone.
     */
    suspend fun firstFeatured(
        filter: EventFilter,
        now: Instant
    ): Long? {
        val params = mutableMapOf<String, Any>()
        val where = buildWhereClause(filter, params, bySimilarity = false)
        params["featuredAt"] = now
        // The date rule always adds a condition, so the clause is never empty.
        return databaseClient
            .sql("SELECT e.id FROM $EVENTS_SCHEMA.event e $where AND e.featured_until > :featuredAt $DEFAULT_ORDER LIMIT 1")
            .bindAll(params)
            .bind("seed", tiebreakSeed())
            .eventIdOrNull()
    }

    /**
     * The [limit] matching event IDs the importer first stored most recently, newest first, for the
     * event feed. `created_at` is that moment, because an update keeps it. Ties fall to the higher
     * id, the later insert, so the order is the same on every request.
     */
    suspend fun newest(
        filter: EventFilter,
        limit: Int
    ): List<Long> =
        TextSearch.strictThenSimilar(filter.query, found = { it.isNotEmpty() }) { bySimilarity ->
            val params = mutableMapOf<String, Any>()
            val where = buildWhereClause(filter, params, bySimilarity)
            databaseClient
                .sql("SELECT e.id FROM $EVENTS_SCHEMA.event e $where ORDER BY e.created_at DESC, e.id DESC LIMIT :limit")
                .bindAll(params)
                .bind("limit", limit)
                .eventIds()
        }

    /**
     * Up to [limit] events that are not over, of the same family as the [seed]'s type, and sharing an
     * artist, a promoter, its venue, a genre tag or a similar title with it, best match first (#359, #3337,
     * #3338). Each branch of the union starts from an index. A date near the seed's and the same type raise
     * a match, and never make one. Ties fall to the earliest date, then to the list's own order. The seed's
     * own night at its venue is left out (#6939).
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
        val liveWhere = buildWhereClause(EventFilter(), params, bySimilarity = false)
        val where = buildWhereClause(EventFilter(eventTypes = typeFamily(seed.eventType)), params, bySimilarity = false)
        // Grouped by the primary key, so the ORDER BY may read the row's other columns.
        return databaseClient
            .sql(
                "${relatedTagWeights(liveWhere)} SELECT e.id FROM ($RELATED_MATCHES) m JOIN $EVENTS_SCHEMA.event e ON e.id = m.id " +
                    "$where AND e.id <> :eventId AND $NOT_THE_SAME_NIGHT " +
                    "GROUP BY e.id ORDER BY $RELATED_SCORE DESC, e.event_date ASC, $START_TIME_TIEBREAKER, $TIEBREAK " +
                    "LIMIT :limit"
            ).bindAll(params)
            .bind("seed", tiebreakSeed())
            .bind("limit", limit)
            .eventIds()
    }

    private fun buildWhereClause(
        filter: EventFilter,
        params: MutableMap<String, Any>,
        bySimilarity: Boolean
    ): String {
        val conditions = mutableListOf<String>()
        appendDateRange(filter, conditions, params)
        filter.foldOn?.let {
            conditions += if (filter.onlyFolded) LongRuns.FOLDS_ON else "NOT ${LongRuns.FOLDS_ON}"
            params[LongRuns.DAY_PARAM] = it
        }
        appendColumnFilters(filter, conditions, params)
        appendAssociationFilters(filter, conditions, params)
        appendPriceAndQuery(filter, conditions, params, bySimilarity)
        return if (conditions.isEmpty()) "" else "WHERE " + conditions.joinToString(" AND ")
    }

    /**
     * Applies the date filter. With no range, every event that has not ended (ADR-029). An explicit
     * [EventFilter.from] means "starts on or after", which keeps a running event out of Upcoming
     * (`from = tomorrow`) while Today carries it. [EventFilter.on] is the Today case, and
     * [EventFilter.over] the search page's past group. "Not over" carries the late-night grace (#299),
     * see [notOverOn].
     */
    private fun appendDateRange(
        filter: EventFilter,
        conditions: MutableList<String>,
        params: MutableMap<String, Any>
    ) {
        filter.on?.let {
            conditions += "e.event_date <= :on AND (${notOverOn(":on", it, params)})"
            params["on"] = it
            return
        }
        val noRange = filter.from == null && filter.runningFrom == null && filter.to == null
        if (filter.over || noRange) {
            val today = LocalDate.now(clock)
            val notOver = notOverOn(":today", today, params)
            // Every column the rule reads is non-null or tested with IS NULL, so NOT is its exact complement.
            conditions += if (filter.over) "NOT ($notOver)" else notOver
            params["today"] = today
            return
        }
        filter.runningFrom?.let {
            conditions +=
                filter.runningCutoff?.let { cutoff ->
                    params["runningCutoff"] = cutoff
                    "(e.event_date >= :runningFrom OR $EFFECTIVE_END > :runningFrom OR " +
                        "($EFFECTIVE_END = :runningFrom AND (e.end_time IS NULL OR e.end_time >= :runningCutoff)))"
                } ?: "$EFFECTIVE_END >= :runningFrom"
            params["runningFrom"] = it
        } ?: filter.from?.let {
            conditions += "e.event_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "e.event_date <= :to"
            params["to"] = it
        }
    }

    /**
     * The rows that are not over on [day], bound as [dayParam]: their effective end is after it, or
     * on it and not yet passed, or the late-night grace covers them. On the clock's own day a stated
     * `end_time` (ADR-029) is the venue's word: a night that ends at 04:00 is over at 04:00. Any
     * other day, or no end time, keeps the row through its whole end date.
     *
     * The grace is the club night's shape (#299): before 06:00 on the clock, and only when [day] is
     * the clock's own day, yesterday's events with no `end_date` and an effective start of 22:00 or
     * later are still on. The effective start includes the #1384 slot. A stated end gets no grace.
     */
    private fun notOverOn(
        dayParam: String,
        day: LocalDate,
        params: MutableMap<String, Any>
    ): String {
        val now = LocalDateTime.now(clock)
        if (day != now.toLocalDate()) return "$EFFECTIVE_END >= $dayParam"
        params["now"] = now.toLocalTime()
        val notEnded = "($EFFECTIVE_END > $dayParam OR ($EFFECTIVE_END = $dayParam AND (e.end_time IS NULL OR e.end_time > :now)))"
        val grace =
            if (now.toLocalTime() >= GRACE_ENDS) {
                ""
            } else {
                params["graceDay"] = day.minusDays(1)
                " OR (e.end_date IS NULL AND e.event_date = :graceDay AND $EFFECTIVE_START >= TIME '$LATE_START')"
            }
        return "($notEnded$grace)"
    }

    private fun appendColumnFilters(
        filter: EventFilter,
        conditions: MutableList<String>,
        params: MutableMap<String, Any>
    ) {
        // An event matches by its primary type or by any extra type (#6753).
        if (filter.eventTypes.isNotEmpty()) {
            conditions += "(e.event_type IN (:eventTypes) OR e.extra_event_types && :eventTypeArray)"
            params["eventTypes"] = filter.eventTypes
            params["eventTypeArray"] = filter.eventTypes.toTypedArray()
        }
        if (filter.venueSlugs.isNotEmpty()) {
            conditions += "e.venue_id IN (SELECT id FROM $EVENTS_SCHEMA.venue WHERE slug IN (:venueSlugs))"
            params["venueSlugs"] = filter.venueSlugs
        }
        filter.festivalSlug?.let {
            conditions += "e.festival_id IN (SELECT id FROM $EVENTS_SCHEMA.festival WHERE slug = :festivalSlug)"
            params["festivalSlug"] = it
        }
        if (filter.districts.isNotEmpty()) {
            conditions += "e.venue_id IN (SELECT id FROM $EVENTS_SCHEMA.venue WHERE district IN (:districts))"
            params["districts"] = filter.districts
        }
        // `&&` is array overlap, served by the GIN index on `venue_types`.
        if (filter.venueTypes.isNotEmpty()) {
            conditions += "e.venue_id IN (SELECT id FROM $EVENTS_SCHEMA.venue WHERE venue_types && :venueTypes)"
            params["venueTypes"] = filter.venueTypes.toTypedArray()
        }
        if (filter.excludeSoldOut) {
            conditions += "e.sold_out = FALSE"
        }
        if (filter.onlyFree) {
            conditions += "e.free = TRUE"
        }
        // Overlap with a NULL array is NULL, so an event whose language is not known drops out.
        if (filter.spokenLanguages.isNotEmpty()) {
            conditions += "e.spoken_languages && :spokenLanguages"
            params["spokenLanguages"] = filter.spokenLanguages.toTypedArray()
        }
        if (filter.timesOfDay.isNotEmpty()) {
            conditions += filter.timesOfDay.joinToString(" OR ", "(", ")") { TimeOfDay.bySlug(it)?.sql ?: "FALSE" }
        }
    }

    /**
     * The venue's access (#7490), read from its tags as `/venues` reads them, so the two lists cannot disagree. The wheelchair
     * level takes any tag of its value; the access tags need every one. An unknown level binds a slug no row carries.
     */
    private fun appendVenueAccess(
        filter: EventFilter,
        conditions: MutableList<String>,
        params: MutableMap<String, Any>
    ) {
        filter.wheelchair?.let {
            conditions += "e.venue_id IN (SELECT wt.venue_id FROM $EVENTS_SCHEMA.venue_character_tag wt WHERE wt.tag IN (:wheelchairTags))"
            params["wheelchairTags"] = VenueFilter.WHEELCHAIR_TAGS[it] ?: listOf("")
        }
        if (filter.accessTags.isNotEmpty()) {
            conditions +=
                "e.venue_id IN (SELECT vt.venue_id FROM $EVENTS_SCHEMA.venue_character_tag vt WHERE vt.tag IN (:accessTags) " +
                "GROUP BY vt.venue_id HAVING count(*) = :accessCount)"
            params["accessTags"] = filter.accessTags
            params["accessCount"] = filter.accessTags.size.toLong()
        }
    }

    /**
     * Applies the many-to-many filters as `EXISTS` subqueries from one template parameterized by
     * [Association]; each correlates on `event_id = e.id`, so it tests membership without
     * multiplying the outer rows. The event features are an `IN` over their own table, and a
     * children's show or a Christmas market is left out where [EventFilter.hiddenFeatures] names it.
     */
    private fun appendAssociationFilters(
        filter: EventFilter,
        conditions: MutableList<String>,
        params: MutableMap<String, Any>
    ) {
        val slugByAssociation =
            mapOf(
                Association.ARTIST to filter.artistSlug,
                Association.PROMOTER to filter.promoterSlug
            )
        slugByAssociation.forEach { (association, slug) ->
            slug?.takeIf { it.isNotBlank() }?.let {
                conditions += association.existsClause()
                params[association.param] = it.trim()
            }
        }
        filter.followed?.let { appendFollowed(it, conditions, params) }
        if (filter.genreSlugs.isNotEmpty()) {
            conditions += Association.GENRE.existsClause()
            params[Association.GENRE.param] = filter.genreSlugs
        }
        // The family lives on the tag, so this is the genre EXISTS testing `family` in place of `slug`.
        // Beside `genre=` it narrows, never widens.
        if (filter.familySlugs.isNotEmpty()) {
            conditions += Association.GENRE.existsClause(column = "family", param = "familySlugs")
            params["familySlugs"] = filter.familySlugs
        }
        // The key is (event_id, feature), so the count is of distinct features.
        if (filter.features.isNotEmpty()) {
            conditions +=
                "e.id IN (SELECT ef.event_id FROM $EVENTS_SCHEMA.event_feature ef WHERE ef.feature IN (:features) " +
                "GROUP BY ef.event_id HAVING count(*) = :featureCount)"
            params["features"] = filter.features
            params["featureCount"] = filter.features.size.toLong()
        }
        appendVenueAccess(filter, conditions, params)
        val hidden = filter.hiddenFeatures
        if (hidden.isNotEmpty()) {
            conditions +=
                "NOT EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_feature ef WHERE ef.event_id = e.id AND ef.feature IN (:hiddenFeatures))"
            params["hiddenFeatures"] = hidden
        }
    }

    /** One OR over the followed venues, artists and promoters; an account that follows nothing matches nothing. */
    private fun appendFollowed(
        followed: FollowedIds,
        conditions: MutableList<String>,
        params: MutableMap<String, Any>
    ) {
        val any = mutableListOf<String>()
        if (followed.venueIds.isNotEmpty()) {
            any += "e.venue_id IN (:followedVenues)"
            params["followedVenues"] = followed.venueIds
        }
        if (followed.artistIds.isNotEmpty()) {
            any += "EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_artist ea WHERE ea.event_id = e.id AND ea.artist_id IN (:followedArtists))"
            params["followedArtists"] = followed.artistIds
        }
        if (followed.promoterIds.isNotEmpty()) {
            any += "EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_promoter ep WHERE ep.event_id = e.id AND ep.promoter_id IN (:followedPromoters))"
            params["followedPromoters"] = followed.promoterIds
        }
        if (followed.eventIds.isNotEmpty()) {
            any += "e.id IN (:followedEvents)"
            params["followedEvents"] = followed.eventIds
        }
        followed.series.forEachIndexed { index, night ->
            any += "(e.venue_id = :followedSeriesVenue$index AND ${seriesKey("e.title")} = :followedSeriesKey$index)"
            params["followedSeriesVenue$index"] = night.venueId
            params["followedSeriesKey$index"] = night.key
        }
        conditions += if (any.isEmpty()) "FALSE" else any.joinToString(" OR ", "(", ")")
    }

    /**
     * Applies the price bounds and the free-text search. Price bounds filter on
     * `COALESCE(price_presale, price_box_office)`; an event whose price is entirely unknown does
     * not satisfy a "min €X" filter. The search ([TextSearch]) reads the title, the subtitle, the
     * venue's name, the lineup's names and the promoters' names, so `ÆDEN` finds that venue's nights.
     */
    private fun appendPriceAndQuery(
        filter: EventFilter,
        conditions: MutableList<String>,
        params: MutableMap<String, Any>,
        bySimilarity: Boolean
    ) {
        filter.minPrice?.let {
            conditions += "COALESCE(e.price_presale, e.price_box_office) >= :minPrice"
            params["minPrice"] = it
        }
        filter.maxPrice?.let {
            conditions += "COALESCE(e.price_presale, e.price_box_office) <= :maxPrice"
            params["maxPrice"] = it
        }
        TextSearch.term(filter.query)?.let { term ->
            // One branch per searched column, so each reaches its own trigram index (V096). The same
            // columns as an `OR` on `e` read every upcoming event (#2533).
            val match = { column: String -> TextSearch.predicate(column, term, bySimilarity) }
            conditions +=
                listOf(
                    "SELECT x.id FROM $EVENTS_SCHEMA.event x WHERE ${match("x.title")}",
                    "SELECT x.id FROM $EVENTS_SCHEMA.event x WHERE ${match("x.subtitle")}",
                    "SELECT x.id FROM $EVENTS_SCHEMA.event x JOIN $EVENTS_SCHEMA.venue v ON v.id = x.venue_id WHERE ${match("v.name")}",
                    "SELECT ea.event_id FROM $EVENTS_SCHEMA.event_artist ea " +
                        "JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id WHERE ${match("a.name")}",
                    "SELECT ep.event_id FROM $EVENTS_SCHEMA.event_promoter ep " +
                        "JOIN $EVENTS_SCHEMA.promoter p ON p.id = ep.promoter_id WHERE ${match("p.name")}"
                ).joinToString(" UNION ", prefix = "e.id IN (", postfix = ")")
            params += TextSearch.params(term, bySimilarity)
        }
    }

    /**
     * Builds a safe `ORDER BY` by whitelisting sort properties to known columns. Falls back to
     * chronological ordering; every order ends in [TIEBREAK], which keeps pagination deterministic.
     */
    private fun orderBy(pageable: Pageable): String {
        val clauses =
            pageable.sort.toList().flatMap { order ->
                SORT_COLUMNS[order.property]
                    ?.let { column ->
                        listOfNotNull("$column ${if (order.isAscending) "ASC" else "DESC"}", SECONDARY_SORT[column])
                    }.orEmpty()
            }
        return if (clauses.isEmpty()) DEFAULT_ORDER else "ORDER BY ${clauses.joinToString(", ")}, $TIEBREAK"
    }

    /** Today's date on [clock], as the `:seed` every ordered query binds — see [TIEBREAK]. */
    private fun tiebreakSeed(): String = LocalDate.now(clock).toString()

    /**
     * The three many-to-many associations filterable by slug: join table and referenced entity
     * table, so [existsClause] renders a correlated `EXISTS` from one template.
     */
    private enum class Association(
        private val joinTable: String,
        private val joinAlias: String,
        private val foreignKey: String,
        private val refTable: String,
        private val refAlias: String,
        val param: String
    ) {
        GENRE("event_genre_tag", "egt", "genre_tag_id", "genre_tag", "gt", "genreSlugs"),
        ARTIST("event_artist", "ea", "artist_id", "artist", "a", "artistSlug"),
        PROMOTER("event_promoter", "ep", "promoter_id", "promoter", "p", "promoterSlug")
        ;

        /**
         * Membership test on the referenced entity's [column] — `slug` unless a caller says otherwise.
         * `IN` takes a single bound value or a list.
         */
        fun existsClause(
            column: String = "slug",
            param: String = this.param
        ): String = existsWhere(column) { "$it IN (:$param)" }

        fun existsWhere(
            column: String,
            predicate: (String) -> String
        ): String =
            "EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.$joinTable $joinAlias " +
                "JOIN $EVENTS_SCHEMA.$refTable $refAlias ON $refAlias.id = $joinAlias.$foreignKey " +
                "WHERE $joinAlias.event_id = e.id AND ${predicate("$refAlias.$column")})"
    }

    companion object {
        /** The day an event is over after: its stated end, else its date (ADR-029). */
        private const val EFFECTIVE_END = "COALESCE(e.end_date, e.event_date)"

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

        /** An event starting at or after this is a night, and gets the grace (#299). */
        private const val LATE_START = "22:00"

        /** When last night is over for the listing (#299). Shared with the frontend's `isPastEvent`. */
        private val GRACE_ENDS: LocalTime = LocalTime.of(6, 0)

        /**
         * The time an event sorts by: its start, else its doors, else the slot its kind of event usually
         * takes ([AssumedStartTime], #1384). Never null, so a timeless club night lands among the nights.
         */
        private val EFFECTIVE_START = AssumedStartTime.SQL_EFFECTIVE_START

        private val SORT_COLUMNS =
            mapOf(
                "eventDate" to "e.event_date",
                "startTime" to EFFECTIVE_START,
                "title" to "e.title",
                "pricePresale" to "e.price_presale",
                // When the importer first stored the row, as the feed orders (#2721).
                "createdAt" to "e.created_at"
            )

        /** Stable within-day ordering applied alongside a date sort, so same-day events keep chronological order. */
        private val START_TIME_TIEBREAKER = "$EFFECTIVE_START ASC"

        private val SECONDARY_SORT = mapOf("e.event_date" to START_TIME_TIEBREAKER)

        /**
         * How rows that tie on every requested key are ordered: a hash of the id and the day's date, then the id (#1380).
         * Club nights cluster at 23:00, and the id alone would put the same venues first every day.
         * `random()` would give two visitors two orders, repeat page 1 on page 2, and confuse the response cache.
         */
        private const val TIEBREAK = "md5(e.id::text || :seed) ASC, e.id ASC"
        private val DEFAULT_ORDER = "ORDER BY e.event_date ASC, $START_TIME_TIEBREAKER, $TIEBREAK"
    }
}

/**
 * Reads the `e.id` the id projections select, never null. A null means the `SELECT` and this
 * mapping have drifted, and the message says so rather than a bare `NullPointerException`.
 */
private fun Readable.requiredEventId(): Long = requireNotNull(get(0, Long::class.javaObjectType)) { "Event id projection returned a null id" }

private suspend fun DatabaseClient.GenericExecuteSpec.eventIds(): List<Long> =
    map { row: Readable -> row.requiredEventId() }
        .all()
        .collectList()
        .awaitSingle()

private suspend fun DatabaseClient.GenericExecuteSpec.eventIdOrNull(): Long? =
    map { row: Readable -> row.requiredEventId() }
        .one()
        .awaitSingleOrNull()
