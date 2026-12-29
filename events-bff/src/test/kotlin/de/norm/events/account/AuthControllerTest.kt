package de.norm.events.account

import de.norm.events.mail.MailMessage
import de.norm.events.mail.Mailer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionFactoryMetadata
import io.r2dbc.spi.R2dbcNonTransientResourceException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.reactivestreams.Publisher
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.http.HttpStatus
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.mock.http.server.reactive.MockServerHttpRequest
import org.springframework.mock.web.server.MockServerWebExchange
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Mono
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * The 503 a sign-in link answers when no mail goes out (#7673), without a Spring context: `SignInFlowTest`'s GreenMail
 * accepts every mail. The frontend shows the reason, so it is asserted exactly.
 */
class AuthControllerTest {
    private val registry = SimpleMeterRegistry()
    private val clock = Clock.fixed(Instant.parse("2026-12-29T12:00:00Z"), ZoneOffset.UTC)

    // Every query fails: a case that reaches the database fails loudly instead of passing by accident.
    private val db =
        DatabaseClient.create(
            object : ConnectionFactory {
                override fun create(): Publisher<out Connection> = Mono.error(R2dbcNonTransientResourceException("no database in this test"))

                override fun getMetadata(): ConnectionFactoryMetadata = ConnectionFactoryMetadata { "PostgreSQL" }
            }
        )

    /** A store that has no links and no account, and accepts every token. */
    private val store =
        object : AccountStore(db) {
            override suspend fun linksSince(
                email: String,
                since: Instant
            ) = 0L

            override suspend fun exists(email: String) = false

            override suspend fun issueToken(
                tokenHash: String,
                email: String,
                locale: String,
                now: Instant,
                expiresAt: Instant
            ) = Unit
        }

    private val signUp =
        object : SignUpSwitch(db) {
            override suspend fun isOpen() = true
        }

    private val failingMailer =
        object : Mailer(JavaMailSenderImpl(), "w-masked@example.de", registry) {
            override fun send(message: MailMessage): Mono<Unit> = Mono.error(MailSendException("SMTP refused"))
        }

    @Test
    fun `no mail sender is a 503 with the reason the frontend shows`() {
        assertMailRefused(StaticListableBeanFactory(), LinkOutcome.MAIL_UNAVAILABLE)
    }

    @Test
    fun `a send that fails is the same 503`() {
        val beans = StaticListableBeanFactory().apply { addBean("mailer", failingMailer) }
        assertMailRefused(beans, LinkOutcome.MAIL_FAILED)
    }

    private fun assertMailRefused(
        beans: StaticListableBeanFactory,
        outcome: LinkOutcome
    ) = runBlocking {
        val links = SignInLinks(store, signUp, beans.getBeanProvider(Mailer::class.java), AccountMetrics(registry), clock, "https://example.de")
        val controller = AuthController(links, signUp, SessionSecurityContextRepository(SessionStore(db), clock))
        val exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/link"))

        val refused = shouldThrow<ResponseStatusException> { controller.link(LinkRequest("w-masked@example.de", "de"), exchange) }

        refused.statusCode shouldBe HttpStatus.SERVICE_UNAVAILABLE
        refused.reason shouldBe "The sign-in mail could not be sent. Try again later"
        registry.counter("bff.auth.link", "outcome", outcome.tag).count() shouldBe 1.0
    }
}
