package de.norm.events.common

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.netty.handler.timeout.ReadTimeoutException
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.web.reactive.function.client.WebClientRequestException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.URI
import java.net.UnknownHostException

class TransientTransportFailureTest {
    private fun wrapped(cause: Throwable) = WebClientRequestException(cause, HttpMethod.GET, URI("https://api.example/x"), HttpHeaders())

    @Test
    fun `a Netty read timeout under WebClient's wrapper timed out`() {
        transientTransportFailure(wrapped(ReadTimeoutException.INSTANCE)) shouldBe "timed out"
    }

    @Test
    fun `a reset by the peer reset the connection, whichever transport names it`() {
        transientTransportFailure(wrapped(SocketException("Connection reset"))) shouldBe "reset the connection"
        transientTransportFailure(wrapped(IOException("recvAddress(..) failed: Connection reset by peer"))) shouldBe "reset the connection"
    }

    @Test
    fun `a refused connection or an unknown host is no transient failure`() {
        transientTransportFailure(wrapped(ConnectException("Connection refused"))).shouldBeNull()
        transientTransportFailure(wrapped(UnknownHostException("api.example"))).shouldBeNull()
        transientTransportFailure(IllegalStateException("bad body")).shouldBeNull()
    }
}
