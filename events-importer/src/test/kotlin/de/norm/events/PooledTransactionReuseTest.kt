package de.norm.events

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.r2dbc.pool.ConnectionPool
import io.r2dbc.spi.ConnectionFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import org.springframework.transaction.annotation.Transactional
import java.util.concurrent.locks.LockSupport
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The pool's only connection after a cancelled transaction (#7635, as #7593 in the BFF). A cancel as the transaction ends
 * can return the connection with the transaction still open, and the next borrower runs inside it.
 *
 * Its own context: one pooled connection, so the probe after a cancel runs where the cancelled transaction ran.
 */
@SpringBootTest(properties = ["spring.r2dbc.pool.max-size=1", "spring.r2dbc.pool.initial-size=1"])
@Import(PostgresTestcontainersConfiguration::class, PooledTransactionReuseTest.ShortTransactionsConfiguration::class)
class PooledTransactionReuseTest {
    @Autowired private lateinit var transactions: ShortTransactions

    @Autowired private lateinit var db: DatabaseClient

    @Autowired private lateinit var connectionFactory: ConnectionFactory

    private val pool get() = connectionFactory as ConnectionPool

    @Test
    fun `the pool holds one connection, so every probe runs where the cancelled transaction ran`() {
        pool.metrics.get().maxAllocatedSize shouldBe 1
    }

    @Test
    fun `a query after a cancelled read-only transaction runs outside it`() = sweep { transactions.readOnly() }

    @Test
    fun `a query after a cancelled read-write transaction runs outside it`() = sweep { transactions.readWrite() }

    /**
     * The cancel lands at a spread of points: before `BEGIN`, during the query, during `COMMIT`, after it. A cancel or a probe
     * that waits past [STEP_TIMEOUT] ends the sweep: with one connection, every later round would wait for it too (#7771).
     * "The probe got no connection" is the known leak of a cancel during `BEGIN` (#7782).
     */
    private fun sweep(transaction: suspend () -> Unit) =
        runTest(timeout = SWEEP_TIMEOUT) {
            val random = Random(SEED)
            val failures = mutableListOf<String>()
            for (round in 1..CANCEL_ROUNDS) {
                val result = cancelThenProbe(random) { transaction() }
                result.problem?.let { failures += "round $round: $it" }
                if (result.stuck) break
            }

            withClue("queries that ran inside a leftover transaction:\n${failures.joinToString("\n")}") { failures.shouldBeEmpty() }
        }

    /** On a real dispatcher, so the timeout counts wall-clock time and not `runTest`'s virtual time. Null on a timeout. */
    private suspend fun <T> onRealClock(block: suspend () -> T): T? = withContext(Dispatchers.Default) { withTimeoutOrNull(STEP_TIMEOUT) { block() } }

    private fun poolState() =
        pool.metrics.get().run {
            "pool acquired=${acquiredSize()} allocated=${allocatedSize()} idle=${idleSize()} pending=${pendingAcquireSize()}"
        }

    /** One round: start [transaction], cancel it after a random delay, then probe. Stuck when the cancel or the probe timed out. */
    private suspend fun cancelThenProbe(
        random: Random,
        transaction: suspend () -> Unit
    ): Round =
        coroutineScope {
            val running = launch(Dispatchers.Default) { transaction() }
            LockSupport.parkNanos(random.nextLong(MAX_CANCEL_DELAY_NANOS))
            if (onRealClock { running.cancelAndJoin() } == null) return@coroutineScope Round("the cancel did not complete; ${poolState()}", stuck = true)
            onRealClock { leftoverTransaction() } ?: Round("the probe got no connection; ${poolState()}", stuck = true)
        }

    private class Round(
        val problem: String?,
        val stuck: Boolean = false
    )

    /** No problem when the probe ran in its own transaction. The two timestamps differ only after a transaction's first statement. */
    private suspend fun leftoverTransaction(): Round =
        Round(
            runCatching {
                val (pid, inTransaction) =
                    db
                        .sql("SELECT pg_backend_pid() AS pid, transaction_timestamp() <> statement_timestamp() AS open")
                        .map { row -> row.get("pid", Int::class.javaObjectType) to row.get("open", Boolean::class.javaObjectType) }
                        .awaitSingle()
                if (inTransaction == true) "backend $pid is inside a transaction it did not begin" else null
            }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
        )

    /** One short query in each kind of transaction, so a cancel can land in any of its round trips. Open for the proxy. */
    open class ShortTransactions(
        private val db: DatabaseClient
    ) {
        @Transactional(readOnly = true)
        open suspend fun readOnly() {
            db.sql(SHORT_QUERY).await()
        }

        @Transactional
        open suspend fun readWrite() {
            db.sql(SHORT_QUERY).await()
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    class ShortTransactionsConfiguration {
        @Bean
        fun shortTransactions(db: DatabaseClient) = ShortTransactions(db)
    }

    companion object {
        private const val SEED = 7635
        private const val CANCEL_ROUNDS = 300
        private const val MAX_CANCEL_DELAY_NANOS = 8_000_000L
        private const val SHORT_QUERY = "SELECT pg_sleep(0.005)"
        private val STEP_TIMEOUT = 10.seconds
        private val SWEEP_TIMEOUT = 5.minutes
    }
}
