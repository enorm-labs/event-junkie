package de.norm.events.scraper

import mockwebserver3.MockResponse
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import org.springframework.http.HttpHeaders

/**
 * Brotli-encoded bodies for the tests of [ContentDecodingFilter], each with its decoded text. `org.brotli:dec` has no encoder,
 * so each body is the output of `printf '%s' "<text>" | brotli -c -q 11 | base64`.
 */
internal enum class BrotliBody(
    val text: String,
    private val base64: String
) {
    PAGE(
        "<html><body><div data-category=\"concert\">Rammstein</div></body></html>",
        "H0UAwB2pU5+6Wc0jFUamy9rm6GSamx1swIFLTTLZioPH8LtXPoVYPoNcyraycgqMU1o/00aBAgMA"
    ),
    ROBOTS("User-agent: EventJunkie\nDisallow: /private\n", "DxWAVXNlci1hZ2VudDogRXZlbnRKdW5raWUKRGlzYWxsb3c6IC9wcml2YXRlCgM="),
    JSON("{\"name\":\"Rammstein\"}", "jwmAeyJuYW1lIjoiUmFtbXN0ZWluIn0D");

    /** A 200 that carries this body as `Content-Encoding: br`. */
    fun response(contentType: String = "text/html; charset=UTF-8"): MockResponse =
        MockResponse
            .Builder()
            .code(200)
            .addHeader(HttpHeaders.CONTENT_TYPE, contentType)
            .addHeader(HttpHeaders.CONTENT_ENCODING, "br")
            .body(Buffer().write(base64.decodeBase64()!!))
            .build()
}
