package de.norm.events.event

import de.norm.events.EVENTS_SCHEMA
import de.norm.events.common.required
import de.norm.events.promoter.PromoterKind
import io.r2dbc.spi.Readable
import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository

/** The cap of an acts list: two rows of the billing on a phone. */
private const val ACTS_CAP = 8

/** The cap of an artist page's lists. An act plays for few promoters or venues often; more than five is a long tail. */
private const val ARTIST_LIST_CAP = 5

/** Which list [RegularsRepository.find] reads: who is asked about, and what is listed for them, with the page's cap. */
enum class RegularsPair(
    val limit: Int
) {
    /** A promoter page's "Regulars". */
    ACTS_OF_PROMOTER(ACTS_CAP),

    /** An artist page's "Often plays for". */
    PROMOTERS_OF_ARTIST(ARTIST_LIST_CAP),

    /** A venue page's "Regulars" (#7388). */
    ACTS_AT_VENUE(ACTS_CAP),

    /** An artist page's "Often plays at" (#7388). */
    VENUES_OF_ARTIST(ARTIST_LIST_CAP)
}

/**
 * The acts, promoters and venues that share nights, counted from `event_artist`, `event_promoter` and `event.venue_id`
 * (#7373, #7388). Nothing is stored: a pair is a regular while the events say so. Past and upcoming nights both count, a
 * cancelled one does not.
 *
 * A pair counts calendar months, not nights: a tour booked on two dates in a row, or an early and a late show, is one
 * booking. On the dev data in December 2026 most two-night pairs of the booking agencies were such runs.
 *
 * A promoter of an [EXCLUDED_KINDS] kind is never paired: a venue or a sponsor credited on every night would list the
 * whole programme, and an act credited as its own presenter would list itself. A relocated night does not count for its
 * venue, where it stays recorded but did not happen; it still counts for its promoter.
 */
@Repository
class RegularsRepository(
    private val databaseClient: DatabaseClient
) {
    /** Up to [RegularsPair.limit] rows of [pair] for the subject at [slug], most months first. */
    suspend fun find(
        pair: RegularsPair,
        slug: String
    ): List<RegularResponse> {
        val byPromoter = pair == RegularsPair.ACTS_OF_PROMOTER || pair == RegularsPair.PROMOTERS_OF_ARTIST
        val spec =
            databaseClient
                .sql(SQL.getValue(pair))
                .bind("slug", slug)
                .bind("notHeld", if (byPromoter) listOf(EventStatus.CANCELLED.name) else NOT_HELD_AT_VENUE)
                .bind("minMonths", MIN_MONTHS)
                .bind("limit", pair.limit)
        return (if (byPromoter) spec.bind("excludedKinds", EXCLUDED_KINDS.map { it.slug }) else spec)
            .map { row: Readable ->
                RegularResponse(
                    slug = row.required("slug", String::class.java),
                    name = row.required("name", String::class.java),
                    monthCount = row.required("months", Long::class.javaObjectType).toInt()
                )
            }.all()
            .collectList()
            .awaitSingle()
    }

    companion object {
        /** One shared month is a guest spot or one run of dates, not a relationship. */
        const val MIN_MONTHS = 2L

        val EXCLUDED_KINDS = listOf(PromoterKind.ARTIST, PromoterKind.VENUE, PromoterKind.MEDIA, PromoterKind.SPONSOR)

        private val NOT_HELD_AT_VENUE = listOf(EventStatus.CANCELLED.name, EventStatus.RELOCATED.name)

        private const val MONTHS = "COUNT(DISTINCT date_trunc('month', e.event_date))"

        private const val PROMOTER_PAIRS =
            "FROM $EVENTS_SCHEMA.event_promoter ep " +
                "JOIN $EVENTS_SCHEMA.promoter p ON p.id = ep.promoter_id " +
                "JOIN $EVENTS_SCHEMA.event e ON e.id = ep.event_id " +
                "JOIN $EVENTS_SCHEMA.event_artist ea ON ea.event_id = ep.event_id " +
                "JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id " +
                "WHERE e.status NOT IN (:notHeld) AND (p.kind IS NULL OR p.kind NOT IN (:excludedKinds)) "

        private const val VENUE_PAIRS =
            "FROM $EVENTS_SCHEMA.event e " +
                "JOIN $EVENTS_SCHEMA.venue v ON v.id = e.venue_id " +
                "JOIN $EVENTS_SCHEMA.event_artist ea ON ea.event_id = e.id " +
                "JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id " +
                "WHERE e.status NOT IN (:notHeld) "

        /** Ties fall to the latest shared night, then to the name of the side the query lists, [table] `a`, `p` or `v`. */
        private fun ranked(table: String) =
            "HAVING $MONTHS >= :minMonths " +
                "ORDER BY months DESC, MAX(e.event_date) DESC, lower($table.name) ASC, $table.slug ASC LIMIT :limit"

        /** Lists the rows of table [listed] for the row of table [subject] at `:slug`, over [pairs]. */
        private fun query(
            listed: String,
            subject: String,
            pairs: String
        ) = "SELECT $listed.slug AS slug, $listed.name AS name, $MONTHS AS months $pairs AND $subject.slug = :slug " +
            "GROUP BY $listed.id, $listed.slug, $listed.name ${ranked(listed)}"

        private val SQL =
            mapOf(
                RegularsPair.ACTS_OF_PROMOTER to query("a", "p", PROMOTER_PAIRS),
                RegularsPair.PROMOTERS_OF_ARTIST to query("p", "a", PROMOTER_PAIRS),
                RegularsPair.ACTS_AT_VENUE to query("a", "v", VENUE_PAIRS),
                RegularsPair.VENUES_OF_ARTIST to query("v", "a", VENUE_PAIRS)
            )
    }
}
