package de.norm.events.common

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.core.instrument.MeterRegistry
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

private val logger = KotlinLogging.logger {}

/** The age a `*-stale` alert reads: when a scheduled pass last finished. */
interface LastSuccess {
    /** Stamps a pass that finished at [at]. */
    fun markSucceeded(at: Instant)

    /**
     * Starts the age at [at] after a restart, so the gauge does not read 0 until the next pass. A pass that finished
     * first is kept.
     */
    fun seed(at: Instant)
}

/**
 * Seeds from [newest], the newest pass a store holds, and logs the outcome with [job] in front. A start must not fail on
 * a gauge, so a failure leaves it at 0 with a `WARN`.
 */
@Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation") // rethrowIfCancelled() rethrows; detekt cannot see it.
suspend fun LastSuccess.seedFrom(
    job: String,
    newest: suspend () -> Instant?
) {
    try {
        val at = newest()
        if (at == null) {
            logger.info { "$job gauge not seeded: nothing stored yet" }
            return
        }
        seed(at)
        logger.info { "$job gauge seeded from $at" }
    } catch (e: Exception) {
        rethrowIfCancelled()
        logger.warn(e) { "$job gauge not seeded" }
    }
}

/**
 * A [LastSuccess] exported as the gauge [name], in epoch seconds, 0 before the first pass or seed. A metrics class
 * delegates to it and keeps [name] as its own constant, because the alert rules and the tests name the meter.
 */
class LastSuccessGauge(
    registry: MeterRegistry,
    name: String
) : LastSuccess {
    // Held here because the registry keeps a gauge's object weakly, and a collected one reads 0.
    private val epochSeconds = AtomicLong(0)

    init {
        registry.gauge(name, epochSeconds) { it.get().toDouble() }
    }

    override fun markSucceeded(at: Instant) = epochSeconds.set(at.epochSecond)

    override fun seed(at: Instant) {
        epochSeconds.accumulateAndGet(at.epochSecond, ::maxOf)
    }
}
