package de.norm.events.counter

import de.norm.events.common.BERLIN
import de.norm.events.common.rethrowIfCancelled
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate

private val logger = KotlinLogging.logger {}

/**
 * Deletes the daily counts older than [KEPT_DAYS], the retention the privacy notice states (#482, LEGAL.md §7).
 * Every replica runs it, and the delete is idempotent.
 */
@Component
class CounterRetention(
    private val store: CounterStore,
    private val clock: Clock
) {
    // A failed write is logged and the job runs again; `rethrowIfCancelled` keeps a cancellation a cancellation.
    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    @Scheduled(cron = "\${app.counters.retention-cron:0 40 4 * * *}", zone = "Europe/Berlin")
    suspend fun run() {
        val cutoff = LocalDate.now(clock.withZone(BERLIN)).minusDays(KEPT_DAYS)
        logger.info { "Counter retention started: deleting daily counts before $cutoff" }
        try {
            val deleted = store.deleteDailyBefore(cutoff)
            logger.info { "Counter retention deleted $deleted daily count row(s) before $cutoff" }
        } catch (e: Exception) {
            rethrowIfCancelled()
            logger.error(e) { "Counter retention failed" }
        }
    }

    companion object {
        const val KEPT_DAYS = 90L
    }
}
