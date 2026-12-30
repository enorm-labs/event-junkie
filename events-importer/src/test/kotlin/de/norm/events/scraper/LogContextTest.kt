package de.norm.events.scraper

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.boot.logging.logback.StructuredLogEncoder
import org.springframework.core.env.Environment
import org.springframework.mock.env.MockEnvironment
import tools.jackson.databind.json.JsonMapper
import ch.qos.logback.classic.Level as LogbackLevel

private val logger = KotlinLogging.logger {}

/**
 * The log context is asserted through a **captured log event**, not through [MDC] directly (#380).
 *
 * Reading MDC back in the test would prove the map was set and nothing about whether a log line
 * carries it, which is the failure this guards: the line still appears, only without its fields, so
 * an assertion on MDC alone would stay green through exactly the regression that matters. What
 * Logback sees in `ILoggingEvent.mdcPropertyMap` is what Spring's ECS formatter serialises into the
 * JSON object, so that map is the closest thing to the shipped log line a unit test can hold.
 */
class LogContextTest {
    private lateinit var appender: ListAppender<ILoggingEvent>
    private lateinit var root: Logger
    private var originalLevel: LogbackLevel? = null

    @BeforeEach
    fun attachAppender() {
        root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        originalLevel = root.level
        appender = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(appender)
    }

    @AfterEach
    fun detachAppender() {
        // Restored, not assumed: one test lowers it to prove `at` is lazy, and a leaked level would
        // silence a later test into passing for the wrong reason.
        root.level = originalLevel
        root.detachAppender(appender)
        appender.stop()
        MDC.clear()
    }

    @Nested
    inner class ForImportRun {
        @Test
        fun `puts the source slug and a run id on a line logged inside the context`() =
            runTest {
                withContext(LogContext.forImportRun("berghain")) {
                    logger.info { "scraped" }
                }

                appender.list shouldHaveSize 1
                val mdc = appender.list.single().mdcPropertyMap
                mdc[LogContext.SOURCE_SLUG] shouldBe "berghain"
                mdc shouldContainKey LogContext.IMPORT_RUN_ID
                mdc[LogContext.IMPORT_RUN_ID] shouldNotBe ""
            }

        @Test
        fun `keeps the context across a suspension point and a thread change`() =
            runTest {
                withContext(LogContext.forImportRun("renate")) {
                    // The trap this whole mechanism exists for: MDC is thread-local, so a plain
                    // MDC.put would be gone by the line below — silently, as an absent field.
                    delay(1)
                    withContext(Dispatchers.Default) { logger.info { "after hopping threads" } }
                }

                appender.list.single().mdcPropertyMap[LogContext.SOURCE_SLUG] shouldBe "renate"
            }

        @Test
        fun `gives concurrent source imports their own slug rather than the last one set`() =
            runTest {
                coroutineScope {
                    listOf("amt", "lido", "ohm")
                        .map { slug ->
                            async(LogContext.forImportRun(slug)) {
                                delay(1)
                                logger.info { "importing" }
                            }
                        }.awaitAll()
                }

                appender.list.map { it.mdcPropertyMap[LogContext.SOURCE_SLUG] }.toSet() shouldBe setOf("amt", "lido", "ohm")
            }

        @Test
        fun `merges over an outer context rather than replacing it`() =
            runTest {
                withContext(LogContext.forImportRun("outer")) {
                    val outerRunId = MDC.get(LogContext.IMPORT_RUN_ID)
                    withContext(LogContext.forImportRun("inner")) {
                        logger.info { "nested" }
                        MDC.get(LogContext.IMPORT_RUN_ID) shouldNotBe outerRunId
                    }
                }

                appender.list.single().mdcPropertyMap[LogContext.SOURCE_SLUG] shouldBe "inner"
            }

        @Test
        fun `reaches the ECS JSON as a top-level field, which is what makes it filterable`() =
            runTest {
                withContext(LogContext.forImportRun("berghain")) { logger.info { "parse failed" } }

                val json = JsonMapper.builder().build().readTree(encodeAsEcs(appender.list.single()))

                // Top level, beside `message` — not nested, and not inside the message text. This is
                // the assertion the whole change exists for: a field at this position is a column
                // the log store can filter on once the collector lifts it out.
                json.get(LogContext.SOURCE_SLUG).stringValue() shouldBe "berghain"
                json.get(LogContext.IMPORT_RUN_ID).stringValue() shouldNotBe null
                json.get("message").stringValue() shouldBe "parse failed"
                // The paths the collector's OTTL reads. `log.level` is nested, so a rule written
                // against a flat `log.level` key would match nothing and look like it worked.
                json.get("log").get("level").stringValue() shouldBe "INFO"
            }

        @Test
        fun `leaves no context behind once the run is over`() =
            runTest {
                withContext(LogContext.forImportRun("supamolly")) { logger.info { "during" } }
                logger.info { "after" }

                appender.list shouldHaveSize 2
                appender.list.last().mdcPropertyMap[LogContext.SOURCE_SLUG] shouldBe null
            }
    }

    /**
     * The payload half of the same guarantee (#945).
     *
     * [LogContext] puts the *run's* context on every line through MDC. This asserts the other
     * mechanism: values named at the call site, through kotlin-logging's `at`/`payload`, which
     * SLF4J carries as key-value pairs rather than formatting into the message. Both end up in the
     * same place — a top-level key in the ECS object — and only that position makes them a column
     * the log store can filter on.
     *
     * Asserted here rather than in a fetcher's own test because the thing under test is the
     * mechanism, not any one call site.
     */
    @Nested
    inner class LoggedPayload {
        @Test
        fun `reaches the ECS JSON as a top-level field, beside the MDC ones`() =
            runTest {
                withContext(LogContext.forImportRun("berghain")) {
                    logger.at(Level.INFO) {
                        message = "Page not modified"
                        payload = mapOf("url" to "https://example.test/events", "httpStatus" to 304)
                    }
                }

                val json = JsonMapper.builder().build().readTree(encodeAsEcs(appender.list.single()))

                // Siblings of `message`, exactly where `sourceSlug` lands — so one collector rule
                // shape lifts both, and the two mechanisms need no different handling downstream.
                json.get("url").stringValue() shouldBe "https://example.test/events"
                json.get("message").stringValue() shouldBe "Page not modified"
                json.get(LogContext.SOURCE_SLUG).stringValue() shouldBe "berghain"
            }

        @Test
        fun `keeps a numeric value a JSON number rather than a quoted string`() =
            runTest {
                logger.at(Level.INFO) {
                    message = "Page not modified"
                    payload = mapOf("httpStatus" to 304)
                }

                val json = JsonMapper.builder().build().readTree(encodeAsEcs(appender.list.single()))

                // OpenObserve infers a column's type from the first row it sees, so a status logged
                // as a string once would settle the column as a string and break every later range
                // query on it. `304`, not `"304"`.
                json.get("httpStatus").isNumber shouldBe true
                json.get("httpStatus").intValue() shouldBe 304
            }

        @Test
        fun `leaves the value out of the message text, which is the regression this exists for`() =
            runTest {
                logger.at(Level.INFO) {
                    message = "Page not modified"
                    payload = mapOf("url" to "https://example.test/events")
                }

                // The failure mode is not an absent field — it is a field that is *also* welded into
                // the sentence, which reads as working and leaves the prose to drift out of step
                // with it. An assertion on the field alone passes in both worlds.
                appender.list.single().formattedMessage shouldNotContain "example.test"
            }

        @Test
        fun `does not build the payload when the level is off`() =
            runTest {
                root.level = LogbackLevel.WARN
                var built = false

                logger.at(Level.INFO) {
                    built = true
                    message = "should not be logged"
                }

                // The laziness argument the issue makes against SLF4J's `{}` only holds if `at`
                // checks the level before invoking the lambda. It does — and if a future version
                // stopped, every converted call site would start allocating a map per suppressed
                // line, silently.
                built shouldBe false
                appender.list.shouldBeEmpty()
            }
    }

    /**
     * The page scope (#982), and above all the collision it could cause.
     *
     * `url` is written two ways now: as MDC by [LogContext.forPage], and as a payload by
     * [HtmlFetcher]. Spring's ECS formatter serialises MDC entries and key-value pairs from the same
     * event, so a line inside both would emit the key twice — valid JSON that most parsers resolve
     * by last-write-wins, and therefore a silent one.
     */
    @Nested
    inner class ForPage {
        @Test
        fun `puts the page url on a line that never mentions it`() =
            runTest {
                withContext(LogContext.forImportRun("berghain")) {
                    withContext(LogContext.forPage("https://example.test/e/1")) {
                        logger.warn { "detail page has no title, skipping" }
                    }
                }

                val mdc = appender.list.single().mdcPropertyMap
                mdc[LogFields.URL] shouldBe "https://example.test/e/1"
                // Still inside the run: the page scope merges rather than replaces.
                mdc[LogContext.SOURCE_SLUG] shouldBe "berghain"
            }

        @Test
        fun `throws rather than duplicating the key when MDC and payload both set url`() =
            runTest {
                withContext(LogContext.forPage("https://example.test/e/1")) {
                    logger.at(Level.INFO) {
                        message = "both at once"
                        payload = mapOf(LogFields.URL to "https://example.test/payload")
                    }
                }

                // **Boot's ECS formatter throws here — it does not emit a duplicate key.** So the
                // cost of putting `url` in MDC and in a payload on one line is a log line that fails
                // to serialise, not an ambiguous one. That is why the scope in
                // AbstractTwoPageWebsiteImporter opens after the fetch rather than around it, and
                // this test is the tripwire that stops anyone discovering it in production instead.
                val thrown = shouldThrow<IllegalStateException> { encodeAsEcs(appender.list.single()) }
                thrown.message!! shouldContain "url"
            }

        @Test
        fun `lets parseListing name its url inside the page scope without a collision`() =
            runTest {
                // A second-language listing parse (#7694): `readSecondLanguagePage` opens the page
                // scope, and the overview scraper's `parseListing` names the same page.
                withContext(LogContext.forPage("https://example.test/en")) {
                    listOf("a", "b").parseListing(logger, "an event", url = "https://example.test/en") { it }
                }

                val json = JsonMapper.builder().build().readTree(encodeAsEcs(appender.list.single()))
                json.get("message").stringValue() shouldBe "Found 2 event(s)"
                json.get(LogFields.URL).stringValue() shouldBe "https://example.test/en"
            }

        @Test
        fun `keeps parseListing's url payload outside a page scope`() =
            runTest {
                listOf("a").parseListing(logger, "an event", url = "https://example.test/de") { it }

                val json = JsonMapper.builder().build().readTree(encodeAsEcs(appender.list.single()))
                json.get(LogFields.URL).stringValue() shouldBe "https://example.test/de"
            }

        @Test
        fun `leaves no page url behind once the page is parsed`() =
            runTest {
                withContext(LogContext.forImportRun("renate")) {
                    withContext(LogContext.forPage("https://example.test/e/1")) { logger.info { "during" } }
                    logger.info { "after" }
                }

                appender.list.last().mdcPropertyMap[LogFields.URL] shouldBe null
            }
    }

    /**
     * `eventId` is the second key written two ways: as a payload by `EventUpsertService`, as MDC by
     * [LogContext.forEvent] around the translation engine. Same tripwire as `url`.
     */
    @Nested
    inner class ForEvent {
        @Test
        fun `puts the event id on a line that never mentions it, inside the run`() =
            runTest {
                withContext(LogContext.forImportRun("berghain")) {
                    withContext(LogContext.forEvent(4711L)) {
                        logger.warn { "The model declined to translate a description" }
                    }
                }

                val mdc = appender.list.single().mdcPropertyMap
                mdc[LogFields.EVENT_ID] shouldBe "4711"
                mdc[LogContext.SOURCE_SLUG] shouldBe "berghain"
            }

        @Test
        fun `throws rather than duplicating the key when MDC and payload both set eventId`() =
            runTest {
                withContext(LogContext.forEvent(4711L)) {
                    logger.at(Level.INFO) {
                        message = "both at once"
                        payload = mapOf(LogFields.EVENT_ID to 4712L)
                    }
                }

                val thrown = shouldThrow<IllegalStateException> { encodeAsEcs(appender.list.single()) }
                thrown.message!! shouldContain "eventId"
            }

        @Test
        fun `leaves no event id behind once the engine returns`() =
            runTest {
                withContext(LogContext.forImportRun("renate")) {
                    withContext(LogContext.forEvent(4711L)) { logger.info { "during" } }
                    logger.info { "after" }
                }

                appender.list.last().mdcPropertyMap[LogFields.EVENT_ID] shouldBe null
            }
    }

    /**
     * Encodes a captured event exactly as the running container does — Spring Boot's own ECS
     * encoder, the one `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` installs. Asserting against this
     * rather than a hand-written JSON shape is what makes the test worth having: it fails if Boot
     * ever changes where MDC entries land.
     */
    private fun encodeAsEcs(event: ILoggingEvent): String {
        val context = LoggerContext().apply { putObject(Environment::class.java.name, MockEnvironment()) }
        val encoder =
            StructuredLogEncoder().apply {
                setFormat("ecs")
                setContext(context)
                start()
            }
        return String(encoder.encode(event)).also { encoder.stop() }
    }
}
