package de.norm.events.popularity

import org.springframework.modulith.ApplicationModule

/**
 * How well known each act billed in the next 30 days is (#7491): ListenBrainz's listener count, read weekly into the
 * artist row and shown to the operator beside the picks. It reads the artist and event tables in SQL and depends on no
 * other module's code, as `transit` does. No public route reads what it stores.
 */
@ApplicationModule(allowedDependencies = ["common"])
class PopularityModule
