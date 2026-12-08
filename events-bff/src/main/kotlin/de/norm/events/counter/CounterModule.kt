package de.norm.events.counter

import org.springframework.modulith.ApplicationModule

/**
 * Module metadata for the aggregate counters (#482): views and outbound clicks per event, and searches with no result.
 * Writes only the `counters` schema. Knows no visitor: the modules that count pass an event id, a host or nothing.
 */
@ApplicationModule(allowedDependencies = ["common"])
class CounterModule
