package de.norm.events.scraper

import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level
import io.netty.handler.codec.compression.DecompressionException
import org.brotli.dec.BrotliInputStream
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.core.io.buffer.DataBufferUtils
import org.springframework.core.io.buffer.DefaultDataBufferFactory
import org.springframework.http.HttpHeaders
import org.springframework.web.reactive.function.client.ClientRequest
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.ExchangeFilterFunction
import org.springframework.web.reactive.function.client.ExchangeFunction
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.io.IOException
import java.io.InputStream
import java.net.URI

/**
 * Decodes a body that Reactor Netty left encoded, or fails it, so a parser never reads compressed bytes as a page (#5931).
 *
 * Netty decodes gzip and deflate and removes their `Content-Encoding` header, so a header still here names a codec nobody
 * decoded. `br` is decoded here: Netty decodes it only with the native brotli4j, and Uber Arena sends it to a request that
 * did not ask for it. Any other codec fails the body with a WARN that names the host and the encoding.
 *
 * An error response passes as it is: the fetchers reject it by its status, and WebClient then drains the unread body, which
 * would raise the WARN for a page nobody parses. Both act on the body, not the headers, so an empty body passes too, as on a 304.
 */
internal class ContentDecodingFilter : ExchangeFilterFunction {
    private val logger = KotlinLogging.logger {}

    override fun filter(
        request: ClientRequest,
        next: ExchangeFunction
    ): Mono<ClientResponse> = next.exchange(request).map { response -> decode(response, request.url()) }

    private fun decode(
        response: ClientResponse,
        url: URI
    ): ClientResponse {
        val encoding =
            response
                .headers()
                .header(HttpHeaders.CONTENT_ENCODING)
                .joinToString(",")
                .trim()
                .lowercase()
        if (encoding.isEmpty() || encoding == IDENTITY || response.statusCode().isError) return response
        val decoded =
            response
                .mutate()
                .headers {
                    it.remove(HttpHeaders.CONTENT_ENCODING)
                    it.remove(HttpHeaders.CONTENT_LENGTH)
                }
        return when (encoding) {
            BROTLI -> decoded.body { brotliDecoded(it) }.build()
            else -> decoded.body { refused(it, url, encoding) }.build()
        }
    }

    /**
     * Joins the encoded body and decodes it in chunks, on demand, so the codec's `max-in-memory-size` still caps the decoded size.
     * A body that is not Brotli fails as a [DecompressionException], which `HtmlFetcher` retries with `identity` (#3962).
     */
    private fun brotliDecoded(body: Flux<DataBuffer>): Flux<DataBuffer> =
        DataBufferUtils.join(body, MAX_ENCODED_BYTES).flatMapMany { joined ->
            Flux
                .using(
                    { BrotliInputStream(joined.asInputStream(true)) },
                    { stream -> Flux.generate<DataBuffer> { sink -> stream.nextChunk()?.let(sink::next) ?: sink.complete() } },
                    InputStream::close
                ).onErrorMap(IOException::class.java) { DecompressionException("Body did not decode as Brotli", it) }
        }

    private fun InputStream.nextChunk(): DataBuffer? {
        val chunk = ByteArray(CHUNK_BYTES)
        val read = read(chunk)
        return if (read < 0) null else DefaultDataBufferFactory.sharedInstance.wrap(chunk.copyOf(read))
    }

    private fun refused(
        body: Flux<DataBuffer>,
        url: URI,
        encoding: String
    ): Flux<DataBuffer> =
        body.handle { buffer, sink ->
            val empty = buffer.readableByteCount() == 0
            DataBufferUtils.release(buffer)
            if (!empty) {
                logger.at(Level.WARN) {
                    message = "Body from ${url.host} has Content-Encoding $encoding, which the importer cannot decode"
                    payload = mapOf(LogFields.URL to url.toString())
                }
                sink.error(UnsupportedContentEncodingException(url, encoding))
            }
        }

    private companion object {
        const val BROTLI = "br"
        const val IDENTITY = "identity"
        const val CHUNK_BYTES = 16 * 1024

        /** An encoded body is smaller than its decoded form, which the codec limit of 8 MB caps further on. */
        const val MAX_ENCODED_BYTES = 8 * 1024 * 1024
    }
}

/** A body under a `Content-Encoding` the importer cannot decode; recorded as a failure on the source. */
class UnsupportedContentEncodingException(
    url: URI,
    encoding: String
) : RuntimeException("Content-Encoding $encoding from $url cannot be decoded")
