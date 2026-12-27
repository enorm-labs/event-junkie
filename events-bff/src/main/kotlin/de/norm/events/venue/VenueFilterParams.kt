package de.norm.events.venue

import de.norm.events.common.TextSearch
import io.swagger.v3.oas.annotations.Parameter

/**
 * The venue list's filter criteria, bound as a model attribute like `EventFilterParams`. A name that
 * is not here, and not paging, is a `400`; the controller derives its accepted set from this class.
 */
data class VenueFilterParams(
    @field:Parameter(description = "Search on the venue name: ignores case, accents and spaces, and forgives small typos. Omitted/blank returns all venues.")
    val q: String? = null,
    @field:Parameter(
        description =
            "District filter, one of the 23 pre-2001 Berlin districts or a zone-C town (e.g. kreuzberg, potsdam). " +
                "Repeatable: a venue in any given district matches."
    )
    val district: List<String>? = null,
    @field:Parameter(description = "Venue type slug (e.g. club). Repeatable: a venue of any given type matches. An unknown type matches nothing.")
    val type: List<String>? = null,
    @field:Parameter(description = "Genre family slug (e.g. electronic). Repeatable: a venue that mostly programmes any given family matches.")
    val family: List<String>? = null,
    @field:Parameter(description = "Event type, e.g. CONCERT (case-insensitive). Repeatable: a venue that hosts any given type matches.")
    val eventType: List<String>? = null,
    @field:Parameter(
        description =
            "Character tag slug (e.g. queer), as the venue describes itself. Repeatable: only a venue with every given tag matches. " +
                "An unknown tag matches nothing."
    )
    val character: List<String>? = null,
    @field:Parameter(
        description =
            "Wheelchair access to the main room: `full` matches a step-free venue, `partial` a venue at least partly accessible " +
                "(step-free or partly). An unknown value matches nothing."
    )
    val wheelchair: String? = null,
    @field:Parameter(
        description =
            "true lists only the venues whose events we import, false only those we know but do not import yet. Omitted lists both."
    )
    val imported: Boolean? = null,
    @field:Parameter(description = "true lists only the venues closed for good. Omitted or false lists only the venues still open (ADR-046).")
    val closed: Boolean? = null
) {
    /** Event types are upper-cased, so `party` and `PARTY` share a cache entry. */
    fun toFilter(): VenueFilter =
        VenueFilter(
            query = TextSearch.term(q),
            districts = VenueFilter.normalized(district),
            types = VenueFilter.normalized(type),
            families = VenueFilter.normalized(family),
            eventTypes = VenueFilter.normalized(eventType?.map { it.uppercase() }),
            characters = VenueFilter.normalized(character),
            wheelchair = wheelchair?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            imported = imported,
            closed = closed == true
        )
}
