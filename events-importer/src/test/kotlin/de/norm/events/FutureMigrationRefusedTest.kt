package de.norm.events

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.exception.FlywayValidateException
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.flyway.autoconfigure.FlywayProperties
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.io.FileSystemResource
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * An importer built before the database's newest migration does not start (#5996). Flyway validates before it migrates,
 * and the database holds a version this build has no file for.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FutureMigrationRefusedTest {
    private val postgres = PostgreSQLContainer(POSTGRES_TEST_IMAGE)
    private lateinit var latest: Flyway

    /** What `application.yaml` gives Flyway, read by path because the test classpath has an `application.yaml` of its own. */
    private val properties: FlywayProperties by lazy {
        val environment = StandardEnvironment()
        val yaml = FileSystemResource("src/main/resources/application.yaml")
        environment.propertySources.addLast(YamlPropertySourceLoader().load("application", yaml).first())
        Binder.get(environment).bind("spring.flyway", FlywayProperties::class.java).get()
    }

    @BeforeAll
    fun migrateAndPlantAFutureVersion() {
        postgres.start()
        latest = flyway(postgres, "latest")
        latest.migrate()
        val applied =
            latest
                .info()
                .current()
                .version.version
                .toInt()
        connect(postgres).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    "INSERT INTO events.flyway_schema_history " +
                        "(installed_rank, version, description, type, script, installed_by, execution_time, success) " +
                        "SELECT max(installed_rank) + 1, '${applied + 1}', 'from a newer build', 'SQL', " +
                        "'V${applied + 1}__from_a_newer_build.sql', current_user, 0, true FROM events.flyway_schema_history"
                )
            }
        }
    }

    @AfterAll
    fun stop() = postgres.stop()

    @Test
    fun `application yaml ignores no migration state and validates on migrate`() {
        properties.ignoreMigrationPatterns.shouldBeEmpty()
        properties.isValidateOnMigrate shouldBe true
    }

    @Test
    fun `the importer's configuration refuses a database ahead of the build`() {
        val configured =
            Flyway
                .configure()
                .configuration(latest.configuration)
                .ignoreMigrationPatterns(*properties.ignoreMigrationPatterns.toTypedArray())
                .validateOnMigrate(properties.isValidateOnMigrate)
                .load()

        shouldThrow<FlywayValidateException> { configured.migrate() }.message shouldContain "not resolved locally"
    }

    @Test
    fun `Flyway's default would have started on it`() {
        // The control: without the setting the same database migrates cleanly, so the setting is what refuses.
        latest.migrate().success shouldBe true
    }
}
