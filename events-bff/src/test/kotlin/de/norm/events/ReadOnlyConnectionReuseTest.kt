package de.norm.events

import de.norm.events.account.PasskeyStore
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.r2dbc.pool.ConnectionPool
import io.r2dbc.spi.ConnectionFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.Socket
import java.sql.DriverManager
import java.time.Instant
import java.util.concurrent.locks.LockSupport
import kotlin.random.Random

/**
 * A write after a cancelled read-only transaction, on the pool's only connection (#7593). Production once answered an
 * autocommit INSERT with "cannot execute INSERT in a read-only transaction", which fits a connection that went back to
 * the pool before its `BEGIN READ ONLY` ended.
 *
 * Its own context: one pooled connection, so the write after a cancel runs where the cancelled read ran, and no response cache.
 */
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = ["spring.r2dbc.pool.max-size=1", "spring.r2dbc.pool.initial-size=1", "app.api.cache.ttl-seconds=0"]
)
@Import(PostgresTestcontainersConfiguration::class, ReadOnlyConnectionReuseTest.SlowReaderConfiguration::class)
class ReadOnlyConnectionReuseTest {
    @Autowired private lateinit var reader: SlowReader

    @Autowired private lateinit var db: DatabaseClient

    @Autowired private lateinit var passkeys: PasskeyStore

    @Autowired private lateinit var connectionFactory: ConnectionFactory

    @Autowired private lateinit var postgres: PostgreSQLContainer

    @Suppress("VarCouldBeVal") // Spring writes this field after construction, which a val does not allow.
    @LocalServerPort
    private var port: Int = 0

    @Test
    fun `the pool holds one connection, so every probe runs where the cancelled read ran`() {
        (connectionFactory as ConnectionPool).metrics.get().maxAllocatedSize shouldBe 1
    }

    /** The cancel lands at a spread of points: before `BEGIN`, during the query, during `COMMIT`, after it. */
    @Test
    fun `a write after a cancelled read-only transaction runs outside it`() =
        runTest {
            val random = Random(SEED)
            val failures =
                (1..CANCEL_ROUNDS).mapNotNull { round ->
                    val read = launch(Dispatchers.Default) { reader.read() }
                    LockSupport.parkNanos(random.nextLong(MAX_CANCEL_DELAY_NANOS))
                    read.cancelAndJoin()
                    writeAfterCancel()?.let { "round $round: $it" }
                }

            withClue("writes that met a leftover read-only transaction:\n${failures.joinToString("\n")}") { failures.shouldBeEmpty() }
        }

    /**
     * The production shape: a visitor leaves while a `readOnly` service method waits on PostgreSQL. A table lock holds
     * `VenueService.list` inside its query until the socket is closed and the server has cancelled the request.
     */
    @Test
    fun `a write after a request cancelled inside a read-only service method runs outside it`() {
        val failures =
            (1..DISCONNECT_ROUNDS).mapNotNull { round ->
                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { lock ->
                    lock.autoCommit = false
                    lock.createStatement().execute("LOCK TABLE events.venue IN ACCESS EXCLUSIVE MODE")
                    Socket("localhost", port).use { socket ->
                        socket.getOutputStream().write(VENUE_LIST_REQUEST.toByteArray())
                        socket.getOutputStream().flush()
                        awaitBlockedOnLock(lock)
                    }
                    Thread.sleep(CANCEL_SETTLE_MILLIS)
                    lock.rollback()
                }
                writeAfterCancel()?.let { "round $round: $it" }
            }

        withClue("writes that met a leftover read-only transaction:\n${failures.joinToString("\n")}") { failures.shouldBeEmpty() }
    }

    /** The statement production failed on, after a probe that names the transaction state it found. Null when both passed. */
    private fun writeAfterCancel(): String? =
        runBlocking {
            runCatching {
                val (pid, readOnly) =
                    db
                        .sql("SELECT pg_backend_pid() AS pid, current_setting('transaction_read_only') AS ro")
                        .map { row -> row.get("pid", Int::class.javaObjectType) to row.get("ro", String::class.java) }
                        .awaitSingle()
                val write =
                    runCatching {
                        passkeys.issueChallenge(Random.nextBytes(CHALLENGE_BYTES), null, Instant.now().plusSeconds(CHALLENGE_SECONDS))
                    }.exceptionOrNull()
                when {
                    write != null -> "backend $pid, transaction_read_only=$readOnly: ${write.javaClass.simpleName}: ${write.message}"
                    readOnly != "off" -> "backend $pid has transaction_read_only=$readOnly, and the write passed"
                    else -> null
                }
            }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }
        }

    private fun awaitBlockedOnLock(lock: java.sql.Connection) {
        val deadline = System.nanoTime() + LOCK_WAIT_TIMEOUT_NANOS
        while (System.nanoTime() < deadline) {
            lock.createStatement().executeQuery(BLOCKED_ON_LOCK).use { rows ->
                rows.next()
                if (rows.getInt(1) > 0) return
            }
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("the venue list never waited on the table lock")
    }

    /** A `readOnly` transaction around one short query, so a cancel can land in any of its round trips. Open for the proxy. */
    open class SlowReader(
        private val db: DatabaseClient
    ) {
        @Transactional(readOnly = true)
        open suspend fun read() {
            db.sql("SELECT pg_sleep(0.005)").await()
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    class SlowReaderConfiguration {
        @Bean
        fun slowReader(db: DatabaseClient) = SlowReader(db)
    }

    companion object {
        private const val SEED = 7593
        private const val CANCEL_ROUNDS = 300
        private const val MAX_CANCEL_DELAY_NANOS = 8_000_000L
        private const val DISCONNECT_ROUNDS = 5
        private const val CANCEL_SETTLE_MILLIS = 500L
        private const val LOCK_WAIT_TIMEOUT_NANOS = 10_000_000_000L
        private const val POLL_MILLIS = 20L
        private const val CHALLENGE_BYTES = 32
        private const val CHALLENGE_SECONDS = 300L
        private const val VENUE_LIST_REQUEST = "GET /api/venues HTTP/1.1\r\nHost: localhost\r\nAccept: application/json\r\n\r\n"
        private const val BLOCKED_ON_LOCK =
            "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND pid <> pg_backend_pid()"
    }
}
