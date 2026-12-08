package de.norm.events.event

import org.springframework.modulith.ApplicationModule

/**
 * Module metadata for the event read module. Events embed venue, artist, promoter, and genre
 * tag summaries, so it depends on those modules plus the shared `common` module.
 *
 * It also depends on `sourcelicence`, which decides whether a description or an image may be shown
 * at all (#283), and on `image`, which decides whether the image URL it hands out is the venue's or
 * ours (ADR-019). Both edges are one-way: this module asks and applies the answer itself. It asks `weather` for the
 * forecast of an open-air start hour (ADR-057), and tells `counter` of a view or an outbound click (#482).
 */
@ApplicationModule(
    allowedDependencies = ["common", "venue", "artist", "promoter", "genretag", "sourcelicence", "licence", "image", "festival", "weather", "counter"]
)
class EventModule
