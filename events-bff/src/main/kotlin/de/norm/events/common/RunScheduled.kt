package de.norm.events.common

import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.Level

/**
 * The body of a `@Scheduled` suspend function, with the catch-all every one of them carries. A failure ends
 * the run as one line, [failure] at [level], with the exception, after [onFailure]. A cancelled job stops
 * without a line.
 */
@Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
suspend fun runScheduled(
    logger: KLogger,
    failure: String,
    level: Level = Level.WARN,
    onFailure: () -> Unit = {},
    block: suspend () -> Unit
) {
    try {
        block()
    } catch (e: Exception) {
        rethrowIfCancelled()
        onFailure()
        logger.at(level) {
            message = failure
            cause = e
        }
    }
}
