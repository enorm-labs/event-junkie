package de.norm.events.enrichment

import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * When each row a lookup failed for may be asked again (#5766). Without it a row that times out is asked on every
 * tick, and each failure counts toward the error share an alert reads.
 *
 * In memory on purpose: the importer runs one replica, and a restart asks each waiting row once more.
 */
internal class LookupBackoff(
    private val timeSource: TimeSource = TimeSource.Monotonic
) {
    private class Wait(
        val delay: Duration,
        val until: TimeMark
    )

    private val waits = ConcurrentHashMap<Long, Wait>()

    /** How many rows wait; a slice asks for that many more, so the waiting rows do not crowd it. */
    val waiting: Int get() = waits.size

    fun isDue(id: Long): Boolean = waits[id]?.until?.hasPassedNow() ?: true

    /** Records a failure of [id] and returns how long the row now waits. */
    fun failed(id: Long): Duration {
        val delay = waits[id]?.let { minOf(it.delay * 2, CAP) } ?: START
        waits[id] = Wait(delay, timeSource.markNow() + delay)
        return delay
    }

    fun succeeded(id: Long) {
        waits.remove(id)
    }

    companion object {
        /** The first wait is one tick, `app.artists.lookup-tick-millis`, so a single timeout is asked again on the next tick. */
        val START: Duration = 5.minutes

        /** The longest wait: a row that never answers is still asked four times a day. */
        val CAP: Duration = 6.hours
    }
}
