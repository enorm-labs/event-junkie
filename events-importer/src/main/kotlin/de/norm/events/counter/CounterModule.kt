package de.norm.events.counter

import org.springframework.modulith.ApplicationModule

/** The importer's side of the `counters` schema the BFF writes (#482): the clicks per ticket shop, for the operator. */
@ApplicationModule(allowedDependencies = ["common"])
class CounterModule
