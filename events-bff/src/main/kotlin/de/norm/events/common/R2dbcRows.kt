package de.norm.events.common

import io.r2dbc.spi.Readable

/**
 * Reads a column a hand-written `SELECT` declares NOT NULL, naming it when it is absent.
 *
 * A null means the projection and its mapping have drifted apart. Saying which column drifted
 * beats the bare `NullPointerException` that `!!` would raise. The importer has the same helper.
 */
fun <T : Any> Readable.required(
    column: String,
    type: Class<T>
): T = requireNotNull(get(column, type)) { "Column '$column' is null" }
