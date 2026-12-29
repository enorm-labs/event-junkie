package de.norm.events.scraper

import java.time.LocalDate

/**
 * A source the venue itself has left at zero future events, checked by hand on [since] (#1498).
 *
 * The entry keeps `ej-source-quiet` from naming the source and lets the dashboard mark it as known
 * rather than broken. It is not a limitation: `AcceptedLimitations.kt` is per aspect, and
 * "publishes nothing" is not an aspect. Delete the entry when the venue publishes again — the gauge
 * drops to zero on its own, and a stale entry is only a source nobody watches.
 *
 * An entry is for a silence longer than the rule's 30 days. A venue that posts one week at a time
 * is empty for a few days between posts and never reaches the rule, so it gets no entry (#2329).
 */
data class KnownQuietSource(
    val since: LocalDate,
    val reason: String
)

/** The sources known to be quiet, keyed by the `event_source` slug the gauges carry. */
val KNOWN_QUIET_SOURCES: Map<String, KnownQuietSource> =
    mapOf(
        "club-der-visionaere" to
            KnownQuietSource(
                LocalDate.of(2026, 10, 16),
                "the open-air season closed on 7 October; the winter programme runs on MS Hoppetosse and in the Sonnenraum (#3418)"
            ),
        "drugstore" to
            KnownQuietSource(
                LocalDate.of(2026, 12, 10),
                "radar has listed nothing since 8 November; the site announces no break or closure and points only to Facebook (#6213)"
            ),
        "frachtkante" to
            KnownQuietSource(
                LocalDate.of(2026, 12, 29),
                "the last event was the Wintermarkt on 28 and 29 November; the open-air site lists nothing after it"
            ),
        "gart-n" to
            KnownQuietSource(
                LocalDate.of(2026, 9, 30),
                "the season closed on 27 September, and the venue has posted nothing since (#2085)"
            ),
        "giri" to
            KnownQuietSource(
                LocalDate.of(2026, 12, 26),
                "on a winter break after 25 November; the venue's Instagram on 22 December says see you in 2027 (#7358)"
            ),
        "helleum-ii" to
            KnownQuietSource(
                LocalDate.of(2026, 12, 17),
                "the house holds only workshops and school classes, which are out of scope (EVENT_SCOPE.md §3.2)"
            ),
        "kaos-berlin" to
            KnownQuietSource(
                LocalDate.of(2026, 11, 29),
                "the last event was on 29 October, and the venue's events API lists nothing upcoming"
            ),
        "pkh-warehouse" to
            KnownQuietSource(
                LocalDate.of(2026, 12, 26),
                "the site and Instagram list nothing after 21 November; the venue asks collectives to run their own nights (#7259)"
            ),
        "planetarium-am-insulaner" to
            KnownQuietSource(
                LocalDate.of(2026, 12, 17),
                "closed since 9 July 2023 while it is rebuilt as an education centre; the feed lists no date for its dome"
            ),
        "wiener-blut" to
            KnownQuietSource(
                LocalDate.of(2026, 12, 29),
                "the event list shows no upcoming gig after late November; the site announces no break"
            ),
        "wilhelm-foerster-sternwarte" to
            KnownQuietSource(
                LocalDate.of(2026, 12, 17),
                "the feed lists only its observing nights, which are out of scope"
            )
    )
