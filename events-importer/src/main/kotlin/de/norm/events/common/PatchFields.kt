package de.norm.events.common

import java.util.Optional

/**
 * A PATCH field's value merged onto [stored]: the sent value, `null` for an explicit JSON `null`, or [stored]
 * when the field was left out (#3995, #7507).
 */
fun <T : Any> Optional<T>?.orStored(stored: T?): T? = if (this == null) stored else orElse(null)
