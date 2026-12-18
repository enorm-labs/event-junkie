package de.norm.events.account

import de.norm.events.common.rethrowIfCancelled
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

private val logger = KotlinLogging.logger {}

/** Sets the account gauges in [AccountMetrics] from the database. Every replica runs it, so `max` over the pods is the count. */
@Component
class AccountGaugeRefresh(
    private val accounts: AccountStore,
    private val follows: FollowStore,
    private val series: SeriesFollowStore,
    private val metrics: AccountMetrics,
    private val clock: Clock
) {
    @Scheduled(fixedDelayString = "\${app.accounts.gauge-refresh:PT5M}")
    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation") // Any failure ends this run with a WARN; the gauges keep their last values.
    suspend fun refresh() {
        try {
            val now = clock.instant()
            val counts = accounts.counts(now.minus(ACTIVE_WINDOW), now)
            val byKind = follows.countsByKind()
            val followedNights = series.count()
            metrics.publish(counts, byKind, followedNights)
            logger.debug { "Account gauges: $counts, follows $byKind, series $followedNights" }
        } catch (e: Exception) {
            rethrowIfCancelled()
            logger.warn(e) { "Account gauges: refresh failed, the gauges keep their last values" }
        }
    }

    private companion object {
        val ACTIVE_WINDOW: Duration = Duration.ofDays(30)
    }
}
