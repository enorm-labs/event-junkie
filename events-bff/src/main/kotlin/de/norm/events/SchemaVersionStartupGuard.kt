package de.norm.events

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono
import java.time.Duration

private val logger = KotlinLogging.logger {}

/**
 * Refuses to start a BFF built before the database's newest migration (#5996): such a build reads a schema it does not know.
 * It fails open when the version is unreadable, because a database outage or a first install must not crash-loop the pod (ADR-018).
 */
@Component
class SchemaVersionStartupGuard(
    private val schemaVersion: SchemaVersionHealthIndicator
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        val expected = schemaVersion.expectedVersion
        val applied =
            schemaVersion
                .appliedVersion()
                .timeout(READ_TIMEOUT)
                .onErrorResume { error ->
                    logger.warn(error) { "Schema version unreadable at startup, starting anyway: this build needs V$expected" }
                    Mono.empty()
                }.block() ?: return
        check(applied <= expected) {
            "The database schema is at V$applied, newer than V$expected this build knows. " +
                "A BFF older than the schema does not start (#5996)."
        }
    }

    private companion object {
        val READ_TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
