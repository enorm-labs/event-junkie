package de.norm.events.venue

import com.fasterxml.jackson.annotation.JsonValue

/**
 * What a venue says about itself, beyond its `VenueType` and its programme: its kind of space, its door and its access (#2379).
 *
 * A tag is set only where the venue's own page states it, and the row keeps that page's URL. The
 * [slug] is what `venue_character_tag.tag`, the BFF's `character=` parameter and the frontend's
 * translation keys carry; [ordinal] is the display order.
 *
 * A venue gets [DRESS_CODE] or [FETISH_DRESS_CODE], never both: a stated fetish code is the more specific fact.
 *
 * The [VenueTagGroup.ACCESS] tags describe the room where most of the programme happens (#7094). A side room without step-free
 * access does not change them. A venue carries at most one of [WHEELCHAIR_LEVELS], and the admin API refuses a second.
 *
 * No `open-air`: `VenueType.OPEN_AIR` already marks a venue with an open-air floor, and filters by it.
 */
enum class VenueCharacterTag(
    @get:JsonValue val slug: String,
    val group: VenueTagGroup = VenueTagGroup.CHARACTER
) {
    QUEER("queer"),
    SEX_POSITIVE("sex-positive"),
    DIY_COLLECTIVE("diy-collective"),
    AWARENESS_TEAM("awareness-team"),
    SAFER_SPACE_POLICY("safer-space-policy"),
    QUIET_ROOM("quiet-room"),
    ALL_GENDER_TOILETS("all-gender-toilets"),

    /** Free drinking water at the bar or a water station. A tap in the toilets does not count: every venue has one. */
    FREE_WATER("free-water"),

    /** No smoking on the floors. A separate smoking room is allowed. */
    SMOKE_FREE("smoke-free"),

    /** A stated dress code that is not a fetish code. A preference ("well-groomed appreciated") is not a code. */
    DRESS_CODE("dress-code"),
    FETISH_DRESS_CODE("fetish-dress-code"),

    /** No photos inside, phones included. A ban on cameras that allows phones is not this. */
    NO_PHOTO_POLICY("no-photo-policy"),

    /** Only cash at the bar and the door. Cash for tickets alone is not this. */
    CASH_ONLY("cash-only"),

    /** Step-free access to the main room, its bar and its entrance. */
    WHEELCHAIR_ACCESSIBLE("wheelchair-accessible", VenueTagGroup.ACCESS),

    /** The venue says it is partly accessible, or a wheelchair user needs help: a ramp put out on request, one step. */
    PARTLY_WHEELCHAIR_ACCESSIBLE("partly-wheelchair-accessible", VenueTagGroup.ACCESS),

    /** The venue says the main room is reachable only by stairs. Shown on the venue page, never offered as a filter. */
    NOT_WHEELCHAIR_ACCESSIBLE("not-wheelchair-accessible", VenueTagGroup.ACCESS),

    /** A lift to the main room. A lift for goods only, or to a side room, is not this. */
    LIFT("lift", VenueTagGroup.ACCESS),

    /** A toilet built for wheelchair users, in the building. One at a neighbour is not this. */
    ACCESSIBLE_TOILET("accessible-toilet", VenueTagGroup.ACCESS),

    /** Marked spaces in the hall for wheelchair users. */
    WHEELCHAIR_SPACES("wheelchair-spaces", VenueTagGroup.ACCESS),

    /** Parking marked for disabled visitors, on the grounds or named by the venue nearby. */
    DISABLED_PARKING("disabled-parking", VenueTagGroup.ACCESS),

    /** An induction loop for hearing aids. No venue we read names an FM or infrared system, so no tag for those. */
    HEARING_LOOP("hearing-loop", VenueTagGroup.ACCESS),

    /** Assistance and guide dogs are welcome. */
    ASSISTANCE_DOGS("assistance-dogs", VenueTagGroup.ACCESS),

    /** A companion of a disabled visitor gets in free, usually with "B" in the German disability card. */
    FREE_COMPANION("free-companion", VenueTagGroup.ACCESS);

    companion object {
        /** The tag whose [slug] matches, or `null` for a slug the vocabulary does not know. */
        fun fromSlug(slug: String?): VenueCharacterTag? = entries.firstOrNull { it.slug == slug }

        /** How well a wheelchair user gets into the main room: a venue carries at most one of these. */
        val WHEELCHAIR_LEVELS: Set<VenueCharacterTag> = setOf(WHEELCHAIR_ACCESSIBLE, PARTLY_WHEELCHAIR_ACCESSIBLE, NOT_WHEELCHAIR_ACCESSIBLE)
    }
}

/** Where a tag shows on the venue page and which filter on the venue list offers it. */
enum class VenueTagGroup {
    CHARACTER,
    ACCESS
}
