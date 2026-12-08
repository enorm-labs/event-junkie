package de.norm.events.counter

import de.norm.events.counter.Counters.EventKey
import de.norm.events.counter.Counters.SiteKey
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.stereotype.Component
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import java.time.LocalDate

/** The rows of `counters` (V335). Every write adds to a row, so two replicas that flush the same key both land. */
@Component
class CounterStore(
    private val db: DatabaseClient,
    private val tx: TransactionalOperator
) {
    suspend fun add(
        events: Map<EventKey, Long>,
        site: Map<SiteKey, Long>
    ) {
        tx.executeAndAwait {
            events.forEach { (key, n) ->
                db
                    .sql(
                        "INSERT INTO counters.event_daily (event_id, day, kind, shop_host, n) VALUES (:event, :day, :kind, :host, :n) " +
                            "ON CONFLICT (event_id, day, kind, shop_host) DO UPDATE SET n = counters.event_daily.n + EXCLUDED.n"
                    ).bind("event", key.eventId)
                    .bind("day", key.day)
                    .bind("kind", key.kind.name)
                    .bind("host", key.shopHost)
                    .bind("n", n)
                    .await()
                if (key.kind != EventCount.VIEW) addShopMonth(key.day.withDayOfMonth(1), key.shopHost, n)
            }
            site.forEach { (key, n) ->
                db
                    .sql(
                        "INSERT INTO counters.daily (day, kind, n) VALUES (:day, :kind, :n) " +
                            "ON CONFLICT (day, kind) DO UPDATE SET n = counters.daily.n + EXCLUDED.n"
                    ).bind("day", key.day)
                    .bind("kind", key.kind.name)
                    .bind("n", n)
                    .await()
            }
        }
    }

    /** The daily rows before [cutoff]. The monthly shop totals stay. */
    suspend fun deleteDailyBefore(cutoff: LocalDate): Long =
        tx.executeAndAwait {
            db
                .sql("DELETE FROM counters.event_daily WHERE day < :cutoff")
                .bind("cutoff", cutoff)
                .fetch()
                .awaitRowsUpdated() +
                db
                    .sql("DELETE FROM counters.daily WHERE day < :cutoff")
                    .bind("cutoff", cutoff)
                    .fetch()
                    .awaitRowsUpdated()
        }

    private suspend fun addShopMonth(
        month: LocalDate,
        host: String,
        n: Long
    ) = db
        .sql(
            "INSERT INTO counters.shop_monthly (month, shop_host, n) VALUES (:month, :host, :n) " +
                "ON CONFLICT (month, shop_host) DO UPDATE SET n = counters.shop_monthly.n + EXCLUDED.n"
        ).bind("month", month)
        .bind("host", host)
        .bind("n", n)
        .await()
}
