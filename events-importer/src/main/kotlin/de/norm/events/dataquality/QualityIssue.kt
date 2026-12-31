package de.norm.events.dataquality

import de.norm.events.EVENTS_SCHEMA

/** A title-derived headliner of `e` whose artist row is linked to exactly one event. */
private const val ONE_EVENT_TITLE_DERIVED =
    "SELECT 1 FROM $EVENTS_SCHEMA.event_artist ea JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id " +
        "WHERE ea.event_id = e.id AND ea.title_derived " +
        "AND (SELECT COUNT(*) FROM $EVENTS_SCHEMA.event_artist ea2 WHERE ea2.artist_id = a.id) = 1"

private const val TITLE_DERIVED_SINGLETON_PREDICATE = "EXISTS ($ONE_EVENT_TITLE_DERIVED AND lower(a.name) = lower(e.title))"

private const val TITLE_DERIVED_UNMATCHED_PREDICATE = "EXISTS ($ONE_EVENT_TITLE_DERIVED AND a.musicbrainz_match = 'NONE')"

/** An event that states no price at all: a free event or a `price_note` states one. The report, the gate and the worklist share it. */
internal const val MISSING_PRICE_PREDICATE =
    "e.price_presale IS NULL AND e.price_box_office IS NULL AND e.free = false AND e.price_note IS NULL"

/** The slug of `EventFeature.CHRISTMAS_MARKET`, as a constant because `DataQualityRepository`'s `@Query` needs one. */
internal const val CHRISTMAS_MARKET_FEATURE = "christmas-market"

/**
 * A Christmas market is typed `OTHER`, with no start time and no genre, on purpose (#4972), so those three checks leave it out (#5038).
 * Every other check still counts it.
 */
private const val NOT_A_CHRISTMAS_MARKET =
    "NOT EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_feature ef WHERE ef.event_id = e.id AND ef.feature = '$CHRISTMAS_MARKET_FEATURE')"

internal const val TYPED_OTHER_PREDICATE = "e.event_type = 'OTHER' AND $NOT_A_CHRISTMAS_MARKET"

internal const val MISSING_GENRE_PREDICATE = "(e.genre IS NULL OR e.genre = '') AND $NOT_A_CHRISTMAS_MARKET"

internal const val MISSING_START_TIME_PREDICATE = "e.start_time IS NULL AND $NOT_A_CHRISTMAS_MARKET"

private const val FLAGGED_AT_IMPORT_PREDICATE = "EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_quality_flag f WHERE f.event_id = e.id)"

/** The refused `cached_image` row of `e`'s image. A row with an older copy still serves it, so it is left out. */
private const val REFUSED_IMAGE_OF_EVENT =
    "FROM $EVENTS_SCHEMA.cached_image c WHERE c.source_url = e.image_url " +
        "AND c.deleted_at IS NULL AND c.content_hash IS NULL AND c.failed_at IS NOT NULL"

/** Upcoming events only: nobody repairs the image of a past night. */
internal const val IMAGE_REFUSED_PREDICATE = "e.event_date >= CURRENT_DATE AND EXISTS (SELECT 1 $REFUSED_IMAGE_OF_EVENT)"

/** The `ImageFailureKind` of `e`'s refused image, or `NULL`. */
internal const val REFUSED_IMAGE_KIND = "(SELECT COALESCE(c.failure_kind, 'FETCH_FAILED') $REFUSED_IMAGE_OF_EVENT)"

/** The free text of the same refusal, such as `HTTP 404`. */
internal const val REFUSED_IMAGE_REASON = "(SELECT c.failure_reason $REFUSED_IMAGE_OF_EVENT)"

/** The title-derived acts of `e` with their MusicBrainz verdicts, in a stable order. */
private const val TITLE_DERIVED_ARTISTS =
    "(SELECT json_agg(json_build_array(a.name, a.musicbrainz_match) ORDER BY a.name, a.id) " +
        "FROM $EVENTS_SCHEMA.event_artist ea JOIN $EVENTS_SCHEMA.artist a ON a.id = ea.artist_id " +
        "WHERE ea.event_id = e.id AND ea.title_derived)"

private const val IMPORT_FLAGS =
    "(SELECT json_agg(json_build_array(f.kind, f.value) ORDER BY f.kind, f.value) " +
        "FROM $EVENTS_SCHEMA.event_quality_flag f WHERE f.event_id = e.id)"

/**
 * The metrics this pillar measures, and the single place each one's definition lives.
 *
 * **The `predicate` is interpolated into SQL, and that is safe for exactly one reason:** this is a
 * closed enum, so the only strings that can reach a statement are the ones written here. A caller
 * names an issue by its enum value and nothing a caller controls is ever concatenated. Widening this
 * to accept a free-form predicate would turn the worklist endpoint into an injection point, which is
 * the change to refuse in review.
 *
 * Keeping the predicate next to the metric is also what stops the report and the worklist drifting:
 * a report that counts 72 offenders and a worklist that returns 68 of them is worse than either
 * alone, because it makes both untrustworthy and neither obviously wrong. They are the same string.
 *
 * The `dimension` is from `DATA_QUALITY_STRATEGY.md` §2.1, so a reader can group by what kind of
 * problem each one is rather than by which query produced it.
 *
 * The `fingerprint` lists the values the check judges, so a dismissal ends when one of them changes (ADR-052).
 * It is interpolated on the same closed-enum terms as the predicate.
 */
enum class QualityIssue(
    val dimension: Dimension,
    /** A boolean SQL expression over `event e`. See the class KDoc for why interpolating it is safe. */
    val predicate: String,
    /** A `json` SQL expression over `event e`, or `null` when no person can judge a row correct as it is. */
    val fingerprint: String?
) {
    /**
     * The headline number for the whole pillar. A concert with no artist is an
     * event nobody can search for by the thing they actually want.
     */
    CONCERTS_WITHOUT_ARTIST(
        Dimension.COMPLETENESS,
        "e.event_type = 'CONCERT' AND NOT EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_artist ea WHERE ea.event_id = e.id)",
        "json_build_array(e.title, e.event_type)"
    ),

    /** `OTHER` is what the classifier falls back to, so a rising count is a classifier losing ground. */
    EVENTS_TYPED_OTHER(Dimension.VALIDITY, TYPED_OTHER_PREDICATE, "json_build_array(e.title, e.event_type)"),

    MISSING_GENRE(Dimension.COMPLETENESS, MISSING_GENRE_PREDICATE, "json_build_array(e.title, e.genre)"),

    MISSING_PROMOTER(
        Dimension.COMPLETENESS,
        "NOT EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_promoter ep WHERE ep.event_id = e.id)",
        "json_build_array(e.title)"
    ),

    /**
     * A `free` event is not missing a price, and neither is one carrying a free-form `price_note`. Both are the venue having published
     * something rather than nothing, and counting them as missing would make the metric permanently
     * red for venues that simply price differently — which is how a dashboard stops being read.
     */
    MISSING_PRICE(
        Dimension.COMPLETENESS,
        MISSING_PRICE_PREDICATE,
        "json_build_array(e.title, e.price_presale, e.price_box_office, e.free, e.price_note)"
    ),

    MISSING_START_TIME(Dimension.COMPLETENESS, MISSING_START_TIME_PREDICATE, "json_build_array(e.title, e.start_time)"),

    /**
     * Events whose source has never had its copyright position reviewed (#283).
     *
     * **The odd one out here, and deliberately so.** Every other metric measures data the venue
     * published and we mishandled. This measures work of ours that has not happened. It sits in this
     * pillar because the alternative was a second reporting mechanism for one number, and because
     * #790 showed what an evidence gap costs when nothing counts it: almost no importer recorded a
     * `robots.txt` check, and nobody noticed.
     *
     * **Counted in events rather than in sources**, which is what makes it comparable with its
     * neighbours and is also the more honest number. A source with 200 unreviewed events is not the
     * same finding as one with 2, and `docs/SCRAPING_POSITION.md` §3.1 is about material on the site
     * rather than about rows in a config table.
     *
     * Events with no source at all are excluded by the `EXISTS`. Those are hand-created through the
     * admin API and report under the `manual` bucket, and our own data needs no licence review.
     */
    UNREVIEWED_LICENCE(
        Dimension.COMPLETENESS,
        "EXISTS (SELECT 1 FROM $EVENTS_SCHEMA.event_source es " +
            "WHERE es.id = e.event_source_id AND es.licence_reviewed_at IS NULL)",
        // Not dismissable: the review is work of ours, and only doing it clears the row.
        null
    ),

    /**
     * Events whose headliner was read off the title, plays nothing else, and is named exactly like
     * the event (#1145). That is the signature of the night stored as an act — `Kein Bock auf
     * Nazis`, `DLTLLY`, `Sadtember`, `Vinyl Reduction` all matched it before their fixes — and also
     * of a real act on its first Berlin date, so the count is a queue to read, not a defect count.
     */
    TITLE_DERIVED_SINGLETONS(Dimension.ACCURACY, TITLE_DERIVED_SINGLETON_PREDICATE, "json_build_array(e.title, $TITLE_DERIVED_ARTISTS)"),

    /**
     * The same one-event, title-derived headliner, where MusicBrainz knows no artist of that name
     * (ADR-031) instead of the name matching the title. Shorter and denser than the name test.
     */
    TITLE_DERIVED_UNMATCHED(Dimension.ACCURACY, TITLE_DERIVED_UNMATCHED_PREDICATE, "json_build_array($TITLE_DERIVED_ARTISTS)"),

    /**
     * Events the import's sync gate kept a value out of: an artist name it refused or held back, a
     * genre that repeats the title, or a genre word that names no genre (#320). The worklist entry
     * carries each flag's kind and value.
     */
    FLAGGED_AT_IMPORT(Dimension.VALIDITY, FLAGGED_AT_IMPORT_PREDICATE, "json_build_array($IMPORT_FLAGS)"),

    /**
     * Upcoming events that show no image because the image fetch refused the venue's (#7294). A visitor
     * sees the same card as for a venue that publishes none. The entry carries the cause as a flag.
     */
    IMAGE_REFUSED(Dimension.COMPLETENESS, IMAGE_REFUSED_PREDICATE, "json_build_array(e.image_url, $REFUSED_IMAGE_KIND)");

    /** The JSON name, and the `?issue=` value: `concertsWithoutArtist`. */
    val key: String =
        name.lowercase().split("_").reduceIndexed { i, acc, part ->
            if (i == 0) acc else acc + part.replaceFirstChar { it.uppercase() }
        }

    /** What kind of problem this is (`DATA_QUALITY_STRATEGY.md` §2.1). */
    enum class Dimension { COMPLETENESS, VALIDITY, ACCURACY }

    companion object {
        private val BY_KEY = entries.associateBy { it.key }

        /** Resolves a `?issue=` value, or `null` — the controller turns that into a 400 naming the valid set. */
        fun byKey(key: String): QualityIssue? = BY_KEY[key]

        /** Every valid `?issue=` value, for the error message and for Swagger. */
        val KEYS: List<String> = entries.map { it.key }
    }
}
