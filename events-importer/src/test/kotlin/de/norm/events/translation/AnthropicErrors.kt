package de.norm.events.translation

import mockwebserver3.MockResponse

private const val HTTP_BAD_REQUEST = 400

/** A 400 in the shape the Messages API sends, so the SDK reads its error type and message as it does in production. */
fun anthropicError(
    type: String,
    message: String
): MockResponse =
    MockResponse
        .Builder()
        .code(HTTP_BAD_REQUEST)
        .setHeader("content-type", "application/json")
        .body("""{"type":"error","error":{"type":"$type","message":"$message"},"request_id":"req_test"}""")
        .build()

/** The block production logged for event 18033 (#6750). */
fun contentFilterBlock(): MockResponse = anthropicError("invalid_request_error", "Output blocked by content filtering policy")
