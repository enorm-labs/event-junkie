package de.norm.events

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.mock.http.server.reactive.MockServerHttpRequest
import org.springframework.mock.web.server.MockServerWebExchange

/**
 * A unique-key race on an account write is a 409, not a 500 (#6324). The constraint text names
 * the column and the value, so the body must carry neither.
 */
class DataIntegrityConflictTest {
    private val exception =
        DataIntegrityViolationException(
            "executeMany; SQL [INSERT INTO accounts.account (email) VALUES ($1)]; " +
                "duplicate key value violates unique constraint \"account_email_key\"",
            IllegalStateException("Key (lower(email))=(w-masked@example.de) already exists.")
        )

    @Test
    fun `a unique-key conflict is a 409 that names neither the constraint nor the row`() {
        val exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/account/follows"))

        val problem = GlobalExceptionHandler().handleDataIntegrityViolation(exception, exchange)

        problem.status shouldBe 409
        problem.title shouldBe "Conflict"
        problem.detail shouldBe GlobalExceptionHandler.CONFLICT_DETAIL
        problem.properties?.get(LogContextConfiguration.REQUEST_ID) shouldBe exchange.request.id
        val body = problem.toString()
        body shouldNotContain "account_email_key"
        body shouldNotContain "example.de"
    }

    @Test
    fun `the conflict is logged at WARN with the exception attached`() {
        val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            GlobalExceptionHandler().handleDataIntegrityViolation(
                exception,
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/account/follows"))
            )

            val event = appender.list.single()
            event.level shouldBe Level.WARN
            event.throwableProxy?.className shouldBe DataIntegrityViolationException::class.java.name
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }
}
