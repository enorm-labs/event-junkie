package de.norm.events

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.R2dbcTimeoutException
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.r2dbc.autoconfigure.R2dbcAutoConfiguration
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.testcontainers.postgresql.PostgreSQLContainer
import reactor.core.publisher.Mono
import java.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

/**
 * An acquire while every pooled connection is checked out for good (#7777). The pool is the one `application.yaml`
 * configures, cut to one connection and a short limit. The BFF's `PoolExhaustionTest` is the twin.
 */
class PoolExhaustionTest {
    @Test
    fun `an emptied pool fails the acquire, and serves again once a connection is back`() {
        PostgreSQLContainer(POSTGRES_TEST_IMAGE).use { postgres ->
            postgres.start()
            ApplicationContextRunner()
                .withInitializer(ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(R2dbcAutoConfiguration::class.java))
                .withPropertyValues(
                    "spring.r2dbc.url=r2dbc:postgresql://${postgres.host}:${postgres.firstMappedPort}/${postgres.databaseName}",
                    "spring.r2dbc.username=${postgres.username}",
                    "spring.r2dbc.password=${postgres.password}",
                    "spring.r2dbc.pool.initial-size=1",
                    "spring.r2dbc.pool.max-size=1",
                    "spring.r2dbc.pool.max-acquire-time=300ms"
                ).run { context ->
                    val pool = context.getBean(ConnectionFactory::class.java)
                    val held = pool.acquire()

                    val elapsed = measureTime { shouldThrow<R2dbcTimeoutException> { pool.acquire() } }
                    withClue("the limit applies to each attempt, so the retries multiply it") {
                        elapsed shouldBeGreaterThanOrEqualTo MAX_ACQUIRE_TIME * ATTEMPTS
                    }

                    held.release()
                    pool.acquire().release()
                }
        }
    }

    /** Bounded, so a pool without the limit fails the test instead of hanging it. */
    private fun ConnectionFactory.acquire(): Connection = checkNotNull(Mono.from<Connection>(create()).block(TEST_TIMEOUT))

    private fun Connection.release() {
        Mono.from(close()).block(TEST_TIMEOUT)
    }

    private companion object {
        val MAX_ACQUIRE_TIME = 300.milliseconds
        val TEST_TIMEOUT: Duration = Duration.ofSeconds(30)

        /** The first attempt and `acquire-retry: 12`. */
        const val ATTEMPTS = 13
    }
}
