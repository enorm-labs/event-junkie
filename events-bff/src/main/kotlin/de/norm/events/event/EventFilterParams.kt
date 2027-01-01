package de.norm.events.event

import de.norm.events.common.QueryParameters
import de.norm.events.common.TextSearch
import io.swagger.v3.oas.annotations.Parameter
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The date-independent filter criteria shared by `GET /events` and `GET /events/calendar`, two
 * renderings of one search. Bound as a model attribute; `@ParameterObject` tells springdoc to
 * flatten it back into query parameters. `from`/`to` are not here: the search binds them
 * optional through [EventDateRangeParams], and the calendar requires and range-checks its own.
 * A name that is not here is a `400` (#815); the endpoints derive their accepted set from this
 * class ([de.norm.events.common.QueryParameters]).
 */
data class EventFilterParams(
    @field:Parameter(
        description = "Event type filter, e.g. CONCERT (case-insensitive). Repeatable: an event of any given type matches. An unknown type matches nothing."
    )
    val eventType: List<String>? = null,
    @field:Parameter(
        description = "Venue slug filter. Repeatable: an event at any given venue matches. An unknown slug matches nothing."
    )
    val venue: List<String>? = null,
    @field:Parameter(
        description =
            "Pre-2001 Berlin district slug, or a zone-C town (e.g. kreuzberg, potsdam). " +
                "Repeatable: an event at a venue in any given district matches."
    )
    val district: List<String>? = null,
    @field:Parameter(
        description = "Venue type slug (e.g. club). Repeatable: an event at a venue of any given type matches. An unknown type matches nothing."
    )
    val venueType: List<String>? = null,
    @field:Parameter(
        description =
            "Room size: small (up to 250), medium (251-999) or large (1000 or more). The venue's capacity decides, else its curated " +
                "size class. Repeatable: an event at a venue of any given size matches. A venue with neither is left out. " +
                "An unknown value matches nothing."
    )
    val sizeClass: List<String>? = null,
    @field:Parameter(description = "Artist slug filter — only events featuring the matching artist.")
    val artist: String? = null,
    @field:Parameter(description = "Promoter slug filter — only events from the matching promoter.")
    val promoter: String? = null,
    @field:Parameter(
        description =
            "Genre tag (style) slug filter. Repeatable: an event tagged with any given style matches. Beside family it narrows. " +
                "An unknown slug matches nothing."
    )
    val genre: List<String>? = null,
    @field:Parameter(
        description = "Genre family slug filter (e.g. electronic). Repeatable: an event tagged with a genre in any given family matches."
    )
    val family: List<String>? = null,
    @field:Parameter(description = "Minimum presale price (inclusive). Excludes events with an unknown (null) price.")
    val minPrice: BigDecimal? = null,
    @field:Parameter(description = "Maximum presale price (inclusive). Excludes events with an unknown (null) price.")
    val maxPrice: BigDecimal? = null,
    @field:Parameter(
        description =
            "Search over the event title, subtitle, venue name, lineup and promoters: " +
                "ignores case, accents and spaces, and forgives small typos."
    )
    val q: String? = null,
    @field:Parameter(description = "When true, excludes events flagged as sold out. Defaults to false (include all).")
    val excludeSoldOut: Boolean = false,
    @field:Parameter(description = "When true, returns only events flagged as free to attend. Defaults to false.")
    val free: Boolean = false,
    @field:Parameter(
        description =
            "Time of night, Berlin time: daytime (06:00-17:59), evening (18:00-21:59) or late (22:00-05:59). An event with an " +
                "end matches every slot it runs through, and one of 24 hours or more matches all three; without an end, its start, " +
                "else its doors time, decides. Repeatable: an event in any given slot matches. An event with neither time is left " +
                "out. An unknown value matches nothing."
    )
    val timeOfDay: List<String>? = null,
    @field:Parameter(
        description =
            "Spoken language, an ISO 639-1 code (e.g. en). Repeatable: an event performed in any given language matches. " +
                "An event whose language is not known is left out. Subtitles do not count. An unknown code matches nothing."
    )
    val language: List<String>? = null,
    @field:Parameter(
        description =
            "Event feature slug (e.g. flinta-only), as the event's own text or its venue's page states it. Repeatable: only an " +
                "event with every given feature matches. The venue's character tags do not count. An unknown feature matches nothing. " +
                "A for-children or christmas-market event is listed only with that feature or a venue, artist, promoter, festival or q filter."
    )
    val feature: List<String>? = null,
    @field:Parameter(
        description =
            "Wheelchair access to the venue's main room: `full` matches an event at a step-free venue, `partial` one at a venue at least " +
                "partly accessible (step-free or partly). An unknown value matches nothing."
    )
    val wheelchair: String? = null,
    @field:Parameter(
        description =
            "Venue access tag slug (e.g. lift), as the venue's own page states it. Repeatable: only an event whose venue carries every " +
                "given tag matches. A venue without access tags matches none. An unknown tag matches nothing."
    )
    val access: List<String>? = null,
    @field:Parameter(description = "Festival slug filter: only the events an operator linked to the festival. An unknown slug matches nothing.")
    val festival: String? = null
) {
    /**
     * Combines these criteria with an optional date range into the repository-level [EventFilter].
     * With [running], [from] means "ends on or after" rather than "starts on or after", the
     * calendar's overlap (#2674).
     */
    fun toFilter(
        from: LocalDate? = null,
        to: LocalDate? = null,
        running: Boolean = false,
        fold: LocalDate? = null,
        folded: Boolean = false
    ): EventFilter =
        EventFilter(
            from = from.takeUnless { running },
            foldOn = fold,
            onlyFolded = folded,
            to = to,
            runningFrom = from.takeIf { running },
            runningCutoff = EventFilter.RUNNING_CUTOFF.takeIf { running && from != null },
            eventTypes = eventType.orEmpty().normalizedEventTypes(),
            venueSlugs = venue.orEmpty().normalizedSlugs(),
            districts = district.orEmpty().normalizedSlugs(),
            venueTypes = venueType.orEmpty().normalizedSlugs(),
            sizeClasses = sizeClass.orEmpty().map { it.lowercase() }.normalizedSlugs(),
            artistSlug = artist,
            promoterSlug = promoter,
            genreSlugs = genre.orEmpty().normalizedSlugs(),
            familySlugs = family.orEmpty().normalizedSlugs(),
            minPrice = minPrice,
            maxPrice = maxPrice,
            query = TextSearch.term(q),
            excludeSoldOut = excludeSoldOut,
            onlyFree = free,
            timesOfDay = timeOfDay.orEmpty().map { it.lowercase() }.normalizedSlugs(),
            spokenLanguages = language.orEmpty().map { it.lowercase() }.normalizedSlugs(),
            features = feature.orEmpty().map { it.lowercase() }.normalizedSlugs(),
            wheelchair = wheelchair?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            accessTags = access.orEmpty().map { it.lowercase() }.normalizedSlugs(),
            festivalSlug = festival?.trim()?.takeIf { it.isNotEmpty() }
        )
}

/**
 * The optional date range of `GET /events`. It is bound apart from [EventFilterParams] because
 * the calendar requires its own `from`/`to`, and the calendar and the feed reject `running`
 * with a `400`.
 */
data class EventDateRangeParams(
    @field:Parameter(description = "Earliest event date (inclusive), ISO-8601 (e.g. 2026-06-19). Defaults to today when both from/to are omitted.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val from: LocalDate? = null,
    @field:Parameter(description = "Latest event date (inclusive), ISO-8601 (e.g. 2026-06-30).")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val to: LocalDate? = null,
    @field:Parameter(
        description =
            "When true, 'from' keeps every event still running on that day: one that ends on or after 'from' and starts on or before 'to'. " +
                "An event that started before 'from' and ends on 'from' before 12:00 stays with the day it started. " +
                "Without it, 'from' is the earliest start date. Defaults to false."
    )
    val running: Boolean = false,
    @field:Parameter(
        description =
            "Leaves out every long run that folds on this day, ISO-8601: one longer than 7 calendar days that opened before the day " +
                "and has at least 3 days left. The list shows them in a block of their own (#6906)."
    )
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val fold: LocalDate? = null,
    @field:Parameter(description = "With 'fold', returns only the long runs that fold on that day. Without 'fold', a 400.")
    val folded: Boolean = false
) {
    /** These bounds over [filters], for the list and for Following, which take the same parameters (#4079). */
    fun filter(filters: EventFilterParams): EventFilter {
        if (folded && fold == null) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "'folded' needs 'fold'")
        return filters.toFilter(from = from, to = to, running = running, fold = fold, folded = folded)
    }

    companion object {
        /** The names these bounds bind, for an endpoint's [QueryParameters]. */
        val NAMES = QueryParameters.named("from", "to", "running", "fold", "folded")
    }
}

/**
 * Trimmed, upper-cased, de-duplicated and sorted, so two orders of the same types are one
 * [EventFilter] and share a response-cache entry.
 */
private fun List<String>.normalizedEventTypes(): List<String> = map { it.uppercase() }.normalizedSlugs()

/** Trimmed, de-duplicated and sorted, for the same cache-key reason as [normalizedEventTypes]. */
private fun List<String>.normalizedSlugs(): List<String> = map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
