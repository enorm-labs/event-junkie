package de.norm.events.event

import de.norm.events.artist.ArtistSummaryResponse
import de.norm.events.common.AssumedStartTime
import de.norm.events.common.PageResponse
import de.norm.events.festival.FestivalSummaryResponse
import de.norm.events.genretag.GenreTagOrigin
import de.norm.events.image.INTRINSIC_HEIGHT_DESCRIPTION
import de.norm.events.image.INTRINSIC_WIDTH_DESCRIPTION
import de.norm.events.image.ImageSourceResponse
import de.norm.events.image.ServedImage
import de.norm.events.promoter.PromoterSummaryResponse
import de.norm.events.venue.NEARBY_STOPS_DESCRIPTION
import de.norm.events.venue.NearbyStopResponse
import de.norm.events.venue.VenueSummaryResponse
import de.norm.events.weather.WeatherForecastResponse
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

/**
 * Compact event representation for list, calendar, and "today" responses.
 *
 * Embeds a venue summary and flat artist-name/genre lists so the frontend can render event
 * cards without follow-up requests.
 */
@Schema(description = "Compact event summary for lists and calendar")
data class EventSummaryResponse(
    @Schema(description = ID_DESCRIPTION, example = "101")
    val id: Long,
    @Schema(description = SLUG_DESCRIPTION, example = "2026-06-18-lido-sam-prekop-john-mcentire")
    val slug: String,
    @Schema(description = TITLE_DESCRIPTION, example = "THE ADICTS")
    val title: String,
    @Schema(description = SUBTITLE_DESCRIPTION)
    val subtitle: String?,
    @Schema(description = EVENT_TYPE_DESCRIPTION, example = "CONCERT")
    val eventType: EventType,
    @Schema(description = STATUS_DESCRIPTION, example = "SCHEDULED")
    val status: EventStatus,
    @Schema(description = RELOCATED_TO_DESCRIPTION, example = "Hole44")
    val relocatedTo: String? = null,
    @Schema(description = RELOCATED_ON_DESCRIPTION, example = "2027-04-13")
    val relocatedOn: LocalDate? = null,
    @Schema(description = SPOKEN_LANGUAGES_DESCRIPTION, example = "[\"en\"]")
    val spokenLanguages: List<String>? = null,
    @Schema(description = SUBTITLE_LANGUAGE_DESCRIPTION, example = "de")
    val subtitleLanguage: String? = null,
    @Schema(description = EVENT_DATE_DESCRIPTION, example = "2026-06-12")
    val eventDate: LocalDate,
    @Schema(description = DOORS_TIME_DESCRIPTION, example = "19:00")
    val doorsTime: LocalTime?,
    @Schema(description = START_TIME_DESCRIPTION, example = "20:00")
    val startTime: LocalTime?,
    @Schema(description = END_DATE_DESCRIPTION, example = "2026-06-15")
    val endDate: LocalDate?,
    @Schema(description = END_TIME_DESCRIPTION, example = "10:00")
    val endTime: LocalTime?,
    @Schema(description = ASSUMED_START_TIME_DESCRIPTION, example = "23:00")
    val assumedStartTime: LocalTime?,
    @Schema(description = IMAGE_URL_DESCRIPTION)
    val imageUrl: String?,
    @Schema(description = POSTER_SOURCES_DESCRIPTION)
    val imageSources: List<ImageSourceResponse>,
    @Schema(description = INTRINSIC_WIDTH_DESCRIPTION, example = "1200")
    val intrinsicWidth: Int?,
    @Schema(description = INTRINSIC_HEIGHT_DESCRIPTION, example = "630")
    val intrinsicHeight: Int?,
    @Schema(description = IMAGE_WITHHELD_DESCRIPTION, example = "false")
    val imageWithheld: Boolean,
    @Schema(description = PRICE_PRESALE_DESCRIPTION, example = "38.00")
    val pricePresale: BigDecimal?,
    @Schema(description = PRICE_BOX_OFFICE_DESCRIPTION, example = "45.00")
    val priceBoxOffice: BigDecimal?,
    @Schema(description = PRICE_CURRENCY_DESCRIPTION, example = "EUR")
    val priceCurrency: String,
    @Schema(description = PRICE_NOTE_DESCRIPTION)
    val priceNote: String?,
    @Schema(description = SOLD_OUT_DESCRIPTION, example = "false")
    val soldOut: Boolean,
    @Schema(description = FREE_DESCRIPTION, example = "false")
    val free: Boolean,
    @Schema(description = VENUE_DESCRIPTION)
    val venue: VenueSummaryResponse,
    @Schema(description = "Artist names in billing order (headliner first)", example = "[\"The Adicts\", \"Maid Of Ace\"]")
    val artistNames: List<String>,
    @Schema(description = GENRE_TAGS_DESCRIPTION, example = "[\"Punk\"]")
    val genreTags: List<String>,
    @Schema(description = MOVED_TO_DESCRIPTION)
    val movedTo: MovedToResponse? = null,
    @Schema(description = FESTIVAL_DESCRIPTION)
    val festival: FestivalSummaryResponse? = null,
    @Schema(description = FEATURED_DESCRIPTION, example = "false")
    val featured: Boolean = false,
    @Schema(description = WEATHER_DESCRIPTION)
    val weather: WeatherForecastResponse? = null
) {
    companion object {
        @Suppress("LongParameterList") // A row-to-response mapper takes one parameter per column it cannot read off the entity.
        fun fromEntity(
            entity: EventEntity,
            venue: VenueSummaryResponse,
            artistNames: List<String>,
            genreTags: List<String>,
            image: ServedImage,
            imageWithheld: Boolean,
            now: Instant,
            festival: FestivalSummaryResponse? = null,
            movedTo: MovedToResponse? = null,
            weather: WeatherForecastResponse? = null
        ): EventSummaryResponse =
            EventSummaryResponse(
                id = entity.requiredId(),
                slug = entity.slug,
                title = entity.title,
                subtitle = entity.subtitle,
                eventType = EventType.parseOrDefault(entity.eventType),
                status = EventStatus.parseOrDefault(entity.status),
                relocatedTo = entity.relocatedTo,
                relocatedOn = entity.relocatedOn,
                spokenLanguages = entity.spokenLanguages,
                subtitleLanguage = entity.subtitleLanguage,
                eventDate = entity.eventDate,
                doorsTime = entity.doorsTime,
                startTime = entity.startTime,
                endDate = entity.endDate,
                endTime = entity.endTime,
                assumedStartTime = AssumedStartTime.guess(entity.startTime, entity.doorsTime, entity.eventType),
                imageUrl = image.url,
                imageSources = image.sources,
                intrinsicWidth = image.intrinsicWidth,
                intrinsicHeight = image.intrinsicHeight,
                imageWithheld = imageWithheld,
                pricePresale = entity.pricePresale,
                priceBoxOffice = entity.priceBoxOffice,
                priceCurrency = entity.priceCurrency,
                priceNote = entity.priceNote,
                soldOut = entity.soldOut,
                free = entity.free,
                venue = venue,
                artistNames = artistNames,
                genreTags = genreTags,
                movedTo = movedTo,
                festival = festival,
                featured = entity.isFeaturedAt(now),
                weather = weather
            )
    }
}

/**
 * One page of the events list, and the curated pick that leads it (#1262). The paging fields are
 * [PageResponse]'s, so the page reads like every other list; [lead] is the one addition.
 */
@Schema(description = "A page of the events list, with the curated pick that leads its first page")
data class EventListPage(
    @Schema(description = "The items on this page")
    val content: List<EventSummaryResponse>,
    @Schema(description = "Zero-based index of this page", example = "0")
    val page: Int,
    @Schema(description = "Requested page size", example = "20")
    val size: Int,
    @Schema(description = "Total number of matching items across all pages", example = "137")
    val totalElements: Long,
    @Schema(description = "Total number of pages", example = "7")
    val totalPages: Int,
    @Schema(
        description =
            "On the first page only: of the events matching the filters that an operator features, the earliest-starting. " +
                "It may also be in `content`, or on a later page. Null when no matching event is featured."
    )
    val lead: EventSummaryResponse? = null
) {
    companion object {
        fun of(
            page: PageResponse<EventSummaryResponse>,
            lead: EventSummaryResponse?
        ): EventListPage = EventListPage(page.content, page.page, page.size, page.totalElements, page.totalPages, lead)
    }
}

/**
 * Full event representation for the event detail page, with embedded venue, ordered lineup,
 * promoters, and genre tags.
 */
@Schema(description = "Full event detail with embedded associations")
data class EventDetailResponse(
    @Schema(description = ID_DESCRIPTION, example = "101")
    val id: Long,
    @Schema(description = SLUG_DESCRIPTION, example = "2026-06-18-lido-sam-prekop-john-mcentire")
    val slug: String,
    @Schema(description = TITLE_DESCRIPTION, example = "THE ADICTS")
    val title: String,
    @Schema(description = SUBTITLE_DESCRIPTION)
    val subtitle: String?,
    @Schema(description = "Longer description or artist biography")
    val description: String?,
    @Schema(
        description =
            "Language of `description` as detected at import: `de` or `en`. Null when the text is too short " +
                "or holds both languages, in which case the page claims no language for it (ADR-026).",
        example = "de"
    )
    val descriptionLanguage: String?,
    @Schema(
        description =
            "The description in the other locale, when there is one. Written by the publisher, or by a machine " +
                "where the source's grant allows it. Null far more often than not."
    )
    val descriptionAlt: String?,
    @Schema(description = "Language of `descriptionAlt`: `de` or `en`. Null exactly when `descriptionAlt` is.", example = "en")
    val descriptionAltLanguage: String?,
    @Schema(
        description =
            "Who wrote `descriptionAlt`: `PUBLISHER` or `MACHINE`. A machine translation is labelled as such " +
                "on the page and links to the source. Null exactly when `descriptionAlt` is.",
        example = "PUBLISHER"
    )
    val descriptionAltOrigin: String?,
    @Schema(description = EVENT_TYPE_DESCRIPTION, example = "CONCERT")
    val eventType: EventType,
    @Schema(description = STATUS_DESCRIPTION, example = "SCHEDULED")
    val status: EventStatus,
    @Schema(description = RELOCATED_TO_DESCRIPTION, example = "Hole44")
    val relocatedTo: String? = null,
    @Schema(description = RELOCATED_ON_DESCRIPTION, example = "2027-04-13")
    val relocatedOn: LocalDate? = null,
    @Schema(description = SPOKEN_LANGUAGES_DESCRIPTION, example = "[\"en\"]")
    val spokenLanguages: List<String>? = null,
    @Schema(description = SUBTITLE_LANGUAGE_DESCRIPTION, example = "de")
    val subtitleLanguage: String? = null,
    @Schema(description = EVENT_DATE_DESCRIPTION, example = "2026-06-12")
    val eventDate: LocalDate,
    @Schema(description = DOORS_TIME_DESCRIPTION, example = "19:00")
    val doorsTime: LocalTime?,
    @Schema(description = START_TIME_DESCRIPTION, example = "20:00")
    val startTime: LocalTime?,
    @Schema(description = END_DATE_DESCRIPTION, example = "2026-06-15")
    val endDate: LocalDate?,
    @Schema(description = END_TIME_DESCRIPTION, example = "10:00")
    val endTime: LocalTime?,
    @Schema(description = ASSUMED_START_TIME_DESCRIPTION, example = "23:00")
    val assumedStartTime: LocalTime?,
    @Schema(description = IMAGE_URL_DESCRIPTION)
    val imageUrl: String?,
    @Schema(description = POSTER_SOURCES_DESCRIPTION)
    val imageSources: List<ImageSourceResponse>,
    @Schema(description = INTRINSIC_WIDTH_DESCRIPTION, example = "1200")
    val intrinsicWidth: Int?,
    @Schema(description = INTRINSIC_HEIGHT_DESCRIPTION, example = "630")
    val intrinsicHeight: Int?,
    @Schema(description = IMAGE_WITHHELD_DESCRIPTION, example = "false")
    val imageWithheld: Boolean,
    @Schema(
        description =
            "True when a licence prohibition removed the description. False when the venue " +
                "simply wrote none, which is far more common and needs no explanation.",
        example = "false"
    )
    val descriptionWithheld: Boolean,
    @Schema(description = "Original URL on the source venue's website")
    val sourceUrl: String?,
    @Schema(
        description =
            "The page the lineup was taken from when it is not `sourceUrl`, such as a fan-run timetable. The page " +
                "must credit it beside the lineup (ADR-036). Null for almost every event.",
        example = "https://sisy.fan/events/from/25.09.2026/to/28.09.2026"
    )
    val lineupSourceUrl: String?,
    @Schema(description = "URL to the external ticket shop")
    val ticketUrl: String?,
    @Schema(description = "Direct link to the Facebook event page")
    val facebookEventUrl: String?,
    @Schema(description = "Music genre or style tag (raw text from source)", example = "Punk")
    val genre: String?,
    @Schema(description = PRICE_PRESALE_DESCRIPTION, example = "38.00")
    val pricePresale: BigDecimal?,
    @Schema(description = PRICE_BOX_OFFICE_DESCRIPTION, example = "45.00")
    val priceBoxOffice: BigDecimal?,
    @Schema(description = PRICE_CURRENCY_DESCRIPTION, example = "EUR")
    val priceCurrency: String,
    @Schema(description = PRICE_NOTE_DESCRIPTION)
    val priceNote: String?,
    @Schema(description = SOLD_OUT_DESCRIPTION, example = "false")
    val soldOut: Boolean,
    @Schema(description = FREE_DESCRIPTION, example = "false")
    val free: Boolean,
    @Schema(description = VENUE_DESCRIPTION)
    val venue: VenueSummaryResponse,
    @Schema(
        description =
            "The room of the venue the whole event is in, as the venue names it. Null when the venue names none, " +
                "and on a lineup split across rooms, where each entry's `stage` says it instead.",
        example = "Saal"
    )
    val room: String?,
    @Schema(description = "Lineup in billing order (headliner first)")
    val lineup: List<LineupEntryResponse>,
    @Schema(description = "Promoters or presenters responsible for this event")
    val promoters: List<PromoterSummaryResponse>,
    @Schema(description = GENRE_TAGS_DESCRIPTION, example = "[\"Punk\"]")
    val genreTags: List<String>,
    @Schema(
        description =
            "The tags of genreTags the source did not publish, by name, with where each comes from (ADR-047): ARTIST from the " +
                "billed acts' other events, DESCRIPTION from the event's description. A tag missing here is the source's own.",
        example = "{\"Punk\": \"ARTIST\"}"
    )
    val derivedGenreTags: Map<String, GenreTagOrigin> = emptyMap(),
    @Schema(
        description =
            "The other sources that filled empty fields of this event, such as a promoter's page (ADR-043). The page " +
                "must link each one (ADR-036). Empty for almost every event."
    )
    val enrichmentSources: List<EnrichmentSourceResponse> = emptyList(),
    @ArraySchema(
        arraySchema =
            Schema(
                description =
                    "What kind of night it is, as event feature slugs ordered by slug. Set only where the event's own title or " +
                        "description, or for for-children its venue's page, states it. christmas-market and a market's " +
                        "christmas-market-<kind> are set by hand. The venue's character tags never fill it.",
                example = "[\"open-end\", \"queer\"]"
            ),
        schema = Schema(implementation = EventFeature::class)
    )
    val features: List<String>,
    @Schema(description = CHANGES_DESCRIPTION)
    val changes: List<EventChangeResponse> = emptyList(),
    @Schema(
        description =
            "For a POSTPONED event, the one later SCHEDULED event at the same venue with the same act or title. Null for every " +
                "other status, and when no event or more than one matches."
    )
    val postponedTo: PostponedToResponse? = null,
    @Schema(description = MOVED_TO_DESCRIPTION)
    val movedTo: MovedToResponse? = null,
    @Schema(description = FESTIVAL_DESCRIPTION)
    val festival: FestivalSummaryResponse? = null,
    @Schema(description = FEATURED_DESCRIPTION, example = "false")
    val featured: Boolean = false,
    @Schema(description = WEATHER_DESCRIPTION)
    val weather: WeatherForecastResponse? = null,
    @Schema(description = NEARBY_STOPS_DESCRIPTION)
    val nearbyStops: List<NearbyStopResponse> = emptyList()
) {
    companion object {
        @Suppress("LongParameterList") // A row-to-response mapper takes one parameter per column it cannot read off the entity.
        fun fromEntity(
            entity: EventEntity,
            venue: VenueSummaryResponse,
            lineup: List<LineupEntryResponse>,
            promoters: List<PromoterSummaryResponse>,
            genreTags: List<String>,
            features: List<String>,
            image: ServedImage,
            imageWithheld: Boolean,
            descriptionWithheld: Boolean,
            now: Instant,
            enrichmentSources: List<EnrichmentSourceResponse> = emptyList(),
            changes: List<EventChangeResponse> = emptyList(),
            postponedTo: PostponedToResponse? = null,
            movedTo: MovedToResponse? = null,
            derivedGenreTags: Map<String, GenreTagOrigin> = emptyMap(),
            festival: FestivalSummaryResponse? = null,
            weather: WeatherForecastResponse? = null,
            nearbyStops: List<NearbyStopResponse> = emptyList()
        ): EventDetailResponse =
            EventDetailResponse(
                id = entity.requiredId(),
                slug = entity.slug,
                title = entity.title,
                subtitle = entity.subtitle,
                description = entity.description,
                descriptionLanguage = entity.descriptionLanguage,
                descriptionAlt = entity.descriptionAlt,
                descriptionAltLanguage = entity.descriptionAltLanguage,
                descriptionAltOrigin = entity.descriptionAltOrigin,
                eventType = EventType.parseOrDefault(entity.eventType),
                status = EventStatus.parseOrDefault(entity.status),
                relocatedTo = entity.relocatedTo,
                relocatedOn = entity.relocatedOn,
                spokenLanguages = entity.spokenLanguages,
                subtitleLanguage = entity.subtitleLanguage,
                eventDate = entity.eventDate,
                doorsTime = entity.doorsTime,
                startTime = entity.startTime,
                endDate = entity.endDate,
                endTime = entity.endTime,
                assumedStartTime = AssumedStartTime.guess(entity.startTime, entity.doorsTime, entity.eventType),
                imageUrl = image.url,
                imageSources = image.sources,
                intrinsicWidth = image.intrinsicWidth,
                intrinsicHeight = image.intrinsicHeight,
                imageWithheld = imageWithheld,
                descriptionWithheld = descriptionWithheld,
                sourceUrl = entity.sourceUrl,
                lineupSourceUrl = entity.lineupSourceUrl,
                room = entity.room,
                ticketUrl = entity.ticketUrl,
                facebookEventUrl = entity.facebookEventUrl,
                genre = entity.genre,
                pricePresale = entity.pricePresale,
                priceBoxOffice = entity.priceBoxOffice,
                priceCurrency = entity.priceCurrency,
                priceNote = entity.priceNote,
                soldOut = entity.soldOut,
                free = entity.free,
                venue = venue,
                lineup = lineup,
                promoters = promoters,
                genreTags = genreTags,
                derivedGenreTags = derivedGenreTags,
                enrichmentSources = enrichmentSources,
                features = features,
                changes = changes,
                postponedTo = postponedTo,
                movedTo = movedTo,
                festival = festival,
                featured = entity.isFeaturedAt(now),
                weather = weather,
                nearbyStops = nearbyStops
            )
    }
}

/** A source that filled empty fields of an event, and which fields, so the page can credit it (ADR-043). */
@Schema(description = "A source that filled empty fields of an event, credited on its page")
data class EnrichmentSourceResponse(
    @Schema(description = "The page the fields were read from", example = "https://puschen.net/events/alpha-band")
    val sourceUrl: String,
    @Schema(
        description =
            "The fields it filled, by their admin API names: `lineup`, `promoters`, `genres` or a column such as " +
                "`genre` or `doorsTime`",
        example = "[\"genre\", \"lineup\"]"
    )
    val fields: List<String>
)

/** The event a postponed show moved to (#3093). */
@Schema(description = "The new date of a postponed event, as its own event")
data class PostponedToResponse(
    @Schema(description = "The new date's event slug", example = "2027-05-08-lido-alex-mofa-gang")
    val slug: String,
    @Schema(description = "The new date", example = "2027-05-08")
    val eventDate: LocalDate
)

/** The house a relocated show moved to, and its event there when the house lists it. */
@Schema(description = "Where a relocated event moved to")
data class MovedToResponse(
    @Schema(description = "The new venue's name", example = "Huxleys Neue Welt")
    val venueName: String,
    @Schema(description = "The new venue's slug", example = "huxleys-neue-welt")
    val venueSlug: String,
    @Schema(
        description = "The slug of the same night at the new venue. Null when that venue does not list it.",
        example = "2026-11-02-huxleys-neue-welt-gentleman"
    )
    val eventSlug: String?,
    @Schema(description = "The new venue's street address", example = "Hasenheide 107-113")
    val address: String? = null,
    @Schema(description = "The new venue's city", example = "Berlin")
    val city: String? = null,
    @Schema(description = "The new venue's latitude", example = "52.4862")
    val latitude: BigDecimal? = null,
    @Schema(description = "The new venue's longitude", example = "13.4206")
    val longitude: BigDecimal? = null
)

/** One move of a date, time, status or venue, as the importer or an operator saw it (#2725). */
@Schema(description = "A change to when or where an event happens, or to whether it does")
data class EventChangeResponse(
    @Schema(description = "What changed", example = "START_TIME")
    val field: EventChangeField,
    @Schema(
        description =
            "The value before: an ISO date, an `HH:mm` time, an `EventStatus` name, or the venue's name for `VENUE`",
        example = "22:00"
    )
    val from: String,
    @Schema(description = "The value after, in the same form as `from`", example = "23:00")
    val to: String,
    @Schema(description = "When the change was seen, in Berlin time", example = "2026-10-07T03:12:00+02:00")
    val seenAt: OffsetDateTime
)

/**
 * A single entry in an event's lineup: the artist plus their role and billing position, and the
 * set's times where the venue publishes a running order. The times carry Berlin's offset, so the
 * clock time a visitor reads is the one the venue printed.
 */
@Schema(description = "An artist's participation in an event lineup")
data class LineupEntryResponse(
    @Schema(description = "The performing artist")
    val artist: ArtistSummaryResponse,
    @Schema(description = "The artist's role in the lineup", example = "HEADLINER")
    val role: ArtistRole,
    @Schema(description = "Position in the lineup — lower numbers appear first", example = "0")
    val billingOrder: Int,
    @Schema(description = "The room or floor the act plays when the lineup is split across rooms, or null", example = "Panorama Bar")
    val stage: String? = null,
    @Schema(description = "Start of the set in Berlin time, from the venue's running order, or null", example = "2026-09-26T23:59:00+02:00")
    val setStart: OffsetDateTime? = null,
    @Schema(description = "End of the set in Berlin time, or null", example = "2026-09-27T04:30:00+02:00")
    val setEnd: OffsetDateTime? = null,
    @Schema(
        description = "The b2b slot the artist plays back to back in: the entries of one number are one set, on one stage. Null for a solo set",
        example = "1"
    )
    val slot: Int? = null
)

/** Whether an operator features the event at [now]: its window ends after [now] (#1262). */
private fun EventEntity.isFeaturedAt(now: Instant): Boolean = featuredUntil?.isAfter(now) == true

// The descriptions the summary and the detail response both carry, each stating a rule a client
// acts on. Written once, so a correction cannot reach one response and miss the other.
private const val WEATHER_DESCRIPTION =
    "The weather forecast for the start hour (ADR-057). Only at an open-air venue, from 1 May to 30 September, for a start in the next " +
        "seven days, and only while a current DWD forecast is held. Null otherwise."

private const val FEATURED_DESCRIPTION =
    "True while an operator features the event as a pick. The page marks it as one. The value is cached like the rest of the response."
private const val FESTIVAL_DESCRIPTION =
    "The festival an operator linked the event to, or null. Its slug is the events list's `festival` filter"
private const val CHANGES_DESCRIPTION =
    "What moved on the event in the last 14 days, newest first: its date, start, end, status or venue. " +
        "Empty for a new event and for one that has not moved."
private const val MOVED_TO_DESCRIPTION =
    "For a RELOCATED event, the house it moved to: the one SCHEDULED event that night at another venue with the same act " +
        "or title, else the venue the note names. Null for every other status, and when neither is certain."
private const val RELOCATED_TO_DESCRIPTION =
    "Where a RELOCATED event moved to, as the venue's own note names the house; absent on every other status"
private const val RELOCATED_ON_DESCRIPTION =
    "The new date of a RELOCATED or POSTPONED event, as the venue's own note states it. Absent when the note names none"
private const val SPOKEN_LANGUAGES_DESCRIPTION =
    "What is said on stage or on screen, as ISO 639-1 codes, where the venue states it. Absent means unknown, " +
        "never German by default. Not the language of the description."
private const val SUBTITLE_LANGUAGE_DESCRIPTION = "The subtitles of a screening shown in the original, as an ISO 639-1 code: `de` for OmU"
private const val END_DATE_DESCRIPTION =
    "Last day of the event, only when the venue stated one; null means it ends on `eventDate`. A weekender " +
        "carries the Monday here, a run of weeks its closing day."
private const val END_TIME_DESCRIPTION = "Time the event ends on `endDate`, only when the venue stated one. Never set without `endDate`."
private const val ASSUMED_START_TIME_DESCRIPTION =
    "Our guess at the start, from the kind of event, when the venue published neither `startTime` nor " +
        "`doorsTime`; null whenever either is set. The list sorts by it, and a page must show it as a guess."
private const val IMAGE_URL_DESCRIPTION =
    "Where the poster is fetched from. A path on this origin once the environment serves cached images, " +
        "and the venue's own URL until then (ADR-019)."

// Not IMAGE_SOURCES_DESCRIPTION: that name holds the generic image wording in `image/`, and an
// event's poster is described in its own words.
private const val POSTER_SOURCES_DESCRIPTION =
    "Better formats of the same poster, best first, for a <picture> element. Empty when the image is not " +
        "cached, in which case `imageUrl` is all there is."
private const val IMAGE_WITHHELD_DESCRIPTION =
    "True when a licence prohibition removed the image. False both when the venue " +
        "published none and when one is shown — a placeholder renders either way."
private const val ID_DESCRIPTION = "Database primary key"
private const val SLUG_DESCRIPTION = "URL-friendly identifier (format: {date}-{venue}-{title})"
private const val TITLE_DESCRIPTION = "Main headline or name of the event"
private const val SUBTITLE_DESCRIPTION = "Secondary line, often a tour name or support acts"
private const val EVENT_TYPE_DESCRIPTION = "Kind of event"
private const val STATUS_DESCRIPTION = "Scheduling status of the event"
private const val EVENT_DATE_DESCRIPTION = "Calendar date of the event"
private const val DOORS_TIME_DESCRIPTION = "Time when doors open to the public"
private const val START_TIME_DESCRIPTION = "Time when the show/performance starts"
private const val PRICE_PRESALE_DESCRIPTION = "Presale ticket price (Vorverkauf)"
private const val PRICE_BOX_OFFICE_DESCRIPTION = "Box office ticket price (Abendkasse)"
private const val PRICE_CURRENCY_DESCRIPTION = "ISO 4217 currency code for prices"
private const val PRICE_NOTE_DESCRIPTION = "Free-form pricing note for non-standard pricing"
private const val SOLD_OUT_DESCRIPTION = "Whether all tickets for this event are sold out"
private const val FREE_DESCRIPTION = "Whether the event is free to attend (free entry)"
private const val VENUE_DESCRIPTION = "The venue where this event takes place"
private const val GENRE_TAGS_DESCRIPTION = "Normalized genre tags"
