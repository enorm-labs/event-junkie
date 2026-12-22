package de.norm.events.ai

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.dataquality.classification.AnthropicResponses.messageResponse
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.Duration

class AnthropicClientTest {
    @Test
    fun `a thinking block before the text leaves only the text in the answer, and the request names the effort`() =
        runTest {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(
                    messageResponse(""""type":"thinking","thinking":"","signature":"sig"},{"type":"text","text":"the answer"""", "end_turn")
                )

                val reply = client(server, SETTINGS.copy(effort = ModelEffort.LOW)).call("system", "user")

                reply.text shouldBe "the answer"
                reply.truncated shouldBe false
                val body =
                    server
                        .takeRequest()
                        .body
                        ?.utf8()
                        .orEmpty()
                body shouldContain """"effort":"low""""
                withClue("Haiku 5.5 rejects a sampling parameter") { body shouldNotContain "temperature" }
            }
        }

    @Test
    fun `no effort sends no output config, as a model without effort levels needs`() =
        runTest {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(messageResponse(""""type":"text","text":"ok"""", "end_turn"))

                client(server, SETTINGS).call("system", "user")

                server
                    .takeRequest()
                    .body
                    ?.utf8()
                    .orEmpty() shouldNotContain "effort"
            }
        }

    @Test
    fun `an answer that stops at the output limit is marked truncated and logged`() =
        runTest {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(messageResponse(""""type":"text","text":"{\"eventType\": {"""", "max_tokens"))
                val log = LoggerFactory.getLogger(AnthropicClient::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                log.addAppender(appender)
                val reply =
                    try {
                        client(server, SETTINGS).call("system", "user")
                    } finally {
                        log.detachAppender(appender)
                    }

                reply.truncated shouldBe true
                reply.refused shouldBe false
                appender.list.map { it.formattedMessage } shouldBe listOf("The translation answer stopped at the output limit after 20 tokens")
            }
        }

    @Test
    fun `three callers on one registry each register their own pool gauges, tagged with the role`() {
        val registry = SimpleMeterRegistry()
        // Micrometer warns once per JVM and then logs at DEBUG, so DEBUG is the level that catches a repeat.
        val log = LoggerFactory.getLogger(MeterRegistry::class.java) as Logger
        val previousLevel = log.level
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        log.level = Level.DEBUG
        log.addAppender(appender)
        try {
            ROLES.forEach { AnthropicClient(it, SETTINGS, registry, Dispatchers.IO) }
        } finally {
            log.detachAppender(appender)
            log.level = previousLevel
        }

        withClue("no gauge is registered twice") {
            appender.list.filter { it.formattedMessage.contains("already registered") }.shouldBeEmpty()
        }
        val gauges = registry.find("okhttp.pool.connection.count").gauges()
        withClue("one sync and one async client per role, each with an active and an idle gauge") { gauges.size shouldBe ROLES.size * 4 }
        gauges.map { it.id.getTag(AnthropicClient.ROLE_TAG) }.distinct() shouldContainExactlyInAnyOrder ROLES
    }

    private fun client(
        server: MockWebServer,
        settings: AnthropicSettings
    ) = AnthropicClient("translation", settings, SimpleMeterRegistry(), Dispatchers.IO, server.url("/").toString().trimEnd('/'))

    private companion object {
        val ROLES = listOf("translation", "classification", "instagram")
        val SETTINGS = AnthropicSettings("test-key", "claude-haiku-5-5", Duration.ofSeconds(5), maxRetries = 0, maxTokens = 100)
    }
}
