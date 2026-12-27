package de.norm.events.common

import tools.jackson.databind.JsonNode

/** A PATCH whose `expect` names a value the row no longer holds (#7508). */
class StaleExpectException(
    field: String,
    stored: JsonNode,
    expected: JsonNode
) : RuntimeException("Field '$field' is $stored now, not the expected $expected. Read the row again.")
