package de.norm.events.common

import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.Level
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * [runCatching] for a block that suspends: the same [Result], but a [CancellationException] is
 * rethrown, so a cancelled coroutine stops instead of logging a failure and running on (#3541).
 */
@Suppress("TooGenericExceptionCaught")
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

/**
 * The first line of the catch-all in an entry point Spring schedules or starts. A cancelled job, at
 * shutdown, throws here and stops quietly. A stray [CancellationException], such as a cancelled
 * future's while the job runs on, falls through to be logged as a failure (#3541).
 */
suspend fun rethrowIfCancelled() = currentCoroutineContext().ensureActive()

/**
 * The body of a `@Scheduled` suspend function, with the catch-all every one of them carries. Spring
 * runs the next tick either way (`ScheduledFailureTest`), but logs an escaped failure as one `WARN`
 * on its own logger, naming no pass. Here it is one line at [level], [failure], on [logger].
 */
@Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
suspend fun runScheduled(
    logger: KLogger,
    failure: String,
    level: Level = Level.ERROR,
    block: suspend () -> Unit
) {
    try {
        block()
    } catch (e: Exception) {
        rethrowIfCancelled()
        logger.at(level) {
            message = failure
            cause = e
        }
    }
}

/**
 * [block] under this lock, or `null` after [onBusy] when another run holds it. A failure escapes to the
 * caller, and the lock is freed either way.
 */
inline fun <T> Mutex.tryWithLock(
    onBusy: () -> Unit,
    block: () -> T
): T? {
    if (!tryLock()) {
        onBusy()
        return null
    }
    return try {
        block()
    } finally {
        unlock()
    }
}

/**
 * One pass under this lock, or `null` when another pass holds it or this one fails. A held lock is one
 * `INFO` line, `"<what> skipped: <busy>"`. A failure is one `ERROR` line, [failure].
 */
@Suppress("TooGenericExceptionCaught")
suspend fun <T> Mutex.runExclusive(
    what: String,
    logger: KLogger,
    busy: String = "a pass is already running",
    failure: String = "$what failed",
    block: suspend () -> T
): T? =
    tryWithLock({ logger.info { "$what skipped: $busy" } }) {
        try {
            block()
        } catch (e: Exception) {
            rethrowIfCancelled()
            logger.error(e) { failure }
            null
        }
    }

/**
 * Starts [block] in this scope under [lock], or throws [busy] at once when another run holds it, so a
 * route can answer 409. A failure is one `ERROR` line, `"<what> failed"`, and the lock is freed either way.
 */
@Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation") // Background: a failure must not escape unlogged.
fun CoroutineScope.launchLocked(
    lock: Mutex,
    what: String,
    logger: KLogger,
    busy: () -> Exception,
    block: suspend () -> Unit
): Job {
    if (!lock.tryLock()) throw busy()
    return launch {
        try {
            block()
        } catch (e: Exception) {
            rethrowIfCancelled()
            logger.error(e) { "$what failed" }
        } finally {
            lock.unlock()
        }
    }
}
