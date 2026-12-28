package de.norm.events.counter

import de.norm.events.common.BERLIN
import de.norm.events.common.runScheduled
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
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
    // A failed delete is logged, and the next night deletes the same rows.
    @Scheduled(cron = "\${app.counters.retention-cron:0 40 4 * * *}", zone = "Europe/Berlin")
    suspend fun run() {
        val cutoff = LocalDate.now(clock.withZone(BERLIN)).minusDays(KEPT_DAYS)
        logger.info { "Counter retention started: deleting daily counts before $cutoff" }
        runScheduled(logger, "Counter retention failed", Level.ERROR) {
            val deleted = store.deleteDailyBefore(cutoff)
            logger.info { "Counter retention deleted $deleted daily count row(s) before $cutoff" }
        }
    }

    companion object {
        const val KEPT_DAYS = 90L
    }
}
